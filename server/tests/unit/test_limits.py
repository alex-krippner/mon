"""The request limits: body size, rate and requests in flight. Plain ASGI, no services."""

from __future__ import annotations

import asyncio
from collections.abc import Iterator

import httpx
from fastapi import FastAPI, Request
from fastapi.testclient import TestClient

from mon_server.core import problems
from mon_server.core.limits import (
    BodySizeLimit,
    InFlightLimit,
    RateLimit,
    RateLimiter,
    client_ip,
)
from mon_server.core.metrics import Metrics


def rejected(metrics: Metrics, reason: str) -> float:
    return metrics.registry.get_sample_value("mon_requests_rejected_total", {"reason": reason}) or 0


def make_app(metrics: Metrics) -> FastAPI:
    app = FastAPI()
    problems.install(app)

    @app.post("/v1/echo")
    async def echo(request: Request) -> dict[str, int]:
        return {"bytes": len(await request.body())}

    @app.get("/health")
    def health() -> dict[str, str]:
        return {"status": "ok"}

    return app


# --- body size -----------------------------------------------------------------------------


def body_client(max_bytes: int) -> tuple[TestClient, Metrics]:
    metrics = Metrics()
    app = make_app(metrics)
    app.add_middleware(BodySizeLimit, max_bytes=max_bytes, metrics=metrics)
    return TestClient(app), metrics


def test_a_body_within_the_cap_is_served():
    client, metrics = body_client(10)

    response = client.post("/v1/echo", content=b"x" * 10)

    assert response.status_code == 200
    assert response.json() == {"bytes": 10}
    assert rejected(metrics, "body_too_large") == 0


def test_a_body_above_the_cap_is_413_by_its_content_length():
    client, metrics = body_client(10)

    response = client.post("/v1/echo", content=b"x" * 11)

    assert response.status_code == 413
    assert response.headers["content-type"].startswith("application/problem+json")
    assert response.json()["type"] == "request-too-large"
    assert rejected(metrics, "body_too_large") == 1


def test_a_streamed_body_above_the_cap_is_413_while_it_is_read():
    client, metrics = body_client(10)

    def chunks() -> Iterator[bytes]:
        yield b"x" * 6
        yield b"x" * 6  # No Content-Length: the cap is hit while reading.

    response = client.post("/v1/echo", content=chunks())

    assert response.status_code == 413
    assert response.json()["type"] == "request-too-large"
    assert rejected(metrics, "body_too_large") == 1


# --- rate limit ----------------------------------------------------------------------------


class Clock:
    def __init__(self, now: float = 0) -> None:
        self.now = now

    def __call__(self) -> float:
        return self.now


def test_the_limiter_allows_the_limit_and_then_says_when_to_retry():
    clock = Clock(10)
    limiter = RateLimiter(2, clock)

    assert limiter.check("a") is None
    assert limiter.check("a") is None
    assert limiter.check("a") == 50  # Seconds to the next minute.
    assert limiter.check("b") is None  # Every client has its own count.


def test_the_limiter_starts_again_in_the_next_minute():
    clock = Clock(10)
    limiter = RateLimiter(1, clock)
    limiter.check("a")
    assert limiter.check("a") is not None

    clock.now = 61

    assert limiter.check("a") is None


def test_the_retry_after_is_never_zero():
    clock = Clock(59.9)
    limiter = RateLimiter(1, clock)
    limiter.check("a")

    assert limiter.check("a") == 1


def scope(forwarded: str | None = None, peer: str | None = "10.0.0.9") -> dict:
    headers = [(b"x-forwarded-for", forwarded.encode())] if forwarded is not None else []
    return {"headers": headers, "client": (peer, 1234) if peer else None}


def test_without_a_proxy_the_client_is_the_peer_and_the_header_means_nothing():
    assert client_ip(scope("203.0.113.7"), proxy_hops=0) == "10.0.0.9"
    assert client_ip(scope(peer=None), proxy_hops=0) == "unknown"


def test_behind_one_proxy_the_client_is_the_last_entry_and_forged_ones_are_ignored():
    forged = "1.1.1.1, 2.2.2.2, 203.0.113.7"

    assert client_ip(scope(forged), proxy_hops=1) == "203.0.113.7"
    assert client_ip(scope(forged), proxy_hops=2) == "2.2.2.2"


def test_a_missing_or_short_header_falls_back_to_the_peer():
    assert client_ip(scope(), proxy_hops=1) == "10.0.0.9"
    assert client_ip(scope("203.0.113.7"), proxy_hops=2) == "10.0.0.9"


def rate_client(per_minute: int, proxy_hops: int = 0) -> tuple[TestClient, Metrics]:
    metrics = Metrics()
    app = make_app(metrics)
    app.add_middleware(
        RateLimit,
        limiter=RateLimiter(per_minute, Clock(10)),
        metrics=metrics,
        proxy_hops=proxy_hops,
    )
    return TestClient(app), metrics


def test_the_api_is_429_with_retry_after_above_the_rate_limit():
    client, metrics = rate_client(2)

    statuses = [client.post("/v1/echo", content=b"x").status_code for _ in range(3)]
    response = client.post("/v1/echo", content=b"x")

    assert statuses == [200, 200, 429]
    assert response.headers["retry-after"] == "50"
    assert response.json()["type"] == "rate-limited"
    assert rejected(metrics, "rate_limited") == 2


def test_health_checks_are_never_rate_limited():
    client, _ = rate_client(1)

    statuses = {client.get("/health").status_code for _ in range(5)}

    assert statuses == {200}


def test_a_short_forwarded_header_is_warned_about_once_without_an_address(caplog):
    caplog.set_level("WARNING", logger="mon_server.core.limits")
    client, _ = rate_client(100, proxy_hops=2)

    client.post("/v1/echo", content=b"x", headers={"X-Forwarded-For": "198.51.100.1"})
    client.post("/v1/echo", content=b"x")

    [record] = caplog.records
    assert "MON_TRUSTED_PROXY_HOPS" in record.getMessage()
    assert "198.51.100.1" not in caplog.text


def test_the_expected_number_of_forwarded_entries_is_not_warned_about(caplog):
    caplog.set_level("WARNING", logger="mon_server.core.limits")
    client, _ = rate_client(100, proxy_hops=1)

    client.post("/v1/echo", content=b"x", headers={"X-Forwarded-For": "198.51.100.1"})

    assert caplog.records == []


def test_each_client_behind_the_proxy_has_its_own_count():
    client, _ = rate_client(1, proxy_hops=1)

    first = client.post("/v1/echo", content=b"x", headers={"X-Forwarded-For": "198.51.100.1"})
    second = client.post("/v1/echo", content=b"x", headers={"X-Forwarded-For": "198.51.100.2"})
    again = client.post("/v1/echo", content=b"x", headers={"X-Forwarded-For": "198.51.100.1"})

    assert (first.status_code, second.status_code, again.status_code) == (200, 200, 429)


# --- in flight -----------------------------------------------------------------------------


def test_requests_above_the_in_flight_cap_get_503_at_once_and_the_slot_is_freed():
    async def scenario() -> None:
        metrics = Metrics()
        app = make_app(metrics)
        release = asyncio.Event()
        started = asyncio.Event()

        @app.get("/v1/slow")
        async def slow() -> dict[str, str]:
            started.set()
            await release.wait()
            return {"status": "done"}

        limit = InFlightLimit(app, max_in_flight=1, metrics=metrics)
        transport = httpx.ASGITransport(app=limit)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
            first = asyncio.create_task(client.get("/v1/slow"))
            await started.wait()

            over = await client.get("/v1/slow")
            health = await client.get("/health")  # Not an API route: never counted.

            assert limit.in_flight == 1
            assert over.status_code == 503
            assert over.headers["retry-after"] == "1"
            assert over.json()["type"] == "over-capacity"
            assert health.status_code == 200
            assert rejected(metrics, "over_capacity") == 1

            release.set()
            assert (await first).status_code == 200
            assert limit.in_flight == 0
            assert (await client.get("/v1/slow")).status_code == 200

    asyncio.run(scenario())
