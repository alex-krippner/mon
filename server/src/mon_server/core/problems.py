"""Errors as `application/problem+json` (RFC 9457), the same shape for every endpoint."""

from __future__ import annotations

import logging
from typing import Any

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel
from starlette.exceptions import HTTPException as StarletteHTTPException

PROBLEM_JSON = "application/problem+json"

log = logging.getLogger(__name__)


class Problem(BaseModel):
    """An error. `type` is a stable identifier clients may branch on; `title` is for people."""

    type: str
    title: str
    status: int
    detail: str | None = None


class ProblemException(Exception):
    """Raise anywhere in a request to answer with a problem."""

    def __init__(
        self,
        status: int,
        type: str,
        title: str,
        detail: str | None = None,
        headers: dict[str, str] | None = None,
    ) -> None:
        super().__init__(title)
        self.problem = Problem(type=type, title=title, status=status, detail=detail)
        self.headers = headers


def problem_response(problem: Problem, headers: dict[str, str] | None = None) -> JSONResponse:
    return JSONResponse(
        problem.model_dump(exclude_none=True),
        status_code=problem.status,
        media_type=PROBLEM_JSON,
        headers=headers,
    )


def problem_responses(*statuses: int) -> dict[int | str, dict[str, Any]]:
    """`responses=` for a route, so the OpenAPI document lists its errors. FastAPI files the model
    under application/json; `install` moves it to application/problem+json."""
    return {status: {"model": Problem, "description": _TITLES[status]} for status in statuses}


def _problem_media_type(app: FastAPI) -> None:
    build = app.openapi

    def openapi() -> dict[str, Any]:
        if app.openapi_schema is None:
            schema = build()
            for path in schema.get("paths", {}).values():
                for operation in path.values():
                    for status, response in operation.get("responses", {}).items():
                        content = response.get("content", {})
                        if status[0] in "45" and "application/json" in content:
                            content[PROBLEM_JSON] = content.pop("application/json")
            app.openapi_schema = schema
        return app.openapi_schema

    app.openapi = openapi


_TITLES = {
    400: "Bad request",
    401: "Unauthenticated: refresh the access token, or sign in again",
    404: "Not found",
    413: "Request too large",
    422: "Invalid request",
    429: "Too many requests; retry after Retry-After seconds",
    500: "Server error",
    503: "Not ready or at capacity; retry after Retry-After seconds",
}


def install(app: FastAPI) -> None:
    """Answers every error, also FastAPI's own, as a problem."""
    _problem_media_type(app)

    @app.exception_handler(ProblemException)
    async def _problem(_: Request, error: ProblemException) -> JSONResponse:
        return problem_response(error.problem, error.headers)

    @app.exception_handler(RequestValidationError)
    async def _invalid(_: Request, error: RequestValidationError) -> JSONResponse:
        # The detail names the fields, never their values: those are the user's text.
        fields = sorted({".".join(str(p) for p in e["loc"]) for e in error.errors()})
        return problem_response(
            Problem(
                type="invalid-request",
                title="Invalid request",
                status=422,
                detail="Invalid fields: " + ", ".join(fields),
            )
        )

    @app.exception_handler(Exception)
    async def _unexpected(_: Request, error: Exception) -> JSONResponse:
        # Anything nobody mapped: a problem, not Starlette's plain-text page. Only the type is
        # logged and nothing is sent: the message may quote the user's text.
        log.error("unhandled error", extra={"fields": {"error": type(error).__name__}})
        return problem_response(Problem(type="internal-error", title="Server error", status=500))

    @app.exception_handler(StarletteHTTPException)
    async def _http(_: Request, error: StarletteHTTPException) -> JSONResponse:
        return problem_response(
            Problem(
                type="http-error",
                title=_TITLES.get(error.status_code, "Error"),
                status=error.status_code,
            ),
            getattr(error, "headers", None),
        )
