"""What the sync service needs: one transaction per sync, under a per-account lock."""

from __future__ import annotations

from collections.abc import Iterable, Sequence
from contextlib import AbstractContextManager
from typing import Protocol

from mon_server.sync.domain import Record


class SyncTransaction(Protocol):
    """Everything in one database transaction, committed when the context exits normally."""

    def lock(self) -> int:
        """Locks the account's version counter until the end of the transaction and returns the
        last version given out (0 for a new account). Raises UnknownAccount."""
        ...

    def get(self, keys: Sequence[tuple[str, str]]) -> dict[tuple[str, str], Record]:
        """The records with these (collection, id) keys that exist."""
        ...

    def put(self, records: Iterable[Record]) -> None:
        """Inserts or replaces records."""
        ...

    def set_version(self, version: int) -> None: ...

    def changes_since(
        self, cursor: int, up_to: int, exclude_device: str, limit: int, max_bytes: int
    ) -> tuple[list[Record], bool]:
        """Records with `cursor < version <= up_to` not last written by `exclude_device`, by
        version: at most `limit`, and only as many as fit in `max_bytes` (but at least one).
        The flag says whether more are left."""
        ...


class SyncRepository(Protocol):
    def transaction(self, account_id: str) -> AbstractContextManager[SyncTransaction]: ...
