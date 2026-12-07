"""The sync use case: push, then pull, in one transaction (ADR 10)."""

from __future__ import annotations

import time
from collections.abc import Callable, Sequence

from mon_server.sync.domain import (
    PAGE_BYTES,
    PAGE_RECORDS,
    Applied,
    Change,
    Record,
    SyncResult,
    accepts,
    clamp,
    size_of,
)
from mon_server.sync.ports import SyncRepository


def _now_ms() -> int:
    return time.time_ns() // 1_000_000


class SyncService:
    def __init__(
        self,
        repository: SyncRepository,
        clock_ms: Callable[[], int] = _now_ms,
        page_records: int = PAGE_RECORDS,
        page_bytes: int = PAGE_BYTES,
    ) -> None:
        self._repository = repository
        self._clock_ms = clock_ms
        self._page_records, self._page_bytes = page_records, page_bytes

    def sync(
        self, account_id: str, device_id: str, cursor: int, changes: Sequence[Change]
    ) -> SyncResult:
        """Applies the device's changes, then answers what changed since `cursor`.

        Each kept change gets the next version of the account. A rejected change is not an
        error: the winning record is in the answer, and the device takes it. The answer leaves
        out records this device wrote itself, except winners. Pushes of one account run one at a
        time, so a pull never sees half of one.
        """
        now_ms = self._clock_ms()
        with self._repository.transaction(account_id) as tx:
            version = tx.lock()
            current = tx.get(list(dict.fromkeys(c.key for c in changes)))
            written: dict[tuple[str, str], Record] = {}
            rejected: set[tuple[str, str]] = set()
            for change in changes:  # In order: a later change to the same record sees the earlier.
                updated_at = clamp(change.updated_at, now_ms)
                if not accepts(change, updated_at, current.get(change.key)):
                    rejected.add(change.key)
                    continue
                version += 1
                data = None if change.deleted else change.data
                record = Record(
                    collection=change.collection,
                    id=change.id,
                    version=version,
                    updated_at=updated_at,
                    deleted=change.deleted,
                    data=data,
                    device_id=device_id,
                    size_bytes=size_of(data),
                )
                current[change.key] = written[change.key] = record
                rejected.discard(change.key)
            if written:
                tx.put(written.values())
                tx.set_version(version)

            # A cursor beyond the counter means the server was restored from a backup: start over.
            since = cursor if cursor <= version else 0
            page, has_more = tx.changes_since(
                since, version, device_id, self._page_records, self._page_bytes
            )

        winners = [current[key] for key in rejected]
        winner_keys = set(rejected)
        records = winners + [r for r in page if r.key not in winner_keys]
        next_cursor = page[-1].version if has_more else version
        return SyncResult(
            cursor=next_cursor,
            has_more=has_more,
            applied=[Applied(r.collection, r.id, r.version) for r in written.values()],
            records=records,
        )
