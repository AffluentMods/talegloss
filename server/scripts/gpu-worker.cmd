@echo off
rem TaleGloss GPU worker: illustrations (ComfyUI), narration and pronunciation (if .venv-tts exists).
rem Settings: %APPDATA%\TaleGloss\gpu-worker.env  (SERVER=..., TOKEN=...)
cd /d "%~dp0.."
set PYTHONPATH=%CD%
if exist ".venv-tts\Scripts\python.exe" (
  ".venv-tts\Scripts\python.exe" -m talegloss.gpu_worker %*
) else (
  uv run python -m talegloss.gpu_worker %*
)
