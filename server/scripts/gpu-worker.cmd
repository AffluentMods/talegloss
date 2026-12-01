@echo off
rem TaleGloss GPU worker: draws illustrations (and later narration) with ComfyUI on this PC.
rem Settings: %APPDATA%\TaleGloss\gpu-worker.env  (SERVER=..., TOKEN=...)
cd /d "%~dp0.."
uv run python -m talegloss.gpu_worker %*