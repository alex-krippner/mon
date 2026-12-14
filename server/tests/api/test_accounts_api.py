"""The account endpoints over HTTP, with in-memory stores."""

from __future__ import annotations

import pytest

from tests.account_fakes import fake_account_service
from tests.apps import bearer, running, services


@pytest.fixture
def client():
    service, _, _ = fake_account_service()
    with running(services(accounts=service)) as client:
        yield client


def sign_in(client, credential="sub-1:learner@example.com") -> dict:
    response = client.post("/v1/auth/google", json={"idToken": credential})
    assert response.status_code == 200, response.text
    return response.json()


def test_sign_in_answers_a_session(client):
    session = sign_in(client)

    assert session["account"]["email"] == "learner@example.com"
    assert session["accessTokenExpiresIn"] == 900
    assert session["accessToken"] and session["refreshToken"]


def test_invalid_google_token_is_401(client):
    response = client.post("/v1/auth/google", json={"idToken": "bad"})

    assert response.status_code == 401
    assert response.json()["type"] == "unauthenticated"
    assert response.headers["www-authenticate"] == "Bearer"


def test_account_needs_a_bearer_token(client):
    session = sign_in(client)

    assert client.get("/v1/account").status_code == 401
    assert client.get("/v1/account", headers=bearer("garbage")).status_code == 401
    me = client.get("/v1/account", headers=bearer(session["accessToken"]))
    assert me.json() == session["account"]


def test_refresh_and_reuse(client):
    session = sign_in(client)
    old = session["refreshToken"]

    refreshed = client.post("/v1/auth/refresh", json={"refreshToken": old})
    assert refreshed.status_code == 200
    assert refreshed.json()["refreshToken"] != old

    unknown = client.post("/v1/auth/refresh", json={"refreshToken": "nope"})
    assert unknown.status_code == 401


def test_sign_out_revokes_the_refresh_token(client):
    session = sign_in(client)

    assert (
        client.post("/v1/auth/sign-out", json={"refreshToken": session["refreshToken"]}).status_code
        == 204
    )
    again = client.post("/v1/auth/refresh", json={"refreshToken": session["refreshToken"]})
    assert again.status_code == 401


def test_delete_account(client):
    session = sign_in(client)
    headers = bearer(session["accessToken"])

    assert client.delete("/v1/account", headers=headers).status_code == 204
    assert client.get("/v1/account", headers=headers).status_code == 401


def test_without_a_database_accounts_are_not_configured():
    with running(services()) as client:
        response = client.post("/v1/auth/google", json={"idToken": "x"})
        me = client.get("/v1/account", headers=bearer("x"))

    assert response.status_code == 503
    assert response.json()["type"] == "not-configured"
    assert me.status_code == 503


def test_unknown_fields_are_refused(client):
    response = client.post("/v1/auth/google", json={"idToken": "x", "email": "a@b.c"})

    assert response.status_code == 422


def test_dev_sign_in_is_off_by_default(client):
    response = client.post("/v1/auth/dev", json={"name": "alex"})

    assert response.status_code == 404
    assert response.json()["type"] == "not-found"


def test_dev_sign_in_when_enabled():
    service, _, _ = fake_account_service(dev_sign_in=True)
    with running(services(accounts=service)) as client:
        first = client.post("/v1/auth/dev", json={"name": "Alex"})
        second = client.post("/v1/auth/dev", json={"name": "alex"})
        other = client.post("/v1/auth/dev", json={"name": "sam"})
        me = client.get("/v1/account", headers=bearer(first.json()["accessToken"]))

    assert first.status_code == 200
    assert first.json()["account"]["id"] == second.json()["account"]["id"]
    assert first.json()["account"]["id"] != other.json()["account"]["id"]
    assert me.json()["email"] is None


def test_dev_sign_in_refuses_odd_names():
    service, _, _ = fake_account_service(dev_sign_in=True)
    with running(services(accounts=service)) as client:
        response = client.post("/v1/auth/dev", json={"name": "../etc"})

    assert response.status_code == 401
