"""/health, /ready and the API gate agree on the three states: starting, ready and failed."""

from __future__ import annotations

import pytest
from fastapi import Depends, FastAPI
from fastapi.testclient import TestClient

from mon_server.core import health, problems
from mon_server.core.health import Lifecycle, require_ready


def make_client(state: Lifecycle) -> TestClient:
    app = FastAPI()
    app.state.lifecycle = state
    problems.install(app)
    app.include_router(health.router)

    @app.get("/v1/ping", dependencies=[Depends(require_ready)])
    def ping() -> dict[str, str]:
        return {"status": "pong"}

    return TestClient(app)


def test_while_starting_the_machine_is_alive_but_not_ready():
    client = make_client(Lifecycle())

    assert client.get("/health").status_code == 200
    ready = client.get("/ready")
    assert ready.status_code == 503
    assert ready.json() == {"status": "starting"}
    assert ready.headers["Retry-After"] == health.NOT_READY_RETRY_AFTER
    api = client.get("/v1/ping")
    assert api.status_code == 503
    assert api.json()["type"] == "not-ready"
    assert api.headers["Retry-After"] == health.NOT_READY_RETRY_AFTER


def test_when_ready_everything_answers():
    client = make_client(Lifecycle(ready=True))

    assert client.get("/health").status_code == 200
    assert client.get("/ready").status_code == 200
    assert client.get("/v1/ping").status_code == 200


@pytest.mark.parametrize("failure", ["ValueError", ""])
def test_a_failed_start_is_a_failure_even_with_an_empty_message(failure):
    client = make_client(Lifecycle(failure=failure))

    assert client.get("/health").status_code == 503
    ready = client.get("/ready")
    assert ready.status_code == 503
    assert ready.json() == {"status": "failed"}
    assert "Retry-After" not in ready.headers
    api = client.get("/v1/ping")
    assert api.status_code == 503
    assert api.json()["type"] == "startup-failed"
    assert "Retry-After" not in api.headers
