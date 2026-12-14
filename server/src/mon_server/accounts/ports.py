"""What the account service needs. A new way to sign in (email and password) is a new
`IdentityVerifier`; nothing else changes."""

from __future__ import annotations

from datetime import datetime
from typing import Protocol

from mon_server.accounts.domain import Account, RefreshTokenRecord, VerifiedIdentity


class IdentityVerifier(Protocol):
    @property
    def provider(self) -> str:
        """The identity's provider, e.g. "google"."""
        ...

    def verify(self, credential: str) -> VerifiedIdentity:
        """Raises InvalidCredential, or ProviderUnavailable when the check can't be made now."""
        ...


class AccessTokens(Protocol):
    """Short-lived bearer tokens, checked without a database read."""

    @property
    def lifetime_seconds(self) -> int: ...

    def issue(self, account_id: str, now: datetime) -> str: ...

    def verify(self, token: str) -> str:
        """The account id. Raises InvalidAccessToken."""
        ...


class AccountRepository(Protocol):
    def find_or_create(self, identity: VerifiedIdentity, new_account_id: str) -> Account:
        """The account of this identity; created with `new_account_id` if there is none. Updates
        the identity's e-mail. Safe when two first sign-ins race."""
        ...

    def get(self, account_id: str) -> Account | None: ...

    def delete(self, account_id: str) -> None:
        """Deletes the account and everything it owns."""
        ...


class RefreshTokenStore(Protocol):
    def add(self, token: RefreshTokenRecord) -> None: ...

    def use(self, token_hash: bytes, now: datetime) -> RefreshTokenRecord | None:
        """Atomically marks the token used (if it was not) and returns it as it was before, or
        None if there is no such token. Two concurrent calls see different `used_at`."""
        ...

    def find(self, token_hash: bytes) -> RefreshTokenRecord | None: ...

    def revoke_family(self, family_id: str, now: datetime) -> None: ...
