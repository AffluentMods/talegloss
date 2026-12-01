"""Verifies narration samples by transcribing them back and checking the sentence timings.

For each sample: Whisper's transcript is compared with the source text (word error rate), and each
sentence's audio slice, cut at the stored timings, is transcribed on its own to confirm the
timings line up with the words.

    $env:PYTHONPATH="."; .venv-tts\\Scripts\\python.exe scripts\\check_narration.py <samples folder>
"""

import json
import sys
from pathlib import Path

from faster_whisper import WhisperModel

from talegloss.gpu_worker.speech import cuda_dlls, load_audio, word_error_rate

sys.path.insert(0, str(Path(__file__).parent))
from tts_bakeoff import PASSAGES  # noqa: E402


def main() -> None:
    folder = Path(sys.argv[1])
    report = json.loads((folder / "timings.json").read_text(encoding="utf-8"))
    cuda_dlls()
    model = WhisperModel("large-v3-turbo", device="cuda", compute_type="float16")
    for item in report:
        code = item["file"][:5]
        lang = code.split("-")[0]
        texts = PASSAGES[code]
        audio = load_audio((folder / item["file"]).read_bytes())
        segs, _ = model.transcribe(audio, language=lang, beam_size=5)
        heard = " ".join(s.text.strip() for s in segs)
        wer = word_error_rate(" ".join(texts), heard)
        slice_wers = []
        for t, seg in zip(texts, item["segments"], strict=True):
            clip = audio[int(seg["start"] * 16000) : int(seg["end"] * 16000)]
            s2, _ = model.transcribe(clip, language=lang, beam_size=5)
            slice_wers.append(round(word_error_rate(t, " ".join(x.text.strip() for x in s2)), 2))
        print(f"{item['file']}: whole WER {wer:.2f}; per-sentence WER {slice_wers}")
        print(f"   heard: {heard}")


if __name__ == "__main__":
    main()
