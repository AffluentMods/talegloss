# Setup

## Backend (development)

Requires Python 3.12 and [uv](https://docs.astral.sh/uv/).

```
cd server
uv sync
uv run pytest
uv run uvicorn talegloss.main:app --reload
```

Settings come from environment variables prefixed `TALEGLOSS_`, or a `server/.env` file.
See `talegloss/config.py` for the full list.

`GET /api/health` answers `{"status", "database", "worker"}`. Without a database the API still
starts, and it answers 503. Without the background worker (`uv run python -m talegloss.worker`) the
status is `degraded`: reading works, imports and book writing wait.
Without `TALEGLOSS_ANTHROPIC_API_KEY`, AI features report that Claude is not configured.

Tests run on SQLite. To run them on Postgres, as CI also does, give them an empty database of
their own. Every test empties it:

```
TALEGLOSS_TEST_DATABASE_URL=postgresql+asyncpg://user:password@127.0.0.1:5432/talegloss_tests uv run pytest
```

Migrations (needs Postgres):

```
uv run alembic upgrade head
```

## Backend (server)

On the Docker host:

```
cd deploy
cp .env.example .env      # fill it in
chmod 600 .env
docker compose up -d --build
curl -s http://127.0.0.1:8095/api/health
```

The `migrate` service runs `alembic upgrade head` before the API starts. Book files go to
`TALEGLOSS_MEDIA_DIR`. The API listens on `127.0.0.1` only; put a reverse proxy in front of it.

## Android

Requires Android Studio (or JDK 17+ and the Android SDK with platform 37.2).

```
cd android
./gradlew assembleDebug
```

The debug APK is written to `android/app/build/outputs/apk/debug/`.

## ComfyUI

The GPU worker drives a local ComfyUI on `http://127.0.0.1:8188`. The bundled workflow,
`server/comfy_workflows/qwen_image_2_1_turbo.json`, expects these files in ComfyUI's models folder:

| Folder | File |
|---|---|
| `diffusion_models` | `qwen_image_2.1_int8_convrot.safetensors` |
| `loras` | `qwen_image_2.1_turbo_lora_avg_rank_178_bf16.safetensors` |
| `text_encoders` | `qwen3vl_8b_int8_convrot.safetensors` |
| `vae` | `qwen_image_2.1_vae_bf16.safetensors` |

No custom nodes are needed. Keep ComfyUI bound to localhost.

To repeat the character-consistency test:

```
cd server
uv run python scripts/spike_character_consistency.py --out ./spike-output
```
