"""Settings, read from environment variables (prefix TALEGLOSS_) or a .env file."""

from decimal import Decimal
from functools import lru_cache
from pathlib import Path

from pydantic import Field, SecretStr
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_prefix="TALEGLOSS_",
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
        # A line left empty in .env means "not set", never an empty secret or key.
        env_ignore_empty=True,
    )

    # "development" also serves the interactive API docs. Anything else keeps them off.
    environment: str = "production"

    # Postgres, as an SQLAlchemy async URL.
    database_url: str = "postgresql+asyncpg://talegloss:talegloss@localhost:5432/talegloss"

    # Where book images, audio and imports are written.
    storage_root: Path = Path("./data")

    # Token the GPU worker on the PC uses. Left empty, one is generated in storage_root.
    gpu_worker_token: SecretStr | None = None

    # One-time code needed to create the owner account. Left empty, one is generated in
    # storage_root (.setup_code) and written to the server log while no account exists.
    setup_code: SecretStr | None = None

    # Signs access tokens. Left empty, one is generated on first run and kept in storage_root.
    jwt_secret: SecretStr | None = None

    # Claude. Left empty, AI features report "not configured" instead of failing at startup.
    anthropic_api_key: SecretStr | None = None

    # Most the whole household may spend on AI in a month, on top of each person's own budget.
    # Left empty, only the personal budgets apply.
    server_budget_usd: Decimal | None = Field(default=None, ge=0)

    # Model per role. Nothing else in the code names a model.
    model_fast: str = "claude-haiku-5-5"
    model_standard: str = "claude-sonnet-5-5"
    model_writer: str = "claude-opus-5-5"

    # ComfyUI, reached only by the GPU worker on the PC. Never exposed to the network.
    comfyui_url: str = "http://127.0.0.1:8188"
    comfyui_timeout_seconds: float = 900.0


@lru_cache
def get_settings() -> Settings:
    return Settings()
