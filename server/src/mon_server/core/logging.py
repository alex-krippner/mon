"""JSON lines on stdout, which every host collects. Request logs name the route template
(`/v1/dictionary/{term}`), never the path, query or body: those are the user's own text."""

from __future__ import annotations

import json
import logging
import sys
import time

from starlette.routing import Match
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from mon_server.core.metrics import Metrics

log = logging.getLogger("mon_server")


class JsonFormatter(logging.Formatter):
    def format(self, record: logging.LogRecord) -> str:
        entry = {
            "time": self.formatTime(record, "%Y-%m-%dT%H:%M:%S%z"),
            "level": record.levelname,
            "logger": record.name,
            "message": record.getMessage(),
        }
        entry.update(getattr(record, "fields", {}))
        if record.exc_info:
            entry["exception"] = self.formatException(record.exc_info)
        return json.dumps(entry, ensure_ascii=False)


def configure(level: str) -> None:
    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(JsonFormatter())
    root = logging.getLogger()
    root.handlers[:] = [handler]  # What is this syntax [:]
    root.setLevel(level)
    # uvicorn's access log prints the raw path, which can hold a looked-up word.
    logging.getLogger("uvicorn.access").disabled = True
    for name in ("uvicorn", "uvicorn.error"):
        logging.getLogger(name).handlers[:] = []
        logging.getLogger(name).propagate = True


class ObserveRequests:
    """The outermost middleware: one log line and one latency sample per request, including the
    ones the limits reject."""

    def __init__(self, app: ASGIApp, metrics: Metrics) -> None:
        self.app, self.metrics = app, metrics

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        start = time.perf_counter()
        status = 500

        async def capture(message: Message) -> None:
            nonlocal status
            if message["type"] == "http.response.start":
                status = message["status"]
            await send(message)

        try:
            await self.app(scope, receive, capture)
        finally:
            seconds = time.perf_counter() - start
            route = _route_template(scope)
            method = _method_label(scope["method"])
            self.metrics.latency.labels(route, method, str(status)).observe(seconds)
            if route not in ("/health", "/ready", "/metrics"):
                log.info(
                    "request",
                    extra={
                        "fields": {
                            "route": route,
                            "method": method,
                            "status": status,
                            "durationMs": round(seconds * 1000, 1),
                        }
                    },
                )


_KNOWN_METHODS = frozenset({"GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"})


def _method_label(method: str) -> str:
    """The HTTP method, or "OTHER". A client can send any token as a method, and every new value
    would add a metric series that is never freed."""
    return method if method in _KNOWN_METHODS else "OTHER"


def _route_template(scope: Scope) -> str:  # What is Scope
    """The matched route's template, which the router records in the scope. A request the limits
    rejected never reached the router, so its template is looked up here."""
    route = scope.get("route")
    if route is None and (app := scope.get("app")) is not None:
        for candidate in app.routes:
            match, child = candidate.matches(scope)
            if match == Match.FULL:
                route = child.get("route", candidate)
                break
    return getattr(route, "path", None) or "unmatched"
