"""Chapter narration with Qwen3-TTS on the local GPU.

Voices: a narrator or character voice is designed once from a text description (VoiceDesign model),
speaking a fixed reference line. That clip is returned to the server and passed back for every
later chapter, where the Base model clones it, so a voice never drifts between chapters.

Each sentence is synthesised on its own and the clips are joined with pauses, so the start and end
of every sentence in the final audio are known exactly.
"""

from __future__ import annotations

import gc
import io
import logging
import shutil
import subprocess
import tempfile
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path

try:
    import numpy as np
except ImportError:  # a PC that only draws; `available` says no
    np = None

log = logging.getLogger("talegloss.gpu_worker.tts")

DESIGN_MODEL = "Qwen/Qwen3-TTS-12Hz-1.7B-VoiceDesign"
CLONE_MODEL = "Qwen/Qwen3-TTS-12Hz-1.7B-Base"
BATCH = 8
SENTENCE_GAP = 0.35  # seconds of silence between sentences
PARAGRAPH_GAP = 0.8

# Fixed lines each designed voice speaks; their transcripts are the clone references' text.
REFERENCE_LINES = {
    "Spanish": "Hola. Hoy te voy a contar una historia, despacio y con mucho cariño, para que la disfrutes.",
    "German": "Hallo. Heute erzähle ich dir eine Geschichte, ganz ruhig und deutlich, damit du gut zuhören kannst.",
}


def available() -> bool:
    try:
        import qwen_tts  # noqa: F401
        import torch

        return torch.cuda.is_available()
    except Exception:
        return False


class NarrationStopped(RuntimeError):
    """The narration was cancelled while it was being made."""


@dataclass
class ChapterAudio:
    data: bytes
    format: str
    duration: float
    segments: list[dict]
    references: dict[str, bytes]  # voice key -> WAV of newly designed reference clips


class Narrator:
    def __init__(self) -> None:
        self._design = None
        self._clone = None

    def _load(self, name: str):
        import torch
        from qwen_tts import Qwen3TTSModel

        kwargs = {"device_map": "cuda:0", "dtype": torch.bfloat16}
        try:
            import flash_attn  # noqa: F401

            kwargs["attn_implementation"] = "flash_attention_2"
        except ImportError:
            pass
        log.info("loading %s", name)
        return Qwen3TTSModel.from_pretrained(name, **kwargs)

    def unload(self) -> None:
        self._design = None
        self._clone = None
        gc.collect()
        try:
            import torch

            torch.cuda.empty_cache()
        except Exception:
            pass

    def design(self, language: str, instruct: str) -> tuple[np.ndarray, int]:
        if self._design is None:
            self._design = self._load(DESIGN_MODEL)
        wavs, sr = self._design.generate_voice_design(
            text=REFERENCE_LINES.get(language, REFERENCE_LINES["Spanish"]),
            language=language,
            instruct=instruct,
        )
        return np.asarray(wavs[0], dtype=np.float32), sr

    def narrate(
        self,
        language: str,
        voices: dict,
        segments: list[dict],
        fetch: Callable[[str], bytes],
        stop: Callable[[], bool] = lambda: False,
    ) -> ChapterAudio:
        """voices: key -> {instruct, reference?}; fetch(url) -> bytes for existing reference clips.
        `stop` is asked between steps; when it says yes this raises NarrationStopped."""
        if not segments:
            raise ValueError("this chapter has no text to read aloud")
        import soundfile as sf

        refs: dict[str, tuple[np.ndarray, int]] = {}
        new_refs: dict[str, bytes] = {}
        for key, v in voices.items():
            if stop():
                raise NarrationStopped
            if v.get("reference"):
                arr, sr = sf.read(io.BytesIO(fetch(v["reference"])), dtype="float32")
                refs[key] = (arr if arr.ndim == 1 else arr.mean(axis=1), sr)
            else:
                arr, sr = self.design(language, v["instruct"])
                refs[key] = (arr, sr)
                buf = io.BytesIO()
                sf.write(buf, arr, sr, format="WAV")
                new_refs[key] = buf.getvalue()
        if self._design is not None:  # free its memory before loading the clone model
            self._design = None
            gc.collect()

        if self._clone is None:
            self._clone = self._load(CLONE_MODEL)
        ref_text = REFERENCE_LINES.get(language, REFERENCE_LINES["Spanish"])
        prompts = {
            k: self._clone.create_voice_clone_prompt(ref_audio=r, ref_text=ref_text)
            for k, r in refs.items()
        }

        clips: dict[str, np.ndarray] = {}
        rate = 0
        for key in voices:
            items = [s for s in segments if s["voice"] == key]
            for start in range(0, len(items), BATCH):
                if stop():
                    raise NarrationStopped
                batch = items[start : start + BATCH]
                wavs, sr = self._clone.generate_voice_clone(
                    text=[s["text"] for s in batch],
                    language=[language] * len(batch),
                    voice_clone_prompt=prompts[key],
                )
                rate = sr
                for s, w in zip(batch, wavs, strict=True):
                    clips[s["id"]] = _trim(np.asarray(w, dtype=np.float32), sr)

        parts: list[np.ndarray] = []
        timings: list[dict] = []
        t = 0.0
        for i, s in enumerate(segments):
            if i > 0:
                gap = PARAGRAPH_GAP if s.get("paragraph_start") else SENTENCE_GAP
                parts.append(np.zeros(int(gap * rate), dtype=np.float32))
                t += gap
            clip = clips[s["id"]]
            timings.append(
                {"id": s["id"], "start": round(t, 3), "end": round(t + len(clip) / rate, 3)}
            )
            parts.append(clip)
            t += len(clip) / rate
        audio = np.concatenate(parts) if parts else np.zeros(1, dtype=np.float32)
        data, fmt = _encode(audio, rate)
        return ChapterAudio(
            data=data,
            format=fmt,
            duration=round(len(audio) / rate, 3),
            segments=timings,
            references=new_refs,
        )


def _trim(wav: np.ndarray, sr: int, threshold: float = 0.01) -> np.ndarray:
    """Removes leading and trailing near-silence so pauses are controlled by the joiner."""
    loud = np.where(np.abs(wav) > threshold)[0]
    if len(loud) == 0:
        return wav
    pad = int(0.03 * sr)
    return wav[max(0, loud[0] - pad) : min(len(wav), loud[-1] + pad)]


def _encode(audio: np.ndarray, rate: int) -> tuple[bytes, str]:
    """AAC in M4A via ffmpeg when available (small, seeks precisely); Ogg Vorbis otherwise."""
    import soundfile as sf

    peak = float(np.max(np.abs(audio))) or 1.0
    audio = (audio / peak * 0.9).astype(np.float32)
    ffmpeg = shutil.which("ffmpeg")
    if ffmpeg:
        with tempfile.TemporaryDirectory() as d:
            wav, m4a = Path(d) / "in.wav", Path(d) / "out.m4a"
            sf.write(wav, audio, rate, subtype="PCM_16")
            subprocess.run(
                [
                    ffmpeg,
                    "-y",
                    "-loglevel",
                    "error",
                    "-i",
                    str(wav),
                    "-ac",
                    "1",
                    "-c:a",
                    "aac",
                    "-b:a",
                    "64k",
                    "-movflags",
                    "+faststart",
                    str(m4a),
                ],
                check=True,
            )
            return m4a.read_bytes(), "m4a"
    buf = io.BytesIO()
    sf.write(buf, audio, rate, format="OGG", subtype="VORBIS")
    return buf.getvalue(), "ogg"
