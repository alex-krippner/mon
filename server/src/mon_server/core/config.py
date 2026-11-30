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
        description="Requests one instance works on at once; more get 503 + Retry-After. "
        "Fly's soft limit uses the same number to start another machine.",
    )
    rate_limit_per_minute: int = Field(
        default=120, description="Requests per client IP per minute and instance; more get 429"
    )
    trusted_proxy_hops: int = Field(
        default=0,
        description="Proxies in front of the app that append to X-Forwarded-For (1 behind Fly's "
        "or Hetzner's load balancer); the rate limit keys on the address the outermost one saw",
    )
    log_level: str = "INFO"
