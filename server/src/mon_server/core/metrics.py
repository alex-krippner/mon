"""Prometheus metrics, one registry per app (so tests and app instances share nothing)."""

from __future__ import annotations

from fastapi import APIRouter, Request, Response
from prometheus_client import (
    CONTENT_TYPE_LATEST,
    CollectorRegistry,
    Counter,
    Gauge,
    Histogram,
    PlatformCollector,
    ProcessCollector,
    generate_latest,
)

# Can prometheus not be abstracted?


class Metrics:
    def __init__(self) -> None:
        self.registry = CollectorRegistry()
        ProcessCollector(registry=self.registry)
        PlatformCollector(registry=self.registry)
        self.latency = Histogram(
            "mon_request_duration_seconds",
            "Request latency by route template",
            ["route", "method", "status"],
            buckets=(
                0.005,
                0.01,
                0.025,
                0.05,
                0.1,
                0.25,
                0.5,
                1,
                2.5,
                5,
                10,
            ),  # What are these buckets
            registry=self.registry,
        )
        self.in_flight = Gauge(
            "mon_requests_in_flight", "API requests being worked on", registry=self.registry
        )
        self.rejected = Counter(
            "mon_requests_rejected_total",
            "Requests refused before they reached a service",
            ["reason"],
            registry=self.registry,
        )
        self.ready = Gauge("mon_ready", "1 once the tokenizers are loaded", registry=self.registry)
        self.startup_seconds = Gauge(
            "mon_startup_seconds",
            "Time to load the tokenizers and dictionaries",
            registry=self.registry,
        )


router = APIRouter(include_in_schema=False)


@router.get("/metrics")
def metrics(request: Request) -> Response:
    # Behind a load balancer, public requests carry X-Forwarded-For; the host's own scraper (Fly's,
    # Prometheus on a private network) calls the machine directly. Only the latter may read it.
    if request.app.state.settings.trusted_proxy_hops > 0 and "x-forwarded-for" in request.headers:
        return Response(status_code=404)
    registry = request.app.state.metrics.registry
    return Response(generate_latest(registry), media_type=CONTENT_TYPE_LATEST)
