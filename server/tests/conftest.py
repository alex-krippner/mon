from __future__ import annotations

from pathlib import Path

import pytest

from mon_server.core.config import Settings

DATA_DIR = Path(__file__).resolve().parent.parent / "data"


def has_packs() -> bool:
    return (DATA_DIR / "sudachi-core" / "pack.json").exists()


def pytest_collection_modifyitems(config, items):
    """Tests that load the real packs are skipped, loudly, when they were not fetched."""
    if has_packs():
        return
    skip = pytest.mark.skip(reason="packs missing: run uv run python scripts/fetch_packs.py")
    for item in items:
        if "data" in item.keywords:
            item.add_marker(skip)


@pytest.fixture(scope="session")
def settings() -> Settings:
    return Settings(data_dir=DATA_DIR, exit_on_startup_failure=False)
