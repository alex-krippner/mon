"""Signing in, refreshing, signing out and deleting accounts (ADR 9)."""

from __future__ import annotations

import secrets
import uuid
from collections.abc import Callable, Iterable
from datetime import UTC, datetime, timedelta

from mon_server.accounts.domain import (
    REUSE_GRACE,
    Account,
    InvalidRefreshToken,
    ProviderNotConfigured,
    RefreshTokenRecord,
    Session,
    hash_token,
)
from mon_server.accounts.ports import (
    AccessTokens,
    AccountRepository,
    IdentityVerifier,
    RefreshTokenStore,
)


def _now() -> datetime:
    return datetime.now(UTC)


def _new_id() -> str:
    return str(uuid.uuid4())


def _new_secret() -> str:
    return secrets.token_urlsafe(32)


class AccountService:
    def __init__(
        self,
        verifiers: Iterable[IdentityVerifier],
        accounts: AccountRepository,
        refresh_tokens: RefreshTokenStore,
        access_tokens: AccessTokens,
        refresh_lifetime: timedelta = timedelta(days=60),
        clock: Callable[[], datetime] = _now,
        new_id: Callable[[], str] = _new_id,
        new_secret: Callable[[], str] = _new_secret,
    ) -> None:
        self._verifiers = {v.provider: v for v in verifiers}
        self._accounts = accounts
        self._refresh_tokens = refresh_tokens
        self._access_tokens = access_tokens
        self._refresh_lifetime = refresh_lifetime
        self._clock, self._new_id, self._new_secret = clock, new_id, new_secret

    def sign_in(self, provider: str, credential: str) -> Session:
        """A new session for the identity behind `credential`; the first sign-in creates the
        account. Raises ProviderNotConfigured, InvalidCredential or ProviderUnavailable."""
        verifier = self._verifiers.get(provider)
        if verifier is None:
            raise ProviderNotConfigured(provider)
        identity = verifier.verify(credential)
        account = self._accounts.find_or_create(identity, self._new_id())
        return self._session(account, family_id=self._new_id())

    def refresh(self, refresh_token: str) -> Session:
        """A new session for a valid refresh token, which is used up (rotation). Presenting a used
        token again, after the grace period, revokes every token of its sign-in: one of the two
        holders is not the user."""
        now = self._clock()
        token = self._refresh_tokens.use(hash_token(refresh_token), now)
        if token is None:
            raise InvalidRefreshToken
        if token.revoked_at is not None or token.expires_at <= now:
            raise InvalidRefreshToken
        if token.used_at is not None and now - token.used_at > REUSE_GRACE:
            self._refresh_tokens.revoke_family(token.family_id, now)
            raise InvalidRefreshToken
        account = self._accounts.get(token.account_id)
        if account is None:
            raise InvalidRefreshToken
        return self._session(account, family_id=token.family_id)

    def sign_out(self, refresh_token: str) -> None:
        """Revokes the session's refresh tokens. Unknown tokens are ignored."""
        token = self._refresh_tokens.find(hash_token(refresh_token))
        if token is not None:
            self._refresh_tokens.revoke_family(token.family_id, self._clock())

    def authenticate(self, access_token: str) -> str:
        """The account id of a valid access token. Raises InvalidAccessToken."""
        return self._access_tokens.verify(access_token)

    def account(self, account_id: str) -> Account | None:
        return self._accounts.get(account_id)

    def delete_account(self, account_id: str) -> None:
        """Deletes the account, its sessions and everything it synced."""
        self._accounts.delete(account_id)

    def _session(self, account: Account, family_id: str) -> Session:
        now = self._clock()
        refresh_token = self._new_secret()
        self._refresh_tokens.add(
            RefreshTokenRecord(
                token_hash=hash_token(refresh_token),
                account_id=account.id,
                family_id=family_id,
                expires_at=now + self._refresh_lifetime,
            )
        )
        return Session(
            account=account,
            access_token=self._access_tokens.issue(account.id, now),
            access_token_expires_in=self._access_tokens.lifetime_seconds,
            refresh_token=refresh_token,
        )
