"""Pronunciation assessment on the local GPU.

1. faster-whisper transcribes the recording, to check the learner said the expected sentence.
2. A multilingual phoneme recogniser (wav2vec2 XLSR fine-tuned on espeak phonemes) hears which
   sounds were actually produced, with a confidence for each.
3. espeak-ng gives the expected sounds for each word of the sentence.
4. The two sound sequences are aligned; differences become per-word issues.

Normal accent variation is not reported (for example Spanish [d]/[ð], German r variants), and
issues are only marked confident when the recogniser was sure and the word was otherwise well
aligned. The caller explains only confident issues.
"""

import logging
import tempfile
import unicodedata
from dataclasses import dataclass
from pathlib import Path

log = logging.getLogger("talegloss.gpu_worker.speech")

WHISPER_MODEL = "large-v3-turbo"
PHONEME_MODEL = "facebook/wav2vec2-xlsr-53-espeak-cv-ft"
ESPEAK_LANG = {"Spanish": "es-419", "German": "de"}
WHISPER_LANG = {"Spanish": "es", "German": "de"}
# Sound pairs that are accent variation, not errors, per language.
EQUIVALENT = {
    "Spanish": [
        {"d", "ð"},
        {"b", "β"},
        {"g", "ɣ"},
        {"e", "ɛ"},
        {"o", "ɔ"},
        {"j", "ʝ"},
        {"s", "z"},
        {"n", "ŋ"},
    ],
    "German": [
        {"r", "ʁ", "ɾ", "ʀ", "ɐ"},
        {"ɛ", "e"},
        {"ɔ", "o"},
        {"ɪ", "i"},
        {"ʊ", "u"},
        {"ç", "x"},
    ],
}
CONFIDENT_PROB = 0.7


def available() -> bool:
    try:
        import faster_whisper  # noqa: F401
        import phonemizer  # noqa: F401
        import torch

        return torch.cuda.is_available()
    except Exception:
        return False


def _norm_words(text: str) -> list[str]:
    keep = "".join(c if c.isalnum() or c.isspace() or c in "'’" else " " for c in text.lower())
    return keep.split()


def _strip(s: str) -> str:
    return unicodedata.normalize("NFD", s).replace("̃", "")  # keep IPA, drop stray tildes


def word_error_rate(expected: str, heard: str) -> float:
    e, h = _norm_words(expected), _norm_words(heard)
    if not e:
        return 1.0
    d = list(range(len(h) + 1))
    for i in range(1, len(e) + 1):
        prev, d[0] = d[0], i
        for j in range(1, len(h) + 1):
            cur = d[j]
            d[j] = min(d[j] + 1, d[j - 1] + 1, prev + (e[i - 1] != h[j - 1]))
            prev = cur
    return d[-1] / len(e)


@dataclass
class Phone:
    p: str
    prob: float = 1.0
    word: int = -1


def segment(ipa: str, vocab: set[str]) -> list[str]:
    """Splits an IPA string into units the recogniser knows (longest match first)."""
    ipa = ipa.replace("ˈ", "").replace("ˌ", "").replace("ː", "").replace("-", "").strip()
    out, i = [], 0
    max_len = max((len(v) for v in vocab), default=1)
    while i < len(ipa):
        if ipa[i].isspace():
            i += 1
            continue
        for n in range(min(max_len, len(ipa) - i), 0, -1):
            if ipa[i : i + n] in vocab:
                out.append(ipa[i : i + n])
                i += n
                break
        else:
            out.append(ipa[i])
            i += 1
    return out


def align(
    expected: list[Phone], heard: list[Phone], same
) -> list[tuple[Phone | None, Phone | None]]:
    n, m = len(expected), len(heard)
    cost = [[0.0] * (m + 1) for _ in range(n + 1)]
    for i in range(1, n + 1):
        cost[i][0] = i
    for j in range(1, m + 1):
        cost[0][j] = j
    for i in range(1, n + 1):
        for j in range(1, m + 1):
            sub = 0.0 if same(expected[i - 1].p, heard[j - 1].p) else 1.0
            cost[i][j] = min(cost[i - 1][j] + 1, cost[i][j - 1] + 1, cost[i - 1][j - 1] + sub)
    pairs: list[tuple[Phone | None, Phone | None]] = []
    i, j = n, m
    while i > 0 or j > 0:
        if (
            i > 0
            and j > 0
            and cost[i][j]
            == cost[i - 1][j - 1] + (0.0 if same(expected[i - 1].p, heard[j - 1].p) else 1.0)
        ):
            pairs.append((expected[i - 1], heard[j - 1]))
            i, j = i - 1, j - 1
        elif i > 0 and cost[i][j] == cost[i - 1][j] + 1:
            pairs.append((expected[i - 1], None))
            i -= 1
        else:
            pairs.append((None, heard[j - 1]))
            j -= 1
    return pairs[::-1]


class Assessor:
    def __init__(self) -> None:
        self._whisper = None
        self._processor = None
        self._phonemes = None

    def unload(self) -> None:
        import gc

        self._whisper = self._processor = self._phonemes = None
        gc.collect()
        try:
            import torch

            torch.cuda.empty_cache()
        except Exception:
            pass

    def _load(self) -> None:
        if self._whisper is None:
            from faster_whisper import WhisperModel

            self._whisper = WhisperModel(WHISPER_MODEL, device="cuda", compute_type="float16")
        if self._phonemes is None:
            from transformers import AutoModelForCTC, AutoProcessor

            self._processor = AutoProcessor.from_pretrained(PHONEME_MODEL)
            self._phonemes = AutoModelForCTC.from_pretrained(PHONEME_MODEL).to("cuda").eval()

    def _espeak(self, words: list[str], language: str) -> list[str]:
        import espeakng_loader
        from phonemizer import phonemize
        from phonemizer.backend.espeak.wrapper import EspeakWrapper

        EspeakWrapper.set_library(espeakng_loader.get_library_path())
        EspeakWrapper.set_data_path(espeakng_loader.get_data_path())
        return phonemize(
            words,
            language=ESPEAK_LANG[language],
            backend="espeak",
            strip=True,
            with_stress=False,
            njobs=1,
        )

    def assess(self, audio_bytes: bytes, text: str, language: str) -> dict:
        import numpy as np
        import torch
        from faster_whisper.audio import decode_audio

        self._load()
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "rec"
            path.write_bytes(audio_bytes)
            audio = decode_audio(str(path), sampling_rate=16000)
        if len(audio) < 16000 * 0.4:
            return {
                "transcript": "",
                "matched_text": False,
                "score": 0.0,
                "words": [],
                "issues": [],
            }

        segments, _ = self._whisper.transcribe(
            audio, language=WHISPER_LANG[language], beam_size=5, vad_filter=True
        )
        transcript = " ".join(s.text.strip() for s in segments).strip()
        wer = word_error_rate(text, transcript)

        # Sounds produced, with per-sound confidence.
        inputs = self._processor(audio, sampling_rate=16000, return_tensors="pt").input_values.to(
            "cuda"
        )
        with torch.no_grad():
            logits = self._phonemes(inputs).logits[0]
        probs = torch.softmax(logits, dim=-1)
        best = probs.max(dim=-1)
        ids, confs = best.indices.tolist(), best.values.tolist()
        tok = self._processor.tokenizer
        blank = tok.pad_token_id
        heard: list[Phone] = []
        prev = None
        run: list[float] = []
        for i, c in zip(ids, confs, strict=True):
            if i != prev and run and prev is not None and prev != blank:
                heard.append(Phone(tok.convert_ids_to_tokens(prev), float(np.mean(run))))
            if i != prev:
                run = []
            run.append(c)
            prev = i
        if run and prev is not None and prev != blank:
            heard.append(Phone(tok.convert_ids_to_tokens(prev), float(np.mean(run))))
        heard = [h for h in heard if h.p.strip() and h.p not in ("|", "<unk>", "<s>", "</s>")]

        # Sounds expected, word by word.
        words = text.split()
        vocab = set(tok.get_vocab())
        expected: list[Phone] = []
        for wi, ipa in enumerate(
            self._espeak([w.strip('¿¡?!.,;:«»"“”„') for w in words], language)
        ):
            expected += [Phone(p, 1.0, wi) for p in segment(_strip(ipa), vocab)]

        groups = [g for g in EQUIVALENT.get(language, [])]

        def same(a: str, b: str) -> bool:
            return a == b or any(a in g and b in g for g in groups)

        pairs = align(expected, heard, same)
        per_word = [{"word": w, "phones": 0, "ok": 0} for w in words]
        issues: list[dict] = []
        for e, h in pairs:
            if e is None:
                continue
            pw = per_word[e.word]
            pw["phones"] += 1
            if h is not None and same(e.p, h.p):
                pw["ok"] += 1
                continue
            kind = "missing" if h is None else "substituted"
            last = issues[-1] if issues else None
            if last and last["word_index"] == e.word and last["kind"] == kind:
                last["expected"] += e.p
                last["heard"] += h.p if h else ""
                last["probs"].append(h.prob if h else 1.0)
            else:
                issues.append(
                    {
                        "word_index": e.word,
                        "word": words[e.word],
                        "kind": kind,
                        "expected": e.p,
                        "heard": h.p if h else "",
                        "probs": [h.prob if h else 1.0],
                    }
                )
        for i in issues:
            pw = per_word[i["word_index"]]
            anchored = pw["phones"] > 0 and pw["ok"] / pw["phones"] >= 0.5
            i["confident"] = bool(anchored and min(i.pop("probs")) >= CONFIDENT_PROB and wer < 0.5)
        total = sum(w["phones"] for w in per_word) or 1
        return {
            "transcript": transcript,
            "matched_text": wer < 0.5,
            "word_error_rate": round(wer, 2),
            "score": round(sum(w["ok"] for w in per_word) / total, 3),
            "words": [
                {
                    "word": w["word"],
                    "score": round(w["ok"] / w["phones"], 2) if w["phones"] else None,
                }
                for w in per_word
            ],
            "issues": issues,
        }
