"""Every table of the one database, as SQLAlchemy Core tables (ADR 8). Alembic's migrations must
build exactly this (tests/postgres/test_migrations.py).

Deleting an account deletes everything it owns, by cascade.
"""

from __future__ import annotations

from sqlalchemy import (
    BigInteger,
    Boolean,
    Column,
    DateTime,
    ForeignKey,
    Index,
    Integer,
    LargeBinary,
    MetaData,
    PrimaryKeyConstraint,
    Table,
    Text,
    Uuid,
    func,
)
from sqlalchemy.dialects.postgresql import JSONB

# Stable constraint names, so migrations can refer to them.
metadata = MetaData(
    naming_convention={
        "ix": "ix_%(table_name)s_%(column_0_N_name)s",
        "uq": "uq_%(table_name)s_%(column_0_N_name)s",
        "ck": "ck_%(table_name)s_%(constraint_name)s",
        "fk": "fk_%(table_name)s_%(column_0_name)s_%(referred_table_name)s",
        "pk": "pk_%(table_name)s",
    }
)


def _account_id(primary_key: bool = False) -> Column:
    return Column(
        "account_id",
        Uuid,
        ForeignKey("accounts.id", ondelete="CASCADE"),
        nullable=False,
        primary_key=primary_key,
    )


accounts = Table(
    "accounts",
    metadata,
    Column("id", Uuid, primary_key=True),
    Column("created_at", DateTime(timezone=True), nullable=False, server_default=func.now()),
)

# How an account signs in: (provider, subject), e.g. ("google", the ID token's `sub`).
identities = Table(
    "identities",
    metadata,
    Column("provider", Text, nullable=False),
    Column("subject", Text, nullable=False),
    _account_id(),
    Column("email", Text),
    Column("created_at", DateTime(timezone=True), nullable=False, server_default=func.now()),
    Column("last_sign_in_at", DateTime(timezone=True), nullable=False, server_default=func.now()),
    PrimaryKeyConstraint("provider", "subject"),
    Index(None, "account_id"),
)

# Refresh tokens, stored only as SHA-256 hashes (ADR 9). A family is one sign-in on one device.
refresh_tokens = Table(
    "refresh_tokens",
    metadata,
    Column("token_hash", LargeBinary, primary_key=True),
    _account_id(),
    Column("family_id", Uuid, nullable=False),
    Column("expires_at", DateTime(timezone=True), nullable=False),
    Column("used_at", DateTime(timezone=True)),
    Column("revoked_at", DateTime(timezone=True)),
    Column("created_at", DateTime(timezone=True), nullable=False, server_default=func.now()),
    Index(None, "family_id"),
    Index(None, "account_id"),
)

# The last version given out per account (ADR 10). Its row is the lock that serializes syncs.
sync_cursors = Table(
    "sync_cursors",
    metadata,
    _account_id(primary_key=True),
    Column("version", BigInteger, nullable=False, server_default="0"),
)

# One row per synced record: its latest state, or a tombstone (deleted, data null).
sync_records = Table(
    "sync_records",
    metadata,
    _account_id(),
    Column("collection", Text, nullable=False),
    Column("id", Text, nullable=False),
    Column("version", BigInteger, nullable=False),
    Column("updated_at", BigInteger, nullable=False),  # the device's time, ms since epoch
    Column("deleted", Boolean, nullable=False),
    Column("device_id", Text, nullable=False),  # the device that wrote this version
    Column("size_bytes", Integer, nullable=False),
    Column("data", JSONB(none_as_null=True)),
    PrimaryKeyConstraint("account_id", "collection", "id"),
    Index(None, "account_id", "version"),
)
