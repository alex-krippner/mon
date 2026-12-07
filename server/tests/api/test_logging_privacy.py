"""Logs never contain tokens, e-mail addresses or synced content (ADR 9, ADR 10)."""

from __future__ import annotations

from mon_server.sync.service import SyncService
from tests.account_fakes import fake_account_service
from tests.apps import running, services
from tests.devices import Device, reading, saved_word
from tests.sync_fakes import MemorySyncRepository


def test_sign_in_and_sync_log_nothing_personal(capsys):
    accounts, _, _ = fake_account_service()
    built = services(accounts=accounts, sync=SyncService(MemorySyncRepository()))
    with running(built, log_level="DEBUG") as client:
        session = client.post(
            "/v1/auth/google", json={"idToken": "sub-1:private@example.com"}
        ).json()
        refreshed = client.post("/v1/auth/refresh", json={"refreshToken": session["refreshToken"]})
        device = Device(client, session["accessToken"])
        device.write("readings", "r1", reading("秘密の日記"), 1)
        device.write("savedWords", "w1", saved_word("r1", "秘密", note="my note"), 2)
        device.sync()

    logs = capsys.readouterr().out
    assert '"route": "/v1/sync"' in logs  # The requests are logged, by route only.
    for secret in (
        "private@example.com",
        session["accessToken"],
        session["refreshToken"],
        refreshed.json()["refreshToken"],
        "秘密",
        "my note",
    ):
        assert secret not in logs
