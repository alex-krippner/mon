"""Liveness (/health) and readiness (/ready), kept apart.

The process answers /health as soon as it runs, while the tokenizers load in the background.
/ready says 200 only once they are loaded, so the load balancer sends no traffic to a machine that
can't answer yet. If loading fails, /health fails too and the process exits (unless
MON_EXIT_ON_STARTUP_FAILURE is false), so the host restarts the machine.
"""

from __future__ import annotations

from dataclasses import dataclass

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from mon_server.core.problems import ProblemException

NOT_READY_RETRY_AFTER = "5"


@dataclass
class Lifecycle:
    ready: bool = False
    failure: str | None = None


def lifecycle(request: Request) -> Lifecycle:
    return request.app.state.lifecycle


def require_ready(request: Request) -> None:
    """A dependency for API routes: 503 until the services are loaded. After a failed start it is
    503 without Retry-After: waiting will not help."""
    state = lifecycle(request)
    if state.failure is not None:
        raise ProblemException(503, "startup-failed", "Startup failed")
    if not state.ready:
        raise ProblemException(
            503, "not-ready", "Starting", headers={"Retry-After": NOT_READY_RETRY_AFTER}
        )


router = APIRouter(include_in_schema=False)


@router.get("/health")
def health(request: Request) -> JSONResponse:
    # `is not None`, not truthiness: a failure with an empty message is still a failure.
    if lifecycle(request).failure is not None:
        return JSONResponse({"status": "failed"}, status_code=503)
    return JSONResponse({"status": "ok"})


@router.get("/ready")
def ready(request: Request) -> JSONResponse:
    state = lifecycle(request)
    if state.failure is not None:
        return JSONResponse({"status": "failed"}, status_code=503)
    if state.ready:
        return JSONResponse({"status": "ready"})
    return JSONResponse(
        {"status": "starting"}, status_code=503, headers={"Retry-After": NOT_READY_RETRY_AFTER}
    )
