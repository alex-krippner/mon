"""Building test apps: fake tokenizers, and account and sync services of the test's choice."""

from __future__ import annotations

from collections.abc import Iterator
from contextlib import contextmanager
from typing import Any

from fastapi.testclient import TestClient

from mon_server.core.config import Settings
from mon_server.dictionary.adapters.catalog import StaticDictionaryCatalog
from mon_server.dictionary.service import LookupService
from mon_server.main import Services, create_app
from mon_server.tokenize.adapters.catalog import StaticCatalog
from mon_server.tokenize.service import TokenizeService
from tests.conftest import wait_ready
from tests.fakes import FakeTokenizer


def services(**overrides: Any) -> Services:
    defaults: dict[str, Any] = {
        "tokenize": TokenizeService(StaticCatalog([FakeTokenizer("de")])),
        "lookup": LookupService(StaticDictionaryCatalog([])),
    }
    return Services(**(defaults | overrides))


@contextmanager
def running(built: Services, **settings: Any) -> Iterator[TestClient]:
    """A started, ready client of an app with these services."""
    settings.setdefault("exit_on_startup_failure", False)
    with TestClient(create_app(Settings(**settings), lambda _: built)) as client:
        yield wait_ready(client)


def bearer(token: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}"}
