"""Checks the pronunciation assessor end to end with synthetic speech.

A correct reading should score high with no confident issues; a reading with 'pero' instead of
'perro' should be flagged on 'perro' (tapped r instead of the trill).

    $env:PYTHONPATH="."; .venv-tts\\Scripts\\python.exe scripts\\speech_check.py
"""

import json

from talegloss.gpu_worker.speech import Assessor
from talegloss.gpu_worker.tts import Narrator
from talegloss.voices import NARRATORS

EXPECTED = "El perro corre rápido por el parque."
READINGS = {"correct": EXPECTED, "pero instead of perro": "El pero corre rápido por el parque."}


def main() -> None:
    n = Narrator()
    voice = {"v": {"instruct": NARRATORS["es-MX"]["lucia"]["instruct"]}}
    clips = {}
    for name, text in READINGS.items():
        seg = [{"id": "s", "text": text, "voice": "v", "paragraph_start": True}]
        clips[name] = n.narrate("Spanish", voice, seg, fetch=lambda u: b"").data
    n.unload()

    a = Assessor()
    for name, data in clips.items():
        result = a.assess(data, EXPECTED, "Spanish")
        confident = [i for i in result["issues"] if i["confident"]]
        print(f"\n== {name} ==")
        print(f"transcript: {result['transcript']}")
        print(f"score: {result['score']}  matched_text: {result['matched_text']}")
        print("words:", json.dumps(result["words"], ensure_ascii=False))
        print("confident issues:", json.dumps(confident, ensure_ascii=False))
        print("all issues:", json.dumps(result["issues"], ensure_ascii=False))
    a.unload()


if __name__ == "__main__":
    main()
