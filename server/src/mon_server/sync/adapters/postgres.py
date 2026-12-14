"""Synced records in Postgres (SQLAlchemy Core). One transaction per sync; the account's row in
`sync_cursors`, locked FOR UPDATE, serializes the syncs of one account."""

from __future__ import annotations

import uuid
from collections.abc import Iterable, Iterator, Sequence
from contextlib import contextmanager

from sqlalchemy import Connection, Engine, exists, func, select, tuple_, update
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.exc import IntegrityError

from mon_server.postgres.schema import sync_cursors, sync_records
from mon_server.sync.domain import Record, UnknownAccount

# Keys per `IN` query, well below Postgres' parameter limit.
KEY_BATCH = 1000


class PostgresSyncRepository:
    def __init__(self, engine: Engine) -> None:
        self._engine = engine

    @contextmanager
    def transaction(self, account_id: str) -> Iterator[PostgresSyncTransaction]:
        try:
            account = uuid.UUID(account_id)
        except ValueError:
            raise UnknownAccount from None
        with self._engine.begin() as connection:
            yield PostgresSyncTransaction(connection, account)


class PostgresSyncTransaction:
    def __init__(self, connection: Connection, account: uuid.UUID) -> None:
        self._c, self._account = connection, account

    def lock(self) -> int:
        try:
            with self._c.begin_nested():
                self._c.execute(
                    pg_insert(sync_cursors)
                    .values(account_id=self._account, version=0)
                    .on_conflict_do_nothing()
                )
        except IntegrityError:  # The account is gone (foreign key).
            raise UnknownAccount from None
        return self._c.execute(
            select(sync_cursors.c.version)
            .where(sync_cursors.c.account_id == self._account)
            .with_for_update()
        ).scalar_one()

    def get(self, keys: Sequence[tuple[str, str]]) -> dict[tuple[str, str], Record]:
        found: dict[tuple[str, str], Record] = {}
        for start in range(0, len(keys), KEY_BATCH):
            batch = keys[start : start + KEY_BATCH]
            rows = self._c.execute(
                select(sync_records).where(
                    (sync_records.c.account_id == self._account)
                    & tuple_(sync_records.c.collection, sync_records.c.id).in_(batch)
                )
            )
            for row in rows:
                record = _record(row)
                found[record.key] = record
        return found

    def put(self, records: Iterable[Record]) -> None:
        values = [
            {
                "account_id": self._account,
                "collection": r.collection,
                "id": r.id,
                "version": r.version,
                "updated_at": r.updated_at,
                "deleted": r.deleted,
                "device_id": r.device_id,
                "size_bytes": r.size_bytes,
                "data": r.data,
            }
            for r in records
        ]
        if not values:
            return
        statement = pg_insert(sync_records)
        replaced = {
            name: statement.excluded[name]
            for name in ("version", "updated_at", "deleted", "device_id", "size_bytes", "data")
        }
        self._c.execute(
            statement.on_conflict_do_update(
                index_elements=["account_id", "collection", "id"], set_=replaced
            ),
            values,
        )

    def set_version(self, version: int) -> None:
        self._c.execute(
            update(sync_cursors)
            .where(sync_cursors.c.account_id == self._account)
            .values(version=version)
        )

    def changes_since(
        self, cursor: int, up_to: int, exclude_device: str, limit: int, max_bytes: int
    ) -> tuple[list[Record], bool]:
        r = sync_records.c
        matching = (
            (r.account_id == self._account)
            & (r.version > cursor)
            & (r.version <= up_to)
            & (r.device_id != exclude_device)
        )
        # The running total of sizes, in version order; a row fits while the rows before it are
        # under the budget, so the first row always fits.
        ranked = (
            select(sync_records, func.sum(r.size_bytes).over(order_by=r.version).label("running"))
            .where(matching)
            .subquery()
        )
        rows = self._c.execute(
            select(ranked)
            .where(ranked.c.running - ranked.c.size_bytes < max_bytes)
            .order_by(ranked.c.version)
            .limit(limit)
        ).all()
        records = [_record(row) for row in rows]
        if not records:
            return [], False
        more = self._c.execute(
            select(exists().where(matching & (r.version > records[-1].version)))
        ).scalar_one()
        return records, more


def _record(row) -> Record:
    return Record(
        collection=row.collection,
        id=row.id,
        version=row.version,
        updated_at=row.updated_at,
        deleted=row.deleted,
        data=row.data,
        device_id=row.device_id,
        size_bytes=row.size_bytes,
    )
