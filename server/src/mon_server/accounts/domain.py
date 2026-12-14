"""Accounts, identities and tokens, in plain Python (ADR 9)."""

from __future__ import annotations

import hashlib
from dataclasses import dataclass
from datetime import datetime, timedelta

# A refresh token used again within this time is a retry of a request whose answer was lost (a
# dropped connection), not a theft: it gets a new token instead of revoking the family.
REUSE_GRACE = timedelta(seconds=60)


@dataclass(frozen=True, slots=True)
class VerifiedIdentity:
    """Who an identity provider says the user is. `subject` is stable; the e-mail can change."""

    provider: str
    subject: str
    email: str | None


@dataclass(frozen=True, slots=True)
class Account:
    id: str
    email: str | None


@dataclass(frozen=True, slots=True)
class RefreshTokenRecord:
    """A stored refresh token. The token itself is never stored, only its hash."""

    token_hash: bytes
    account_id: str
    family_id: str
    expires_at: datetime
    used_at: datetime | None = None
    revoked_at: datetime | None = None


@dataclass(frozen=True, slots=True)
class Session:
    """What a client gets when it signs in or refreshes."""

    account: Account
    access_token: str
    access_token_expires_in: int  # seconds
    refresh_token: str


class InvalidCredential(Exception):
    """The identity provider's token is invalid, expired or for another app."""


class ProviderUnavailable(Exception):
    """The identity provider could not be asked (its keys could not be fetched). Try again."""


class ProviderNotConfigured(Exception):
    def __init__(self, provider: str) -> None:
        super().__init__(f"Sign-in with {provider!r} is not configured")
        self.provider = provider


class InvalidRefreshToken(Exception):
    """Unknown, expired, revoked or reused refresh token: the client must sign in again."""


class InvalidAccessToken(Exception):
    pass


def hash_token(token: str) -> bytes:
    """SHA-256 of a refresh token. Tokens are 256 random bits, so a fast hash is enough."""
    return hashlib.sha256(token.encode("ascii", errors="replace")).digest()
