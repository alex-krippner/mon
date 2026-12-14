"""Sync between devices against a real Postgres, over HTTP (M2's "done when", ADR 10)."""

from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor

import pytest
from sqlalchemy import func, select

from mon_server.accounts.adapters.postgres import PostgresAccounts, PostgresRefreshTokens
from mon_server.accounts.adapters.tokens import JwtAccessTokens
from mon_server.accounts.service import AccountService
from mon_server.postgres.schema import sync_records
from mon_server.sync.adapters.postgres import PostgresSyncRepository
from mon_server.sync.service import SyncService
from tests.account_fakes import SECRET, FakeVerifier
from tests.apps import bearer, running, services
from tests.devices import COLLECTIONS, Device, reading, review_log, saved_word

T = 1_700_000_000_000  # Device times, ms.


def build(engine, **sync_options):
    accounts = AccountService(
        verifiers=[FakeVerifier()],
        accounts=PostgresAccounts(engine),
        refresh_tokens=PostgresRefreshTokens(engine),
        access_tokens=JwtAccessTokens(SECRET),
    )
    return services(
        accounts=accounts, sync=SyncService(PostgresSyncRepository(engine), **sync_options)
    )


@pytest.fixture
def client(engine):
    with running(build(engine)) as client:
        yield client


def token(client, subject="learner") -> str:
    return client.post("/v1/auth/google", json={"idToken": subject}).json()["accessToken"]


def devices(client, *names):
    access = token(client)
    return [Device(client, access, name) for name in names]


def assert_converged(*devices: Device) -> None:
    first, *others = devices
    for collection in COLLECTIONS:
        for other in others:
            assert other.visible(collection) == first.visible(collection), collection


def test_words_saved_offline_appear_on_a_second_device_after_reconnecting(client):
    phone, desktop = devices(client, "phone", "desktop")
    phone.write("readings", "r1", reading("猫が好き。犬も好き。"), T)
    phone.sync()
    desktop.sync()

    phone.online = False
    phone.write("savedWords", "w-neko", saved_word("r1", "猫"), T + 1000)
    phone.write("savedWords", "w-inu", saved_word("r1", "犬", note="dog"), T + 2000)
    desktop.sync()
    assert desktop.visible("savedWords") == {}

    phone.online = True
    phone.sync()
    desktop.sync()

    assert set(desktop.visible("savedWords")) == {"w-neko", "w-inu"}
    assert desktop.visible("savedWords")["w-inu"]["note"] == "dog"
    assert_converged(phone, desktop)


def test_a_new_device_gets_everything(client):
    phone, laptop = devices(client, "phone", "laptop")
    for i in range(30):
        phone.write("readings", f"r{i}", reading(f"text {i}"), T + i)
    phone.delete("readings", "r3", T + 100)
    phone.sync()

    laptop.sync()

    assert len(laptop.visible("readings")) == 29
    assert_converged(phone, laptop)


class TestSameWordEditedOnTwoDevices:
    def test_the_later_edit_wins_on_both(self, client):
        phone, desktop = devices(client, "phone", "desktop")
        phone.write("savedWords", "w1", saved_word("r1", "猫", note="original"), T)
        phone.sync()
        desktop.sync()

        # Both offline; desktop edits later but reconnects first.
        phone.write("savedWords", "w1", saved_word("r1", "猫", note="phone"), T + 1000)
        desktop.write("savedWords", "w1", saved_word("r1", "猫", note="desktop"), T + 2000)
        desktop.sync()
        phone.sync()
        desktop.sync()

        assert phone.visible("savedWords")["w1"]["note"] == "desktop"
        assert_converged(phone, desktop)

    def test_the_same_word_saved_on_both_offline_is_one_word(self, client):
        phone, desktop = devices(client, "phone", "desktop")
        phone.write("savedWords", "w1", saved_word("r1", "猫", note="phone"), T)
        desktop.write("savedWords", "w1", saved_word("r1", "猫", note="desktop"), T + 5)
        phone.sync()
        desktop.sync()
        phone.sync()

        assert phone.visible("savedWords") == desktop.visible("savedWords")
        assert phone.visible("savedWords")["w1"]["note"] == "desktop"


class TestDeleteRacingAnEdit:
    def setup_word(self, client):
        phone, desktop = devices(client, "phone", "desktop")
        phone.write("savedWords", "w1", saved_word("r1", "猫"), T)
        phone.sync()
        desktop.sync()
        return phone, desktop

    def test_a_later_delete_removes_the_word_everywhere(self, client):
        phone, desktop = self.setup_word(client)
        phone.write("savedWords", "w1", saved_word("r1", "猫", note="edited"), T + 1000)
        desktop.delete("savedWords", "w1", T + 2000)
        phone.sync()
        desktop.sync()
        phone.sync()

        assert "w1" not in phone.visible("savedWords")
        assert_converged(phone, desktop)

    def test_a_later_edit_keeps_the_word_everywhere(self, client):
        phone, desktop = self.setup_word(client)
        desktop.delete("savedWords", "w1", T + 1000)
        phone.write("savedWords", "w1", saved_word("r1", "猫", note="edited"), T + 2000)
        desktop.sync()
        phone.sync()
        desktop.sync()

        assert desktop.visible("savedWords")["w1"]["note"] == "edited"
        assert_converged(phone, desktop)


def test_review_logs_from_two_devices_are_a_union(client):
    phone, desktop = devices(client, "phone", "desktop")
    phone.write("reviewLogs", "l1", review_log("w1", 3, T), T)
    desktop.write("reviewLogs", "l2", review_log("w1", 1, T + 10), T + 10)
    phone.sync()
    desktop.sync()
    phone.sync()

    assert set(phone.visible("reviewLogs")) == {"l1", "l2"}
    assert_converged(phone, desktop)


def test_large_readings_come_in_pages(engine):
    with running(build(engine, page_bytes=300_000)) as client:
        phone, desktop = devices(client, "phone", "desktop")
        for i in range(4):
            phone.write("readings", f"r{i}", reading("猫" * 100_000), T + i)  # ~300 KB each
        phone.sync()

        answers = desktop.sync()

    assert [len(a["readings"]) for a in answers] == [1, 1, 1, 1]
    assert len(desktop.visible("readings")) == 4


def test_concurrent_syncs_of_one_account_lose_nothing(client):
    access = token(client)
    writers = [Device(client, access, f"device-{n}") for n in range(4)]
    for n, device in enumerate(writers):
        for i in range(25):
            device.write("savedWords", f"w-{n}-{i}", saved_word("r1", f"form-{n}-{i}"), T + i)

    with ThreadPoolExecutor(len(writers)) as pool:
        answers = list(pool.map(lambda d: d.sync(), writers))

    versions = sorted(a["version"] for result in answers for a in result[0]["applied"])
    assert versions == list(range(1, 101))  # One version per change, none twice, none skipped.
    reader = Device(client, access, "reader")
    reader.sync()
    assert len(reader.visible("savedWords")) == 100


def test_accounts_do_not_see_each_other(client):
    mine = Device(client, token(client, "me"), "mine")
    theirs = Device(client, token(client, "someone-else"), "theirs")
    mine.write("readings", "r1", reading("private"), T)
    mine.sync()

    theirs.sync()

    assert theirs.visible("readings") == {}


def test_deleting_the_account_deletes_its_records(client, engine):
    access = token(client)
    phone = Device(client, access, "phone")
    phone.write("readings", "r1", reading("x"), T)
    phone.sync()

    assert client.delete("/v1/account", headers=bearer(access)).status_code == 204
    retry = client.post(
        "/v1/sync", json={"deviceId": phone.device_id, "cursor": 0}, headers=bearer(access)
    )

    with engine.connect() as connection:
        left = connection.execute(select(func.count()).select_from(sync_records)).scalar_one()
    assert left == 0
    assert retry.status_code == 401
