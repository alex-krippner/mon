from __future__ import annotations

import time
from collections.abc import Iterator
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from mon_server.core.config import Settings
from mon_server.main import create_app

DATA_DIR = Path(__file__).resolve().parent.parent / "data"


def has_packs() -> bool:
    return (DATA_DIR / "sudachi-core" / "pack.json").exists()


def pytest_collection_modifyitems(config, items):
    """Tests in tests/postgres/ are marked `postgres`. Tests that load the real packs are skipped,
    loudly, when they were not fetched."""
    for item in items:
        if item.path.parent.name == "postgres":
            item.add_marker(pytest.mark.postgres)
    if has_packs():
        return
    skip = pytest.mark.skip(reason="packs missing: run uv run python scripts/fetch_packs.py")
    for item in items:
        if "data" in item.keywords:
            item.add_marker(skip)


@pytest.fixture(scope="session")
def settings() -> Settings:
    return Settings(data_dir=DATA_DIR, exit_on_startup_failure=False)


def wait_ready(client: TestClient, seconds: float = 30) -> TestClient:
    deadline = time.monotonic() + seconds
    while client.get("/ready").status_code != 200:
        assert client.get("/health").status_code == 200, "startup failed"
        assert time.monotonic() < deadline, "the app never became ready"
        time.sleep(0.05)
    return client


@pytest.fixture(scope="session")
def real_client(settings: Settings) -> Iterator[TestClient]:
    """The real app with the real packs and models, started once for all tests that need it."""
    with TestClient(create_app(settings)) as client:
        yield wait_ready(client)
