"""Synced records and the conflict rule, in plain Python (ADR 10).

A record is the latest state of one thing a client syncs (a reading, a saved word, a review log),
or its tombstone. The server does not look inside `data`; the HTTP adapter checks its shape.
"""

from __future__ import annotations

import json
from collections.abc import Mapping
from dataclasses import dataclass
from typing import Any

# A device clock ahead of the server's by more than this is treated as if it were this far ahead,
# so a wrong clock can't win every conflict forever.
MAX_CLOCK_SKEW_MS = 60_000

# One answer carries at most this many records, or about this many bytes of data (at least one
# record, whatever its size).
PAGE_RECORDS = 500
PAGE_BYTES = 4 * 1024 * 1024


@dataclass(frozen=True, slots=True)
class Change:
    """A device's change to one record. `base_version` is the version the device last saw, None
    if it never saw the record (it created it)."""

    collection: str
    id: str
    base_version: int | None
    updated_at: int  # the device's time of the change, ms since epoch
    deleted: bool
    data: Mapping[str, Any] | None  # None for a delete

    @property
    def key(self) -> tuple[str, str]:
        return (self.collection, self.id)


@dataclass(frozen=True, slots=True)
class Record:
    collection: str
    id: str
    version: int
    updated_at: int
    deleted: bool
    data: Mapping[str, Any] | None
    device_id: str
    size_bytes: int

    @property
    def key(self) -> tuple[str, str]:
        return (self.collection, self.id)


@dataclass(frozen=True, slots=True)
class Applied:
    """A pushed change the server kept, with the version it got."""

    collection: str
    id: str
    version: int


@dataclass(frozen=True, slots=True)
class SyncResult:
    cursor: int
    has_more: bool
    applied: list[Applied]
    records: list[Record]  # changes from other devices, and the winners of rejected changes


class UnknownAccount(Exception):
    """The account was deleted while its access token was still valid."""


def size_of(data: Mapping[str, Any] | None) -> int:
    """The size of a record's data as JSON, to cap the size of an answer."""
    return 0 if data is None else len(json.dumps(data, ensure_ascii=False).encode())


def accepts(change: Change, updated_at: int, current: Record | None) -> bool:
    """Whether a change replaces the server's record.

    - A new record, or one nobody else changed since the device saw it (`base_version` is the
      current version): yes.
    - Otherwise both changed it: the later `updated_at` wins; on equal times a delete wins; if that
      ties too, the server's copy stays. Clients apply the same order (`remote_wins`).
    """
    if current is None or change.base_version == current.version:
        return True
    return (updated_at, change.deleted) > (current.updated_at, current.deleted)


def clamp(updated_at: int, now_ms: int) -> int:
    return min(updated_at, now_ms + MAX_CLOCK_SKEW_MS)
