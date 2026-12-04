"""/metrics is for the host's scraper, not for the public (review finding of the first M1)."""

from __future__ import annotations

from fastapi import FastAPI
from fastapi.testclient import TestClient

from mon_server.core import metrics
from mon_server.core.config import Settings
from mon_server.core.metrics import Metrics


def make_client(trusted_proxy_hops: int) -> TestClient:
    app = FastAPI()
    app.state.settings = Settings(trusted_proxy_hops=trusted_proxy_hops)
    app.state.metrics = Metrics()
    app.include_router(metrics.router)
    return TestClient(app)


def test_the_scraper_reaches_the_machine_directly_and_reads_the_metrics():
    response = make_client(trusted_proxy_hops=1).get("/metrics")

    assert response.status_code == 200
    assert "mon_requests_in_flight" in response.text


def test_a_public_request_through_the_load_balancer_gets_404():
    client = make_client(trusted_proxy_hops=1)

    response = client.get("/metrics", headers={"X-Forwarded-For": "203.0.113.7"})

    assert response.status_code == 404


def test_without_a_proxy_the_header_means_nothing():
    client = make_client(trusted_proxy_hops=0)

    response = client.get("/metrics", headers={"X-Forwarded-For": "203.0.113.7"})

    assert response.status_code == 200
