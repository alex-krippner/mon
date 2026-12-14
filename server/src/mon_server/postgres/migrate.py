"""Runs the Alembic migrations. The deploy runs it once before new instances start (ADR 8), never
the app itself (two instances would race):

    python -m mon_server.postgres.migrate        # upgrade MON_DATABASE_URL to the newest revision
"""

from __future__ import annotations

import sys
from pathlib import Path

from alembic import command
from alembic.config import Config

MIGRATIONS = Path(__file__).resolve().parent / "migrations"


def alembic_config(url: str) -> Config:
    config = Config()
    config.set_main_option("script_location", str(MIGRATIONS))
    # ConfigParser interpolates %, which URL-encoded passwords contain.
    config.set_main_option("sqlalchemy.url", url.replace("%", "%%"))
    return config


def upgrade(url: str, revision: str = "head") -> None:
    command.upgrade(alembic_config(url), revision)


def main() -> None:
    from mon_server.core.config import Settings

    url = Settings().database_url
    if not url:
        sys.exit("MON_DATABASE_URL is not set")
    upgrade(url)


if __name__ == "__main__":
    main()
