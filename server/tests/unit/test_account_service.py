"""The account rules with in-memory fakes: sign-in, rotation, reuse detection, sign-out."""

from __future__ import annotations

import pytest

from mon_server.accounts.domain import (
    InvalidAccessToken,
    InvalidCredential,
    InvalidRefreshToken,
    ProviderNotConfigured,
)
from tests.account_fakes import Clock, fake_account_service


def test_first_sign_in_creates_the_account_and_the_next_finds_it():
    service, _, _ = fake_account_service()

    first = service.sign_in("google", "sub-1:a@example.com")
    second = service.sign_in("google", "sub-1:a@example.com")
    other = service.sign_in("google", "sub-2")

    assert first.account.id == second.account.id
    assert other.account.id != first.account.id
    assert first.account.email == "a@example.com"
    assert first.refresh_token != second.refresh_token


def test_access_token_names_the_account():
    service, _, _ = fake_account_service()
    session = service.sign_in("google", "sub-1")

    assert service.authenticate(session.access_token) == session.account.id
    assert session.access_token_expires_in == 15 * 60


def test_invalid_credentials_and_unknown_providers_are_refused():
    service, _, _ = fake_account_service()

    with pytest.raises(InvalidCredential):
        service.sign_in("google", "bad")
    with pytest.raises(ProviderNotConfigured):
        service.sign_in("password", "x")


def test_refresh_rotates_the_token():
    service, _, _ = fake_account_service()
    session = service.sign_in("google", "sub-1")

    refreshed = service.refresh(session.refresh_token)

    assert refreshed.account == session.account
    assert refreshed.refresh_token != session.refresh_token
    assert service.authenticate(refreshed.access_token) == session.account.id


def test_reusing_a_rotated_token_revokes_the_whole_sign_in():
    clock = Clock()
    service, _, _ = fake_account_service(clock)
    stolen = service.sign_in("google", "sub-1").refresh_token
    current = service.refresh(stolen).refresh_token
    clock.advance(minutes=5)

    with pytest.raises(InvalidRefreshToken):
        service.refresh(stolen)
    # The legitimate holder is signed out too: one of the two is not the user.
    with pytest.raises(InvalidRefreshToken):
        service.refresh(current)


def test_a_retry_within_the_grace_period_is_not_a_theft():
    clock = Clock()
    service, _, _ = fake_account_service(clock)
    token = service.sign_in("google", "sub-1").refresh_token
    lost = service.refresh(token)  # The answer never reached the device.
    clock.advance(seconds=20)

    retried = service.refresh(token)

    assert service.refresh(retried.refresh_token).account == lost.account


def test_expired_refresh_token_is_refused():
    clock = Clock()
    service, _, _ = fake_account_service(clock)
    token = service.sign_in("google", "sub-1").refresh_token
    clock.advance(days=61)

    with pytest.raises(InvalidRefreshToken):
        service.refresh(token)


def test_unknown_refresh_token_is_refused():
    service, _, _ = fake_account_service()

    with pytest.raises(InvalidRefreshToken):
        service.refresh("never-issued")


def test_sign_out_revokes_the_session_only():
    service, _, _ = fake_account_service()
    phone = service.sign_in("google", "sub-1")
    desktop = service.sign_in("google", "sub-1")

    service.sign_out(phone.refresh_token)
    service.sign_out("unknown")  # Ignored.

    with pytest.raises(InvalidRefreshToken):
        service.refresh(phone.refresh_token)
    assert service.refresh(desktop.refresh_token).account == desktop.account


def test_deleted_account_can_not_refresh():
    service, _, _ = fake_account_service()
    session = service.sign_in("google", "sub-1")

    service.delete_account(session.account.id)

    with pytest.raises(InvalidRefreshToken):
        service.refresh(session.refresh_token)
    assert service.account(session.account.id) is None


def test_garbage_access_token_is_refused():
    service, _, _ = fake_account_service()

    with pytest.raises(InvalidAccessToken):
        service.authenticate("not-a-jwt")
