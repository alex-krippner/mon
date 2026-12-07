"""Settings, read only from environment variables (MON_*), so the image runs on any host."""

from __future__ import annotations

from pathlib import Path

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="MON_", frozen=True)

    data_dir: Path = Field(
        default=Path(__file__).resolve().parents[3] / "data",
        description="Where scripts/fetch_packs.py put the packs: <data_dir>/<pack id>/pack.dat",
    )
    max_body_bytes: int = Field(default=512 * 1024, description="Larger requests get 413")
    max_in_flight: int = Field(
        default=4,
        description="API requests one instance works on at once; more get 503 + Retry-After. "
        "Behind a proxy with its own concurrency limit, set it to that hard limit",
    )
    rate_limit_per_minute: int = Field(
        default=120, description="Requests per client IP per minute and instance; more get 429"
    )
    trusted_proxy_hops: int = Field(
        default=0,
        description="Proxies in front of the app that append to X-Forwarded-For (1 behind "
        "Hetzner's load balancer); the rate limit keys on the address the outermost one saw",
    )
    exit_on_startup_failure: bool = Field(
        default=True,
        description="Exit when the tokenizers or dictionaries fail to load, so the host restarts "
        "the machine instead of keeping one that never gets ready",
    )
    log_level: str = "INFO"

    # Accounts and sync (ADR 6, 9). Without a database URL their routes answer 503 not-configured.
    database_url: str | None = Field(
        default=None,
        description="SQLAlchemy URL of Postgres, e.g. postgresql+psycopg://mon:<password>@db/mon",
    )
    database_pool_size: int = Field(default=5, description="Connections per instance")
    max_sync_body_bytes: int = Field(
        default=16 * 1024 * 1024,
        description="Body cap of POST /v1/sync, which carries readings of up to 2 MB of text",
    )
    jwt_secret: str | None = Field(
        default=None, description="Signs the access tokens (HS256); at least 32 bytes"
    )
    jwt_previous_secrets: list[str] = Field(
        default=[],
        description="Older secrets still accepted for access tokens during a rotation (JSON list)",
    )
    google_client_ids: list[str] = Field(
        default=[],
        description="OAuth client ids whose Google ID tokens are accepted (JSON list): the web "
        "client id that Android uses as server client id, and the desktop client id",
    )
    access_token_minutes: int = 15
    refresh_token_days: int = 60
    dev_sign_in: bool = Field(
        default=False,
        description="Enables POST /v1/auth/dev, which signs in a named account without Google. "
        "For local development only: never set it on a deployed server",
    )
