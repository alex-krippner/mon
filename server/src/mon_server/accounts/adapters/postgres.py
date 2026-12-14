"""Accounts, identities and refresh tokens in Postgres (SQLAlchemy Core)."""

from __future__ import annotations

import uuid
from datetime import datetime

from sqlalchemy import Engine, delete, func, insert, select, update
from sqlalchemy.dialects.postgresql import insert as pg_insert

from mon_server.accounts.domain import Account, RefreshTokenRecord, VerifiedIdentity
from mon_server.postgres.schema import accounts, identities, refresh_tokens


class PostgresAccounts:
    def __init__(self, engine: Engine) -> None:
        self._engine = engine

    def find_or_create(self, identity: VerifiedIdentity, new_account_id: str) -> Account:
        key = (identities.c.provider == identity.provider) & (
            identities.c.subject == identity.subject
        )
        with self._engine.begin() as connection:
            account_id = connection.execute(
                update(identities)
                .where(key)
                .values(email=identity.email, last_sign_in_at=func.now())
                .returning(identities.c.account_id)
            ).scalar_one_or_none()
            if account_id is not None:
                return Account(str(account_id), identity.email)

            connection.execute(insert(accounts).values(id=uuid.UUID(new_account_id)))
            created = connection.execute(
                pg_insert(identities)
                .values(
                    provider=identity.provider,
                    subject=identity.subject,
                    account_id=uuid.UUID(new_account_id),
                    email=identity.email,
                )
                .on_conflict_do_nothing()
                .returning(identities.c.account_id)
            ).scalar_one_or_none()
            if created is not None:
                return Account(new_account_id, identity.email)
            # Another first sign-in of the same identity won the race: use its account.
            connection.execute(delete(accounts).where(accounts.c.id == uuid.UUID(new_account_id)))
            winner = connection.execute(select(identities.c.account_id).where(key)).scalar_one()
            return Account(str(winner), identity.email)

    def get(self, account_id: str) -> Account | None:
        with self._engine.connect() as connection:
            row = connection.execute(
                select(accounts.c.id, identities.c.email)
                .select_from(accounts.outerjoin(identities))
                .where(accounts.c.id == _uuid(account_id))
                .order_by(identities.c.last_sign_in_at.desc())
                .limit(1)
            ).first()
        return Account(str(row.id), row.email) if row else None

    def delete(self, account_id: str) -> None:
        with self._engine.begin() as connection:
            connection.execute(delete(accounts).where(accounts.c.id == _uuid(account_id)))


class PostgresRefreshTokens:
    def __init__(self, engine: Engine) -> None:
        self._engine = engine

    def add(self, token: RefreshTokenRecord) -> None:
        with self._engine.begin() as connection:
            connection.execute(
                insert(refresh_tokens).values(
                    token_hash=token.token_hash,
                    account_id=uuid.UUID(token.account_id),
                    family_id=uuid.UUID(token.family_id),
                    expires_at=token.expires_at,
                    used_at=token.used_at,
                    revoked_at=token.revoked_at,
                )
            )

    def use(self, token_hash: bytes, now: datetime) -> RefreshTokenRecord | None:
        with self._engine.begin() as connection:
            row = connection.execute(
                select(refresh_tokens)
                .where(refresh_tokens.c.token_hash == token_hash)
                .with_for_update()
            ).first()
            if row is None:
                return None
            if row.used_at is None:
                connection.execute(
                    update(refresh_tokens)
                    .where(refresh_tokens.c.token_hash == token_hash)
                    .values(used_at=now)
                )
        return _record(row)

    def find(self, token_hash: bytes) -> RefreshTokenRecord | None:
        with self._engine.connect() as connection:
            row = connection.execute(
                select(refresh_tokens).where(refresh_tokens.c.token_hash == token_hash)
            ).first()
        return _record(row) if row else None

    def revoke_family(self, family_id: str, now: datetime) -> None:
        with self._engine.begin() as connection:
            connection.execute(
                update(refresh_tokens)
                .where(
                    (refresh_tokens.c.family_id == uuid.UUID(family_id))
                    & refresh_tokens.c.revoked_at.is_(None)
                )
                .values(revoked_at=now)
            )


def _uuid(value: str) -> uuid.UUID | None:
    """None for a malformed id, which then matches nothing."""
    try:
        return uuid.UUID(value)
    except ValueError:
        return None


def _record(row) -> RefreshTokenRecord:
    return RefreshTokenRecord(
        token_hash=bytes(row.token_hash),
        account_id=str(row.account_id),
        family_id=str(row.family_id),
        expires_at=row.expires_at,
        used_at=row.used_at,
        revoked_at=row.revoked_at,
    )
