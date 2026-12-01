"""The driving adapter for accounts: sign in, refresh, sign out, delete (ADR 9)."""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends, Request, Response
from pydantic import Field

from mon_server.accounts.domain import (
    Account,
    InvalidCredential,
    InvalidRefreshToken,
    ProviderNotConfigured,
    ProviderUnavailable,
    Session,
)
from mon_server.accounts.service import AccountService
from mon_server.core.api import CamelModel, CamelRequest
from mon_server.core.auth import AccountId, not_configured, unauthenticated
from mon_server.core.health import require_ready
from mon_server.core.problems import ProblemException, problem_responses

# Tokens are short: a Google ID token is about 1 KB, ours are 43 characters.
MAX_TOKEN_CHARS = 4096

router = APIRouter(prefix="/v1", tags=["accounts"], dependencies=[Depends(require_ready)])


def account_service(request: Request) -> AccountService:
    service = getattr(request.app.state, "account_service", None)
    if service is None:
        raise not_configured("Accounts")
    return service


Service = Annotated[AccountService, Depends(account_service)]


class GoogleSignInRequest(CamelRequest):
    id_token: str = Field(
        min_length=1,
        max_length=MAX_TOKEN_CHARS,
        description="A Google ID token whose audience is one of the server's client ids",
    )


class RefreshRequest(CamelRequest):
    refresh_token: str = Field(min_length=1, max_length=MAX_TOKEN_CHARS)


class AccountDto(CamelModel):
    id: str = Field(description="The account's id; stable")
    email: str | None = Field(description="The verified e-mail address of the sign-in, if any")

    @classmethod
    def of(cls, account: Account) -> AccountDto:
        return cls(id=account.id, email=account.email)


class SessionResponse(CamelModel):
    account: AccountDto
    access_token: str = Field(description="Send as Authorization: Bearer <token>")
    access_token_expires_in: int = Field(description="Seconds until the access token expires")
    refresh_token: str = Field(
        description="Use once with /v1/auth/refresh; store it like a password"
    )

    @classmethod
    def of(cls, session: Session) -> SessionResponse:
        return cls(
            account=AccountDto.of(session.account),
            access_token=session.access_token,
            access_token_expires_in=session.access_token_expires_in,
            refresh_token=session.refresh_token,
        )


@router.post(
    "/auth/google",
    operation_id="signInWithGoogle",
    responses=problem_responses(401, 422, 429, 503),
)
def sign_in_with_google(service: Service, body: GoogleSignInRequest) -> SessionResponse:
    """Signs in with a Google ID token; the first sign-in creates the account."""
    try:
        session = service.sign_in("google", body.id_token)
    except ProviderNotConfigured:
        raise not_configured("Sign in with Google") from None
    except InvalidCredential:
        raise unauthenticated(
            "The Google ID token is invalid, expired or for another app"
        ) from None
    except ProviderUnavailable:
        raise ProblemException(
            503,
            "provider-unavailable",
            "Google can't be reached",
            headers={"Retry-After": "10"},
        ) from None
    return SessionResponse.of(session)


@router.post(
    "/auth/refresh", operation_id="refreshSession", responses=problem_responses(401, 422, 429, 503)
)
def refresh(service: Service, body: RefreshRequest) -> SessionResponse:
    """A new access token and a new refresh token. The refresh token sent is used up; sending it
    again later signs the device out."""
    try:
        return SessionResponse.of(service.refresh(body.refresh_token))
    except InvalidRefreshToken:
        raise unauthenticated("The refresh token is invalid, expired or revoked") from None


@router.post(
    "/auth/sign-out",
    operation_id="signOut",
    status_code=204,
    response_class=Response,
    responses=problem_responses(422, 429, 503),
)
def sign_out(service: Service, body: RefreshRequest) -> Response:
    """Revokes the session of this refresh token."""
    service.sign_out(body.refresh_token)
    return Response(status_code=204)


@router.get("/account", operation_id="getAccount", responses=problem_responses(401, 429, 503))
def get_account(service: Service, account_id: AccountId) -> AccountDto:
    """The signed-in account."""
    account = service.account(account_id)
    if account is None:
        raise unauthenticated("The account no longer exists")
    return AccountDto.of(account)


@router.delete(
    "/account",
    operation_id="deleteAccount",
    status_code=204,
    response_class=Response,
    responses=problem_responses(401, 429, 503),
)
def delete_account(service: Service, account_id: AccountId) -> Response:
    """Deletes the account and everything synced to it. It can't be undone."""
    service.delete_account(account_id)
    return Response(status_code=204)
