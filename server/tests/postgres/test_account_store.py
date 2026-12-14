"""The account adapters against real Postgres."""

from __future__ import annotations

import uuid
from concurrent.futures import ThreadPoolExecutor
from datetime import UTC, datetime, timedelta

from sqlalchemy import func, select

from mon_server.accounts.adapters.postgres import PostgresAccounts, PostgresRefreshTokens
from mon_server.accounts.adapters.tokens import JwtAccessTokens
from mon_server.accounts.domain import RefreshTokenRecord, VerifiedIdentity
from mon_server.accounts.service import AccountService
from mon_server.postgres.schema import accounts, refresh_tokens
from tests.account_fakes import SECRET, FakeVerifier

NOW = datetime(2026, 12, 1, tzinfo=UTC)
GOOGLE = VerifiedIdentity("google", "sub-1", "a@example.com")


def new_id() -> str:
    return str(uuid.uuid4())


def test_find_or_create_finds_the_same_account(engine):
    store = PostgresAccounts(engine)

    first = store.find_or_create(GOOGLE, new_id())
    again = store.find_or_create(VerifiedIdentity("google", "sub-1", "new@example.com"), new_id())

    assert again.id == first.id
    assert store.get(first.id).email == "new@example.com"


def test_concurrent_first_sign_ins_make_one_account(engine):
    store = PostgresAccounts(engine)

    with ThreadPoolExecutor(8) as pool:
        ids = set(pool.map(lambda _: store.find_or_create(GOOGLE, new_id()).id, range(8)))

    with engine.connect() as connection:
        count = connection.execute(select(func.count()).select_from(accounts)).scalar_one()
    assert len(ids) == 1
    assert count == 1


def test_get_unknown_or_malformed_account(engine):
    store = PostgresAccounts(engine)

    assert store.get(new_id()) is None
    assert store.get("not-a-uuid") is None


def test_refresh_token_is_used_once(engine):
    account = PostgresAccounts(engine).find_or_create(GOOGLE, new_id())
    tokens = PostgresRefreshTokens(engine)
    record = RefreshTokenRecord(b"hash-1", account.id, new_id(), NOW + timedelta(days=1))
    tokens.add(record)

    first = tokens.use(b"hash-1", NOW)
    second = tokens.use(b"hash-1", NOW + timedelta(seconds=5))

    assert first.used_at is None
    assert second.used_at == NOW
    assert tokens.use(b"unknown", NOW) is None


def test_revoke_family(engine):
    account = PostgresAccounts(engine).find_or_create(GOOGLE, new_id())
    tokens = PostgresRefreshTokens(engine)
    family = new_id()
    tokens.add(RefreshTokenRecord(b"a", account.id, family, NOW + timedelta(days=1)))
    tokens.add(RefreshTokenRecord(b"b", account.id, family, NOW + timedelta(days=1)))
    tokens.add(RefreshTokenRecord(b"c", account.id, new_id(), NOW + timedelta(days=1)))

    tokens.revoke_family(family, NOW)

    assert tokens.find(b"a").revoked_at == NOW
    assert tokens.find(b"b").revoked_at == NOW
    assert tokens.find(b"c").revoked_at is None


def test_service_on_postgres_and_account_deletion_cascades(engine):
    service = AccountService(
        verifiers=[FakeVerifier()],
        accounts=PostgresAccounts(engine),
        refresh_tokens=PostgresRefreshTokens(engine),
        access_tokens=JwtAccessTokens(SECRET),
    )
    session = service.sign_in("google", "sub-9:z@example.com")
    refreshed = service.refresh(session.refresh_token)

    service.delete_account(refreshed.account.id)

    with engine.connect() as connection:
        left = connection.execute(select(func.count()).select_from(refresh_tokens)).scalar_one()
    assert left == 0
    assert service.account(refreshed.account.id) is None
