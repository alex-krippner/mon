"""An in-memory SyncRepository with the same semantics as the Postgres one: one lock, and changes
that become visible only when the transaction ends without an error."""

from __future__ import annotations

import threading
from collections.abc import Iterable, Iterator, Sequence
from contextlib import contextmanager

from mon_server.sync.domain import Record, UnknownAccount


class MemorySyncRepository:
    def __init__(self) -> None:
        self.versions: dict[str, int] = {}
        self.records: dict[str, dict[tuple[str, str], Record]] = {}
        self.deleted_accounts: set[str] = set()
        self._lock = threading.Lock()

    @contextmanager
    def transaction(self, account_id: str) -> Iterator[MemorySyncTransaction]:
        with self._lock:
            tx = MemorySyncTransaction(self, account_id)
            yield tx
            self.versions[account_id] = tx.version
            self.records.setdefault(account_id, {}).update(tx.written)


class MemorySyncTransaction:
    def __init__(self, repository: MemorySyncRepository, account_id: str) -> None:
        self._repository, self._account = repository, account_id
        self.version = repository.versions.get(account_id, 0)
        self.written: dict[tuple[str, str], Record] = {}

    def _all(self) -> dict[tuple[str, str], Record]:
        return self._repository.records.get(self._account, {}) | self.written

    def lock(self) -> int:
        if self._account in self._repository.deleted_accounts:
            raise UnknownAccount
        return self.version

    def get(self, keys: Sequence[tuple[str, str]]) -> dict[tuple[str, str], Record]:
        records = self._all()
        return {k: records[k] for k in keys if k in records}

    def put(self, records: Iterable[Record]) -> None:
        self.written.update((r.key, r) for r in records)

    def set_version(self, version: int) -> None:
        self.version = version

    def changes_since(
        self, cursor: int, up_to: int, exclude_device: str, limit: int, max_bytes: int
    ) -> tuple[list[Record], bool]:
        matching = sorted(
            (
                r
                for r in self._all().values()
                if cursor < r.version <= up_to and r.device_id != exclude_device
            ),
            key=lambda r: r.version,
        )
        page: list[Record] = []
        total = 0
        for record in matching:
            if len(page) == limit or (page and total >= max_bytes):
                break
            page.append(record)
            total += record.size_bytes
        return page, len(page) < len(matching)
