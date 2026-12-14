"""Protection for a public, CPU-heavy API: a body size cap (413), a per-IP rate limit (429) and a
cap on requests in flight (503 + Retry-After). Plain ASGI middleware with no host-specific
configuration, so the same limits hold on any host.

Only API routes (/v1/...) are rate limited and counted in flight; health checks and metrics must
always answer. The body size cap applies to every route; a route can have its own cap.

The rate limit is in memory, so it is per instance: with N machines a client gets up to N times
the limit. Good enough without logins; a shared store (or an edge proxy) would make it global.
"""

from __future__ import annotations

import logging
import time
from collections.abc import Callable, Mapping

from starlette.types import ASGIApp, Message, Receive, Scope, Send

from mon_server.core.metrics import Metrics
from mon_server.core.problems import Problem, problem_response

API_PREFIX = "/v1/"

log = logging.getLogger(__name__)


def _is_api(scope: Scope) -> bool:
    return scope["type"] == "http" and scope["path"].startswith(API_PREFIX)


async def _reject(
    scope: Scope,
    receive: Receive,
    send: Send,
    problem: Problem,
    headers: dict[str, str] | None = None,
) -> None:
    await problem_response(problem, headers)(scope, receive, send)


class BodySizeLimit:
    """413 for a body above `max_bytes` (or the path's own cap in `per_path`), by Content-Length
    or, without one, while reading."""

    def __init__(
        self,
        app: ASGIApp,
        max_bytes: int,
        metrics: Metrics,
        per_path: Mapping[str, int] | None = None,
    ) -> None:
        self.app, self.default_max_bytes, self.metrics = app, max_bytes, metrics
        self.per_path = dict(per_path or {})

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        max_bytes = self.per_path.get(scope["path"], self.default_max_bytes)
        length = dict(scope["headers"]).get(b"content-length")
        if length is not None and length.isdigit() and int(length) > max_bytes:
            await self._too_large(scope, receive, send, max_bytes)
            return

        # A streamed body has no Content-Length. Once it passes the cap, answer 413 here and tell
        # the app the client disconnected; whatever the app answers then is dropped.
        received = 0
        rejected = False

        async def limited_receive() -> Message:
            nonlocal received, rejected
            if rejected:
                return {"type": "http.disconnect"}
            message = await receive()
            if message["type"] == "http.request":
                received += len(message.get("body", b""))
                if received > max_bytes:
                    rejected = True
                    await self._too_large(scope, receive, send, max_bytes)
                    return {"type": "http.disconnect"}
            return message

        async def guarded_send(message: Message) -> None:
            if not rejected:
                await send(message)

        try:
            await self.app(scope, limited_receive, guarded_send)
        except Exception:
            if not rejected:
                raise

    async def _too_large(self, scope: Scope, receive: Receive, send: Send, max_bytes: int) -> None:
        self.metrics.rejected.labels("body_too_large").inc()
        await _reject(
            scope,
            receive,
            send,
            Problem(
                type="request-too-large",
                title="Request too large",
                status=413,
                detail=f"The body may be at most {max_bytes} bytes; send less at once.",
            ),
        )


class RateLimiter:
    """A fixed one-minute window per key. Runs on the event loop only, so it needs no lock."""

    def __init__(self, per_minute: int, clock: Callable[[], float] = time.monotonic) -> None:
        self.per_minute, self._clock = per_minute, clock
        self._window = -1
        self._counts: dict[str, int] = {}

    def check(self, key: str) -> int | None:
        """None if allowed, else the seconds until the next window."""
        now = self._clock()
        window = int(now // 60)
        if window != self._window:
            self._window = window
            self._counts.clear()  # Also forgets every client of the last window: bounded memory.
        count = self._counts.get(key, 0) + 1
        self._counts[key] = count
        if count <= self.per_minute:
            return None
        return max(1, 60 - int(now % 60))


def _forwarded_for(scope: Scope) -> list[str]:
    header = dict(scope["headers"]).get(b"x-forwarded-for", b"").decode("latin-1")
    return [h.strip() for h in header.split(",") if h.strip()]


def client_ip(scope: Scope, proxy_hops: int) -> str:
    """The client's address. Behind `proxy_hops` proxies that each append the address they saw to
    X-Forwarded-For, it is that many entries from the right. Entries further left come from the
    client and can be forged, so they are never used. With no proxy, it is the peer address."""
    if proxy_hops > 0:
        hops = _forwarded_for(scope)
        if len(hops) >= proxy_hops:
            return hops[-proxy_hops]
    client = scope.get("client")
    return client[0] if client else "unknown"


class RateLimit:
    """429 + Retry-After when a client IP exceeds the limit."""

    def __init__(
        self, app: ASGIApp, limiter: RateLimiter, metrics: Metrics, proxy_hops: int = 0
    ) -> None:
        self.app, self.limiter, self.metrics, self.proxy_hops = app, limiter, metrics, proxy_hops
        self._warned = False

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if _is_api(scope):
            self._warn_if_misconfigured(scope)
            retry_after = self.limiter.check(client_ip(scope, self.proxy_hops))
            if retry_after is not None:
                self.metrics.rejected.labels("rate_limited").inc()
                await _reject(
                    scope,
                    receive,
                    send,
                    Problem(type="rate-limited", title="Too many requests", status=429),
                    {"Retry-After": str(retry_after)},
                )
                return
        await self.app(scope, receive, send)

    def _warn_if_misconfigured(self, scope: Scope) -> None:
        """Behind the proxies that MON_TRUSTED_PROXY_HOPS names, X-Forwarded-For has at least
        that many entries. If it has fewer, the setting is probably wrong, and the peer address,
        which is then the proxy's, makes every client share one count. Said once, with no
        address."""
        if (
            self.proxy_hops > 0
            and not self._warned
            and len(_forwarded_for(scope)) < self.proxy_hops
        ):
            self._warned = True
            log.warning(
                "X-Forwarded-For has fewer entries than MON_TRUSTED_PROXY_HOPS; "
                "the rate limit uses the peer address for such requests"
            )


class InFlightLimit:
    """Backpressure: at most `max_in_flight` API requests at once, the rest get 503 at once
    instead of waiting in an unbounded queue. Clients retry; the host starts another machine."""

    def __init__(self, app: ASGIApp, max_in_flight: int, metrics: Metrics) -> None:
        self.app, self.max_in_flight, self.metrics = app, max_in_flight, metrics
        self.in_flight = 0

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if not _is_api(scope):
            await self.app(scope, receive, send)
            return
        if self.in_flight >= self.max_in_flight:
            self.metrics.rejected.labels("over_capacity").inc()
            await _reject(
                scope,
                receive,
                send,
                Problem(type="over-capacity", title="At capacity", status=503),
                {"Retry-After": "1"},
            )
            return
        self.in_flight += 1
        self.metrics.in_flight.inc()
        try:
            await self.app(scope, receive, send)
        finally:
            self.in_flight -= 1
            self.metrics.in_flight.dec()
