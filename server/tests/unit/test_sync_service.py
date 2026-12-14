"""The sync rules (ADR 10) with an in-memory repository: versions, conflicts, tombstones, pages."""

from __future__ import annotations

import pytest

from mon_server.sync.domain import MAX_CLOCK_SKEW_MS, Change, UnknownAccount
from mon_server.sync.service import SyncService
from tests.sync_fakes import MemorySyncRepository

ACCOUNT = "account-1"
NOW = 1_800_000_000_000


def word(id="w1", note=None, base=None, at=NOW - 1000, deleted=False) -> Change:
    data = None if deleted else {"dictionaryForm": "猫", "note": note}
    return Change("savedWords", id, base, at, deleted, data)


@pytest.fixture
def service():
    return SyncService(MemorySyncRepository(), clock_ms=lambda: NOW)


def test_versions_count_up_per_account(service):
    first = service.sync(ACCOUNT, "phone", 0, [word("a"), word("b")])
    other = service.sync("account-2", "phone", 0, [word("a")])

    assert [a.version for a in first.applied] == [1, 2]
    assert first.cursor == 2
    assert other.cursor == 1


def test_a_device_gets_the_others_changes_but_not_its_own(service):
    service.sync(ACCOUNT, "phone", 0, [word("a")])

    phone = service.sync(ACCOUNT, "phone", 0, [])
    desktop = service.sync(ACCOUNT, "desktop", 0, [])

    assert phone.records == []
    assert [r.id for r in desktop.records] == ["a"]
    assert desktop.cursor == 1


def test_nothing_new_after_the_cursor(service):
    service.sync(ACCOUNT, "phone", 0, [word("a")])
    cursor = service.sync(ACCOUNT, "desktop", 0, []).cursor

    assert service.sync(ACCOUNT, "desktop", cursor, []).records == []


def test_an_edit_of_the_version_seen_applies(service):
    service.sync(ACCOUNT, "phone", 0, [word(note="old")])
    seen = service.sync(ACCOUNT, "desktop", 0, []).records[0]

    result = service.sync(ACCOUNT, "desktop", 1, [word(note="new", base=seen.version, at=1)])

    # Even with an older timestamp: nobody else changed the record since the device saw it.
    assert [a.version for a in result.applied] == [2]
    assert service.sync(ACCOUNT, "phone", 1, []).records[0].data["note"] == "new"


class TestSameWordEditedOnTwoDevices:
    def both_saw_version_1(self, service):
        service.sync(ACCOUNT, "phone", 0, [word(note="first", at=NOW - 10_000)])
        service.sync(ACCOUNT, "desktop", 0, [])  # Both have seen version 1.

    def test_the_later_edit_wins_whatever_the_order_of_syncs(self, service):
        self.both_saw_version_1(service)
        # Desktop edited later but syncs first; the phone's older edit then loses.
        service.sync(ACCOUNT, "desktop", 1, [word(note="desktop", base=1, at=NOW - 1000)])
        phone = service.sync(ACCOUNT, "phone", 1, [word(note="phone", base=1, at=NOW - 2000)])

        assert phone.applied == []
        assert [(r.id, r.data["note"]) for r in phone.records] == [("w1", "desktop")]

    def test_the_later_edit_wins_when_it_syncs_last(self, service):
        self.both_saw_version_1(service)
        service.sync(ACCOUNT, "desktop", 1, [word(note="desktop", base=1, at=NOW - 2000)])
        phone = service.sync(ACCOUNT, "phone", 1, [word(note="phone", base=1, at=NOW - 1000)])
        desktop = service.sync(ACCOUNT, "desktop", 2, [])

        assert [a.version for a in phone.applied] == [3]
        assert desktop.records[0].data["note"] == "phone"

    def test_equal_times_keep_the_servers_copy(self, service):
        self.both_saw_version_1(service)
        service.sync(ACCOUNT, "desktop", 1, [word(note="desktop", base=1, at=NOW - 1000)])
        phone = service.sync(ACCOUNT, "phone", 1, [word(note="phone", base=1, at=NOW - 1000)])

        assert phone.applied == []
        assert phone.records[0].data["note"] == "desktop"


class TestDeleteRacingAnEdit:
    def both_saw_version_1(self, service):
        service.sync(ACCOUNT, "phone", 0, [word(note="n")])
        service.sync(ACCOUNT, "desktop", 0, [])

    def test_a_later_delete_wins(self, service):
        self.both_saw_version_1(service)
        service.sync(ACCOUNT, "phone", 1, [word(note="edit", base=1, at=NOW - 2000)])
        desktop = service.sync(ACCOUNT, "desktop", 1, [word(base=1, at=NOW - 1000, deleted=True)])
        phone = service.sync(ACCOUNT, "phone", 2, [])

        assert len(desktop.applied) == 1
        assert phone.records[0].deleted and phone.records[0].data is None

    def test_a_later_edit_brings_the_record_back(self, service):
        self.both_saw_version_1(service)
        service.sync(ACCOUNT, "desktop", 1, [word(base=1, at=NOW - 2000, deleted=True)])
        phone = service.sync(ACCOUNT, "phone", 1, [word(note="edit", base=1, at=NOW - 1000)])
        desktop = service.sync(ACCOUNT, "desktop", 2, [])

        assert len(phone.applied) == 1
        assert not desktop.records[0].deleted
        assert desktop.records[0].data["note"] == "edit"

    def test_at_the_same_time_the_delete_wins(self, service):
        self.both_saw_version_1(service)
        service.sync(ACCOUNT, "phone", 1, [word(note="edit", base=1, at=NOW - 1000)])
        desktop = service.sync(ACCOUNT, "desktop", 1, [word(base=1, at=NOW - 1000, deleted=True)])

        assert len(desktop.applied) == 1


def test_the_same_new_record_from_two_devices_is_one_record(service):
    # Saved word ids derive from (reading, form), so both devices create the same id offline.
    service.sync(ACCOUNT, "phone", 0, [word(note="phone", at=NOW - 2000)])
    desktop = service.sync(ACCOUNT, "desktop", 0, [word(note="desktop", at=NOW - 1000)])
    phone = service.sync(ACCOUNT, "phone", 1, [])

    assert len(desktop.applied) == 1
    assert phone.records[0].data["note"] == "desktop"


def test_a_clock_far_ahead_is_clamped(service):
    service.sync(ACCOUNT, "phone", 0, [word(note="future", at=NOW + 10**9)])
    service.sync(ACCOUNT, "desktop", 0, [])
    stored = service.sync(ACCOUNT, "laptop", 0, []).records[0]

    assert stored.updated_at == NOW + MAX_CLOCK_SKEW_MS


def test_a_delete_drops_the_data(service):
    service.sync(ACCOUNT, "phone", 0, [Change("readings", "r1", None, NOW, False, {"text": "x"})])
    service.sync(ACCOUNT, "phone", 1, [Change("readings", "r1", 1, NOW, True, {"text": "x"})])

    tombstone = service.sync(ACCOUNT, "desktop", 0, []).records[0]
    assert tombstone.deleted and tombstone.data is None and tombstone.size_bytes == 0


def test_pages_by_count_and_cursor_continues():
    service = SyncService(MemorySyncRepository(), clock_ms=lambda: NOW, page_records=2)
    service.sync(ACCOUNT, "phone", 0, [word(f"w{i}") for i in range(5)])

    pages, cursor, more = [], 0, True
    while more:
        result = service.sync(ACCOUNT, "desktop", cursor, [])
        pages.append([r.id for r in result.records])
        cursor, more = result.cursor, result.has_more

    assert pages == [["w0", "w1"], ["w2", "w3"], ["w4"]]
    assert cursor == 5


def test_pages_by_size_but_at_least_one_record():
    service = SyncService(MemorySyncRepository(), clock_ms=lambda: NOW, page_bytes=10)
    big = [Change("readings", f"r{i}", None, NOW, False, {"text": "x" * 50}) for i in range(3)]
    service.sync(ACCOUNT, "phone", 0, big)

    first = service.sync(ACCOUNT, "desktop", 0, [])

    assert [r.id for r in first.records] == ["r0"]
    assert first.has_more and first.cursor == 1


def test_a_rejected_change_gets_the_winner_even_if_this_device_wrote_it(service):
    # The device crashed after the server kept its change: it pushes the change again.
    service.sync(ACCOUNT, "phone", 0, [word(note="n", at=NOW - 1000)])

    retry = service.sync(ACCOUNT, "phone", 0, [word(note="n", at=NOW - 1000)])

    assert retry.applied == []
    assert [(r.id, r.version) for r in retry.records] == [("w1", 1)]


def test_a_cursor_beyond_the_counter_starts_over(service):
    service.sync(ACCOUNT, "phone", 0, [word("a")])

    # As after restoring a backup: the device has seen more than the server has.
    restored = service.sync(ACCOUNT, "desktop", 99, [])

    assert [r.id for r in restored.records] == ["a"]
    assert restored.cursor == 1


def test_a_deleted_account_can_not_sync():
    repository = MemorySyncRepository()
    repository.deleted_accounts.add(ACCOUNT)

    with pytest.raises(UnknownAccount):
        SyncService(repository).sync(ACCOUNT, "phone", 0, [])
