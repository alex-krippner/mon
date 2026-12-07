"""Hand-written fakes for the account ports, in memory."""

from __future__ import annotations

import itertools
from dataclasses import replace
from datetime import UTC, datetime, timedelta

from mon_server.accounts.adapters.dev import DevIdentityVerifier
from mon_server.accounts.adapters.tokens import JwtAccessTokens
from mon_server.accounts.domain import (
    Account,
    InvalidCredential,
    RefreshTokenRecord,
    VerifiedIdentity,
)
from mon_server.accounts.service import AccountService

SECRET = "test-secret-that-is-at-least-32-bytes-long"


class FakeVerifier:
    """Accepts credentials of the form "<subject>" or "<subject>:<email>"; "bad" is invalid."""

    provider = "google"

    def verify(self, credential: str) -> VerifiedIdentity:
        if credential == "bad":
            raise InvalidCredential
        subject, _, email = credential.partition(":")
        return VerifiedIdentity("google", subject, email or None)


class FakeAccounts:
    def __init__(self) -> None:
        self.by_identity: dict[tuple[str, str], str] = {}
        self.emails: dict[str, str | None] = {}

    def find_or_create(self, identity: VerifiedIdentity, new_account_id: str) -> Account:
        account_id = self.by_identity.setdefault(
            (identity.provider, identity.subject), new_account_id
        )
        self.emails[account_id] = identity.email
        return Account(account_id, identity.email)

    def get(self, account_id: str) -> Account | None:
        if account_id not in self.emails:
            return None
        return Account(account_id, self.emails[account_id])

    def delete(self, account_id: str) -> None:
        self.emails.pop(account_id, None)
        self.by_identity = {k: v for k, v in self.by_identity.items() if v != account_id}


class FakeRefreshTokens:
    def __init__(self) -> None:
        self.tokens: dict[bytes, RefreshTokenRecord] = {}

    def add(self, token: RefreshTokenRecord) -> None:
        self.tokens[token.token_hash] = token

    def use(self, token_hash: bytes, now: datetime) -> RefreshTokenRecord | None:
        token = self.tokens.get(token_hash)
        if token is not None and token.used_at is None:
            self.tokens[token_hash] = replace(token, used_at=now)
        return token

    def find(self, token_hash: bytes) -> RefreshTokenRecord | None:
        return self.tokens.get(token_hash)

    def revoke_family(self, family_id: str, now: datetime) -> None:
        for key, token in self.tokens.items():
            if token.family_id == family_id and token.revoked_at is None:
                self.tokens[key] = replace(token, revoked_at=now)


class Clock:
    """Starts now, because PyJWT checks the expiry of access tokens against the real time."""

    def __init__(self, start: datetime | None = None) -> None:
        self.now = start or datetime.now(UTC)

    def __call__(self) -> datetime:
        return self.now

    def advance(self, **delta: float) -> None:
        self.now += timedelta(**delta)


def fake_account_service(
    clock: Clock | None = None,
    dev_sign_in: bool = False,
) -> tuple[AccountService, FakeAccounts, FakeRefreshTokens]:
    accounts, tokens = FakeAccounts(), FakeRefreshTokens()
    ids = (f"00000000-0000-4000-8000-{n:012d}" for n in itertools.count(1))
    secrets = (f"refresh-{n}" for n in itertools.count(1))
    service = AccountService(
        verifiers=[FakeVerifier(), *([DevIdentityVerifier()] if dev_sign_in else [])],
        accounts=accounts,
        refresh_tokens=tokens,
        access_tokens=JwtAccessTokens(SECRET),
        clock=clock or Clock(),
        new_id=lambda: next(ids),
        new_secret=lambda: next(secrets),
    )
    return service, accounts, tokens
