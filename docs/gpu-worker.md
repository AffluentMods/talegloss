# GPU worker

The GPU worker runs on the PC with the graphics card, next to ComfyUI. It draws illustrations for
AI-written books, narrates books and listens to pronunciation. It only makes outbound HTTPS requests to
the server; ComfyUI stays bound to localhost and nothing on the PC accepts connections.

## Setup

1. On the server, read the worker token (created on first start):
   ```bash
   sudo cat /path/to/talegloss-data/.gpu_worker_token
   ```
2. On the PC, put it in `%APPDATA%\TaleGloss\gpu-worker.env`:
   ```
   SERVER=https://talegloss.home.lan
   TOKEN=<the token>
   ```
   Optional: `CA=C:\path\to\rootCA.crt` if the server's certificate authority is not installed in
   Windows, and `COMFYUI=http://127.0.0.1:8188` if ComfyUI runs elsewhere.

   If Traefik requires a client certificate (mTLS), add the PEM certificate and private key paths
   to `gpu-worker.env` (or pass `--client-cert` / `--client-key`, or set the environment variables
   `TALEGLOSS_CLIENT_CERT` and `TALEGLOSS_CLIENT_KEY`):
   ```
   CLIENT_CERT=C:\path\to\client.crt
   CLIENT_KEY=C:\path\to\client.key
   ```
   If the certificate and key are combined in a single PEM file, `CLIENT_CERT` alone is enough.
   Without these settings, the worker connects without a client certificate.
3. Start ComfyUI, then the worker:
   ```
   server\scripts\gpu-worker.cmd
   ```
   To start it at sign-in, put a shortcut to `gpu-worker.cmd` in `shell:startup`.

## Narration and speech (optional)

Illustrations need only ComfyUI. Narration (Qwen3-TTS) and pronunciation assessment
(faster-whisper and a phoneme recogniser) need a separate Python environment with CUDA PyTorch:

```
cd server
uv venv .venv-tts --python 3.12
uv pip install --python .venv-tts\Scripts\python.exe torch torchaudio --index-url https://download.pytorch.org/whl/cu128
uv pip install --python .venv-tts\Scripts\python.exe qwen-tts soundfile httpx truststore pillow "huggingface_hub[hf_xet]" faster-whisper phonemizer-fork espeakng-loader
```

Then run the worker from that environment so it also claims narration and speech jobs:

```
set PYTHONPATH=.
.venv-tts\Scripts\python.exe -m talegloss.gpu_worker
```

The first narration and assessment download models (about 9 GB and 3 GB). ffmpeg on the PATH gives
smaller M4A audio; without it the worker writes Ogg Vorbis. Before narration or speech jobs the
worker asks ComfyUI to free its VRAM, and unloads its own models afterwards.

## Behaviour

- While ComfyUI is not reachable, the worker claims nothing and checks again every 30 seconds.
  Jobs wait on the server until the PC is back.
- Every half minute the worker tells the server that it is still busy. The app shows whether the PC
  is on and how many jobs wait for it. Pronunciation goes before drawing and narrating.
- Cancelling or deleting a book in the app stops its narration on the PC within half a minute.
- A finished result whose upload fails is sent again up to three times, for about a minute and a half.
- The first chapter of an audiobook designs each voice; the clip is kept on the server and later
  chapters copy it. Update the worker (`git pull`) whenever you update the server.
- Each book gets one reference image per main character first (animals in their natural stance);
  the cover and scenes pass those references to Qwen Image 2.1 so characters stay consistent.
- Typical time on an RTX 4090 with the turbo workflow: 4 s per image without references, about
  10 s with them.
- Images are stored on the server; ComfyUI also keeps its own copies under
  `ComfyUI\output\talegloss` and uploaded references under `ComfyUI\input\talegloss`. Those
  folders can be emptied at any time.
