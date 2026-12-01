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
# Fallbacks for jobs queued before the server sent espeak and whisper codes in the payload.
ESPEAK_LANG = {"Spanish": "es-419", "German": "de"}
WHISPER_LANG = {"Spanish": "es", "German": "de"}
# espeak-ng readings for these are too rough to judge single sounds; only the transcript is used.
TRANSCRIPT_ONLY = {"ja"}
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
# (expected, heard) pairs that are acceptable in one direction only. Spanish: trilling a single r
# is fine (over-trilling), but a tap where the trill belongs is a real error (perro -> pero).
ONE_WAY_OK = {"Spanish": {("ɾ", "r")}, "German": set()}
EQUIVALENT.update(
    {
        "French": [{"ʁ", "r", "ʀ"}, {"e", "ɛ"}, {"o", "ɔ"}, {"ø", "œ"}, {"a", "ɑ"}],
        "Italian": [{"e", "ɛ"}, {"o", "ɔ"}, {"s", "z"}, {"r", "ɾ"}],
        "Portuguese": [{"e", "ɛ"}, {"o", "ɔ"}, {"ʁ", "x", "h", "χ"}, {"d", "dʒ"}, {"t", "tʃ"}],
        "Russian": [{"e", "ɛ"}, {"o", "ɐ", "a", "ə"}, {"i", "ɪ", "ɨ"}, {"r", "ɾ"}],
        "Korean": [{"ɾ", "l"}, {"b", "p"}, {"d", "t"}, {"g", "k"}],
        "Chinese": [{"ə", "ɤ"}, {"i", "ɨ"}],
    }
)
# Sounds the recogniser often misses when spoken quickly; a "missing" one is never reported as certain.
WEAK_SOUNDS = {"ɾ", "ə", "ɐ", "h", "ʔ"}
CONFIDENT_PROB = 0.6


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


def _chars(text: str) -> list[str]:
    """Letters of an unspaced script, one per unit, without punctuation."""
    return [c for c in text if c.isalnum()]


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


def cuda_dlls() -> None:
    """On Windows, lets faster-whisper (CTranslate2) find the CUDA 12 libraries PyTorch ships."""
    import os
    import sys

    if sys.platform != "win32":
        return
    try:
        import torch

        lib = Path(torch.__file__).parent / "lib"
        if lib.is_dir():
            os.add_dll_directory(str(lib))
            os.environ["PATH"] = str(lib) + os.pathsep + os.environ.get("PATH", "")
    except Exception:
        pass


def load_audio(data: bytes, rate: int = 16000):
    """Decodes any audio (M4A/AAC, Ogg, WAV, MP3) to mono float32 at `rate` using ffmpeg."""
    import shutil
    import subprocess

    import numpy as np

    ffmpeg = shutil.which("ffmpeg")
    if ffmpeg is None:
        import io

        import soundfile as sf

        arr, sr = sf.read(io.BytesIO(data), dtype="float32")
        if arr.ndim > 1:
            arr = arr.mean(axis=1)
        if sr != rate:
            idx = np.linspace(0, len(arr) - 1, int(len(arr) * rate / sr))
            arr = np.interp(idx, np.arange(len(arr)), arr).astype(np.float32)
        return arr
    with tempfile.TemporaryDirectory() as d:
        src = Path(d) / "in"
        src.write_bytes(data)
        out = subprocess.run(
            [
                ffmpeg,
                "-loglevel",
                "error",
                "-i",
                str(src),
                "-ac",
                "1",
                "-ar",
                str(rate),
                "-f",
                "f32le",
                "-",
            ],
            check=True,
            capture_output=True,
        ).stdout
    return np.frombuffer(out, dtype=np.float32).copy()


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
            cuda_dlls()
            from faster_whisper import WhisperModel

            self._whisper = WhisperModel(WHISPER_MODEL, device="cuda", compute_type="float16")
        if self._phonemes is None:
            import json

            from huggingface_hub import hf_hub_download
            from transformers import AutoModelForCTC, Wav2Vec2FeatureExtractor

            # The model's own sound vocabulary, read directly: the transformers tokenizer would
            # demand a phonemizer package for nothing (we only decode ids to sounds).
            vocab = json.loads(
                Path(hf_hub_download(PHONEME_MODEL, "vocab.json")).read_text(encoding="utf-8")
            )
            self._vocab = vocab
            self._id_to_sound = {i: s for s, i in vocab.items()}
            self._blank = vocab.get("<pad>", 0)
            self._processor = Wav2Vec2FeatureExtractor.from_pretrained(PHONEME_MODEL)
            self._phonemes = AutoModelForCTC.from_pretrained(PHONEME_MODEL).to("cuda").eval()

    def _espeak(self, words: list[str], voice: str) -> list[str]:
        import espeakng_loader
        from phonemizer import phonemize
        from phonemizer.backend.espeak.wrapper import EspeakWrapper

        EspeakWrapper.set_library(espeakng_loader.get_library_path())
        EspeakWrapper.set_data_path(espeakng_loader.get_data_path())
        return phonemize(
            words,
            language=voice,
            backend="espeak",
            strip=True,
            with_stress=False,
            njobs=1,
        )

    def assess(
        self,
        audio_bytes: bytes,
        text: str,
        language: str,
        espeak: str | None = None,
        whisper: str | None = None,
        unspaced: bool = False,
    ) -> dict:
        """language is the model name ("Spanish"); espeak and whisper are codes from the server.

        unspaced: the script has no spaces between words (Chinese, Japanese), so each character
        is scored as a unit and the transcript is compared character by character.
        """
        import numpy as np
        import torch

        self._load()
        audio = load_audio(audio_bytes)
        if len(audio) < 16000 * 0.4:
            return {
                "transcript": "",
                "matched_text": False,
                "score": 0.0,
                "words": [],
                "issues": [],
            }

        segments, _ = self._whisper.transcribe(
            audio,
            language=whisper or WHISPER_LANG.get(language),
            beam_size=5,
            vad_filter=True,
        )
        transcript = " ".join(s.text.strip() for s in segments).strip()
        if unspaced:
            wer = word_error_rate(" ".join(_chars(text)), " ".join(_chars(transcript)))
        else:
            wer = word_error_rate(text, transcript)
        voice = espeak or ESPEAK_LANG.get(language)
        if voice is None or voice in TRANSCRIPT_ONLY:
            units = _chars(text) if unspaced else text.split()
            return {
                "transcript": transcript,
                "matched_text": wer < 0.5,
                "word_error_rate": round(wer, 2),
                "score": round(max(0.0, 1 - wer), 3),
                "words": [{"word": w, "score": None} for w in units],
                "issues": [],
                "transcript_only": True,
            }

        # Sounds produced, with per-sound confidence.
        inputs = self._processor(audio, sampling_rate=16000, return_tensors="pt").input_values.to(
            "cuda"
        )
        with torch.no_grad():
            logits = self._phonemes(inputs).logits[0]
        probs = torch.softmax(logits, dim=-1)
        best = probs.max(dim=-1)
        ids, confs = best.indices.tolist(), best.values.tolist()
        blank = self._blank
        sound = self._id_to_sound
        heard: list[Phone] = []
        prev = None
        run: list[float] = []
        for i, c in zip(ids, confs, strict=True):
            if i != prev and run and prev is not None and prev != blank:
                heard.append(Phone(sound.get(prev, ""), float(np.mean(run))))
            if i != prev:
                run = []
            run.append(c)
            prev = i
        if run and prev is not None and prev != blank:
            heard.append(Phone(sound.get(prev, ""), float(np.mean(run))))
        heard = [h for h in heard if h.p.strip() and h.p not in ("|", "<unk>", "<s>", "</s>")]

        # Sounds expected, word by word.
        words = _chars(text) if unspaced else text.split()
        vocab = set(self._vocab)
        expected: list[Phone] = []
        for wi, ipa in enumerate(self._espeak([w.strip('¿¡?!.,;:«»"“”„') for w in words], voice)):
            expected += [Phone(p, 1.0, wi) for p in segment(_strip(ipa), vocab)]

        groups = [g for g in EQUIVALENT.get(language, [])]

        one_way = ONE_WAY_OK.get(language, set())

        def same(a: str, b: str) -> bool:
            return a == b or (a, b) in one_way or any(a in g and b in g for g in groups)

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
            weak_miss = i["kind"] == "missing" and all(
                ch in WEAK_SOUNDS for ch in segment(i["expected"], set(WEAK_SOUNDS))
            )
            i["confident"] = bool(
                anchored and not weak_miss and min(i.pop("probs")) >= CONFIDENT_PROB and wer < 0.5
            )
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
