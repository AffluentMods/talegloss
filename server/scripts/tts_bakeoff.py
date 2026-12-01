"""Narration test: designs each narrator voice and reads sample passages, through the same code
path the GPU worker uses. Writes chapter audio and timings for listening.

    $env:PYTHONPATH="."; .venv-tts\\Scripts\\python.exe scripts\\tts_bakeoff.py --out <folder>
"""

import argparse
import json
import time
from pathlib import Path

from talegloss.gpu_worker.tts import Narrator
from talegloss.voices import NARRATORS

PASSAGES = {
    "es-MX": [
        "Es invierno en el pueblo. Hay mucha nieve.",
        "Lupita sale de su casa con su suéter amarillo.",
        "—¡Mira, un zorro! —dice Lupita—. ¿Qué onda, amiguito?",
        "El zorro la mira con curiosidad. No tiene miedo.",
        "—Ahorita vengo —le dice ella—, te traigo un pedazo de pan.",
    ],
    "de-DE": [
        "Es ist Winter im Dorf. Überall liegt Schnee.",
        "Lena zieht ihre gelbe Jacke an und geht in den Wald.",
        "„Schau mal, ein Fuchs!“, ruft sie leise.",
        "Der Fuchs bleibt stehen und sieht sie neugierig an.",
        "„Ich rufe dich morgen wieder an“, sagt ihr Vater am Telefon.",
    ],
}
LANG = {"es-MX": "Spanish", "de-DE": "German"}


def segments(code: str, voice: str) -> list[dict]:
    out = []
    for pi, para in enumerate(PASSAGES[code]):
        out.append({"id": f"c0p{pi}s0", "text": para, "voice": voice, "paragraph_start": True})
    return out


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", type=Path, required=True)
    args = ap.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    n = Narrator()
    report = []
    for code, voices in NARRATORS.items():
        for name, spec in voices.items():
            key = f"narrator-{name}"
            started = time.monotonic()
            audio = n.narrate(
                LANG[code],
                {key: {"instruct": spec["instruct"]}},
                segments(code, key),
                fetch=lambda u: b"",
            )
            secs = time.monotonic() - started
            path = args.out / f"{code}-{name}.{audio.format}"
            path.write_bytes(audio.data)
            report.append(
                {
                    "file": path.name,
                    "audio_seconds": audio.duration,
                    "generation_seconds": round(secs, 1),
                    "segments": audio.segments,
                }
            )
            print(f"{path.name}: {audio.duration:.1f}s of audio in {secs:.1f}s")
            n.unload()
    (args.out / "timings.json").write_text(
        json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8"
    )


if __name__ == "__main__":
    main()
