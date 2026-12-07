"""Bearer authentication as a dependency, without knowing where accounts come from: `main.py`
puts an `Authenticator` in `app.state.authenticate`. So `sync` needs no import of `accounts`
(ADR 6)."""

from __future__ import annotations

from collections.abc import Callable
from typing import Annotated

from fastapi import Depends, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from mon_server.core.problems import ProblemException

NOT_CONFIGURED_RETRY_AFTER = "3600"


class Unauthenticated(Exception):
    """The token is missing, malformed, expired or not ours."""


Authenticator = Callable[[str], str]
"""Takes an access token, returns the account id, raises Unauthenticated."""


def not_configured(what: str) -> ProblemException:
    return ProblemException(
        503,
        "not-configured",
        "Not configured",
        f"{what} is not set up on this server",
        headers={"Retry-After": NOT_CONFIGURED_RETRY_AFTER},
    )


def unauthenticated(detail: str = "Sign in again") -> ProblemException:
    return ProblemException(
        401, "unauthenticated", "Unauthenticated", detail, headers={"WWW-Authenticate": "Bearer"}
    )


_bearer = HTTPBearer(
    auto_error=False, description="The access token from /v1/auth/google or /v1/auth/refresh"
)


def require_account(
    request: Request,
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
) -> str:
    """The account id of the request's `Authorization: Bearer <access token>`."""
    authenticate: Authenticator | None = getattr(request.app.state, "authenticate", None)
    if authenticate is None:
        raise not_configured("Accounts")
    if credentials is None or not credentials.credentials:
        raise unauthenticated("Send Authorization: Bearer <access token>")
    try:
        return authenticate(credentials.credentials)
    except Unauthenticated:
        raise unauthenticated("The access token is invalid or expired; refresh it") from None


AccountId = Annotated[str, Depends(require_account)]
