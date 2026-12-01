from __future__ import annotations

import time
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from mon_server.core.config import Settings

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


def wait_ready(client: TestClient, timeout: float = 60) -> TestClient:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if client.get("/ready").status_code == 200:
            return client
        if client.get("/health").status_code != 200:
            raise AssertionError("startup failed")
        time.sleep(0.02)
    raise AssertionError("not ready in time")


@pytest.fixture(scope="session")
def real_client(settings) -> TestClient:
    """The real app with the real tokenizers, loaded once per session."""
    from mon_server.main import create_app

    with TestClient(create_app(settings)) as client:
        yield wait_ready(client)
