"""POST /v1/sync over HTTP with in-memory stores: the contract's checks and a quick round trip.
The same scenarios against Postgres are in tests/postgres/test_sync_scenarios.py."""

from __future__ import annotations

import pytest

from mon_server.sync.service import SyncService
from tests.account_fakes import fake_account_service
from tests.apps import bearer, running, services
from tests.devices import Device, reading, saved_word
from tests.sync_fakes import MemorySyncRepository

DEVICE = "6f1c2a8e-0000-4000-8000-000000000001"


@pytest.fixture
def app():
    accounts, _, _ = fake_account_service()
    built = services(accounts=accounts, sync=SyncService(MemorySyncRepository()))
    with running(built, max_sync_body_bytes=64 * 1024) as client:
        session = client.post("/v1/auth/google", json={"idToken": "sub-1"}).json()
        yield client, session["accessToken"]


def test_round_trip_between_two_devices(app):
    client, token = app
    phone, desktop = Device(client, token, "phone"), Device(client, token, "desktop")
    phone.write("readings", "r1", reading("猫が好き。"), at=1000)
    phone.write("savedWords", "w1", saved_word("r1", "猫"), at=1001)

    phone.sync()
    desktop.sync()

    assert desktop.visible("readings")["r1"]["text"] == "猫が好き。"
    assert desktop.visible("savedWords")["w1"]["dictionaryForm"] == "猫"


def test_sync_needs_a_token(app):
    client, _ = app

    response = client.post("/v1/sync", json={"deviceId": DEVICE, "cursor": 0})

    assert response.status_code == 401


def test_the_body_is_checked(app):
    client, token = app

    def post(body):
        return client.post("/v1/sync", json=body, headers=bearer(token))

    assert post({"deviceId": DEVICE, "cursor": 0}).status_code == 200
    assert post({"deviceId": "../etc", "cursor": 0}).status_code == 422
    assert post({"deviceId": DEVICE, "cursor": -1}).status_code == 422
    missing_data = {"id": "r1", "baseVersion": None, "updatedAt": 1}
    assert post({"deviceId": DEVICE, "cursor": 0, "readings": [missing_data]}).status_code == 422
    bad_rating = {
        "id": "l1",
        "baseVersion": None,
        "updatedAt": 1,
        "data": {"wordId": "w1", "rating": 5, "reviewedAt": 1},
    }
    assert post({"deviceId": DEVICE, "cursor": 0, "reviewLogs": [bad_rating]}).status_code == 422
    deleted = {"id": "r1", "baseVersion": None, "updatedAt": 1, "deleted": True}
    assert post({"deviceId": DEVICE, "cursor": 0, "readings": [deleted]}).status_code == 200


def test_too_many_changes_are_refused(app):
    client, token = app
    change = {"id": "r1", "baseVersion": None, "updatedAt": 1, "deleted": True}

    response = client.post(
        "/v1/sync",
        json={"deviceId": DEVICE, "cursor": 0, "readings": [change] * 501},
        headers=bearer(token),
    )

    assert response.status_code == 422


def test_sync_has_its_own_body_cap(app):
    client, token = app
    # Above the general cap (512 KB by default) is fine for sync up to its own (64 KB here).
    small = {"id": "r1", "baseVersion": None, "updatedAt": 1, "data": reading("x" * 10_000)}
    large = {"id": "r2", "baseVersion": None, "updatedAt": 1, "data": reading("x" * 100_000)}

    def post(change):
        body = {"deviceId": DEVICE, "cursor": 0, "readings": [change]}
        return client.post("/v1/sync", json=body, headers=bearer(token))

    assert post(small).status_code == 200
    assert post(large).status_code == 413


def test_without_a_database_sync_is_not_configured():
    with running(services()) as client:
        response = client.post("/v1/sync", json={"deviceId": DEVICE, "cursor": 0})

    assert response.status_code == 503
    assert response.json()["type"] == "not-configured"


def test_unknown_data_fields_are_ignored(app):
    """A newer app may send fields this server does not know yet."""
    client, token = app
    data = reading("x") | {"futureField": 1}

    response = client.post(
        "/v1/sync",
        json={
            "deviceId": DEVICE,
            "cursor": 0,
            "readings": [{"id": "r1", "baseVersion": None, "updatedAt": 1, "data": data}],
        },
        headers=bearer(token),
    )

    assert response.status_code == 200
