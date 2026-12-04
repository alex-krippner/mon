"""The composition root: loading in the background, readiness, a failed start, the mounted routes.

The services are fakes, so no pack or NLP library is needed."""

from __future__ import annotations

import logging
import time

import pytest
from fastapi.testclient import TestClient

from mon_server.core.config import Settings
from mon_server.dictionary.adapters.catalog import StaticDictionaryCatalog
from mon_server.dictionary.service import LookupService
from mon_server.main import Services, create_app
from mon_server.tokenize.service import TokenizeService
from tests.fakes import FakeCatalog, FakeDictionary, FakeTokenizer


def fake_services(_: Settings) -> Services:
    return Services(
        tokenize=TokenizeService(FakeCatalog([FakeTokenizer("de", "fake-de@1")])),
        lookup=LookupService(StaticDictionaryCatalog([FakeDictionary("fake-ja")])),
    )


def broken_services(_: Settings) -> Services:
    raise ValueError("the model says: ひみつの言葉")


def wait_until(client: TestClient, path: str, status: int) -> None:
    deadline = time.monotonic() + 5
    while client.get(path).status_code != status:
        assert time.monotonic() < deadline, f"{path} never answered {status}"
        time.sleep(0.01)


@pytest.fixture
def settings() -> Settings:
    return Settings(exit_on_startup_failure=False)


@pytest.fixture
def make_app(caplog):
    """`create_app` replaces the root log handlers, which also removes pytest's; put it back."""

    def make(settings: Settings, services):
        app = create_app(settings, services)
        logging.getLogger().addHandler(caplog.handler)
        return app

    return make


def test_it_becomes_ready_and_serves_the_api(settings):
    with TestClient(create_app(settings, fake_services)) as client:
        wait_until(client, "/ready", 200)

        response = client.post("/v1/tokenize", json={"language": "de", "text": "Das Haus"})

        assert client.get("/health").status_code == 200
        assert response.status_code == 200
        assert response.json()["tokenizerId"] == "fake-de@1"
        assert client.get("/v1/tokenizers").json() == {
            "tokenizers": [{"language": "de", "id": "fake-de@1"}]
        }
        found = client.get("/v1/dictionary/猫", params={"source": "ja", "gloss": "en"})
        assert found.status_code == 200
        assert found.json() == {"entries": []}
        listed = client.get("/v1/dictionaries").json()["dictionaries"]
        assert [d["source"]["id"] for d in listed] == ["fake-ja"]


def test_readiness_is_in_the_metrics(settings):
    with TestClient(create_app(settings, fake_services)) as client:
        wait_until(client, "/ready", 200)

        text = client.get("/metrics").text

        assert "mon_ready 1.0" in text
        assert "mon_startup_seconds" in text


def test_a_failed_start_is_unhealthy_and_never_ready(settings, make_app, caplog):
    with TestClient(make_app(settings, broken_services)) as client:
        wait_until(client, "/health", 503)

        assert client.get("/ready").json() == {"status": "failed"}
        api = client.post("/v1/tokenize", json={"language": "de", "text": "Haus"})
        assert api.status_code == 503
        assert api.json()["type"] == "startup-failed"
    (record,) = [r for r in caplog.records if r.getMessage() == "startup failed"]
    assert record.fields == {"error": "ValueError"}
    assert "ひみつの言葉" not in caplog.text


def test_the_requests_are_logged_with_the_route_template(settings, make_app, caplog):
    caplog.set_level("INFO", logger="mon_server")
    with TestClient(make_app(settings, fake_services)) as client:
        wait_until(client, "/ready", 200)

        client.get("/v1/tokenizers")

    routes = [r.fields["route"] for r in caplog.records if r.getMessage() == "request"]
    assert routes == ["/v1/tokenizers"]


def test_the_limits_are_wired_from_the_settings(make_app):
    settings = Settings(exit_on_startup_failure=False, max_body_bytes=100, rate_limit_per_minute=3)
    with TestClient(make_app(settings, fake_services)) as client:
        wait_until(client, "/ready", 200)

        too_large = client.post("/v1/tokenize", json={"language": "de", "text": "a" * 200})
        limited = [client.get("/v1/tokenizers").status_code for _ in range(4)]

        assert too_large.status_code == 413
        assert too_large.json()["type"] == "request-too-large"
        # The body check runs first, so the 413 does not use up one of the three.
        assert limited == [200, 200, 200, 429]
        assert client.get("/health").status_code == 200
