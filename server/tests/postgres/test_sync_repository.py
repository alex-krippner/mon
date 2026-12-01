"""The sync repository against real Postgres: upserts, the lock, pages by size, tombstones."""

from __future__ import annotations

import uuid

import pytest
from sqlalchemy import insert

from mon_server.postgres.schema import accounts
from mon_server.sync.adapters.postgres import PostgresSyncRepository
from mon_server.sync.domain import Record, UnknownAccount


@pytest.fixture
def account(engine) -> str:
    account_id = uuid.uuid4()
    with engine.begin() as connection:
        connection.execute(insert(accounts).values(id=account_id))
    return str(account_id)


def record(id, version, size=10, device="phone", deleted=False) -> Record:
    data = None if deleted else {"text": "x" * size}
    return Record("readings", id, version, 1000, deleted, data, device, 0 if deleted else size)


def test_put_get_and_replace(engine, account):
    repository = PostgresSyncRepository(engine)
    with repository.transaction(account) as tx:
        assert tx.lock() == 0
        tx.put([record("a", 1), record("b", 2)])
        tx.set_version(2)
    with repository.transaction(account) as tx:
        assert tx.lock() == 2
        tx.put([record("a", 3, deleted=True)])
        tx.set_version(3)
    with repository.transaction(account) as tx:
        found = tx.get([("readings", "a"), ("readings", "b"), ("readings", "missing")])

    assert set(found) == {("readings", "a"), ("readings", "b")}
    assert found[("readings", "a")].deleted and found[("readings", "a")].data is None


def test_an_error_rolls_the_transaction_back(engine, account):
    repository = PostgresSyncRepository(engine)
    with pytest.raises(RuntimeError), repository.transaction(account) as tx:
        tx.lock()
        tx.put([record("a", 1)])
        tx.set_version(1)
        raise RuntimeError

    with repository.transaction(account) as tx:
        assert tx.lock() == 0
        assert tx.get([("readings", "a")]) == {}


def test_changes_since_by_version_device_and_size(engine, account):
    repository = PostgresSyncRepository(engine)
    with repository.transaction(account) as tx:
        tx.lock()
        tx.put(
            [
                record("a", 1, size=100),
                record("b", 2, size=100, device="desktop"),
                record("c", 3, size=100),
                record("d", 4, size=100),
            ]
        )
        tx.set_version(4)
    with repository.transaction(account) as tx:
        tx.lock()
        by_size, more_by_size = tx.changes_since(0, 4, "desktop", 500, 150)
        by_count, more_by_count = tx.changes_since(0, 4, "desktop", 2, 10**6)
        after, more_after = tx.changes_since(3, 4, "desktop", 500, 10**6)
        bounded, _ = tx.changes_since(0, 3, "desktop", 500, 10**6)

    assert [r.id for r in by_size] == ["a", "c"] and more_by_size
    assert [r.id for r in by_count] == ["a", "c"] and more_by_count
    assert [r.id for r in after] == ["d"] and not more_after
    assert [r.id for r in bounded] == ["a", "c"]


def test_a_first_record_larger_than_the_budget_still_comes(engine, account):
    repository = PostgresSyncRepository(engine)
    with repository.transaction(account) as tx:
        tx.lock()
        tx.put([record("big", 1, size=1000), record("small", 2, size=1)])
        tx.set_version(2)
        page, more = tx.changes_since(0, 2, "desktop", 500, 10)

    assert [r.id for r in page] == ["big"] and more


def test_unknown_account(engine):
    repository = PostgresSyncRepository(engine)

    with pytest.raises(UnknownAccount), repository.transaction(str(uuid.uuid4())) as tx:
        tx.lock()
    with pytest.raises(UnknownAccount), repository.transaction("not-a-uuid") as tx:
        tx.lock()
