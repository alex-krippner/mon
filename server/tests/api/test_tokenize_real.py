"""The real app with the real packs and models: what `uvicorn --factory mon_server.main:create_app`
serves. Needs the packs (scripts/fetch_packs.py), so it is marked `data`."""

from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from mon_server.main import create_app
from tests.api.test_app import wait_until

pytestmark = pytest.mark.data


@pytest.fixture(scope="module")
def client(settings):
    with TestClient(create_app(settings)) as client:
        wait_until(client, "/ready", 200)
        yield client


def test_japanese_comes_with_katakana_readings(client):
    response = client.post("/v1/tokenize", json={"language": "ja", "text": "今日は良い天気です。"})

    assert response.status_code == 200
    body = response.json()
    assert body["tokenizerId"].startswith("sudachipy-core@")
    assert "".join(t["surface"] for t in body["tokens"]) == "今日は良い天気です。"
    assert body["tokens"][0]["pronunciation"] == "キョウ"


def test_german_has_no_readings_and_keeps_the_spaces(client):
    response = client.post("/v1/tokenize", json={"language": "de", "text": "Die Häuser sind alt."})

    assert response.status_code == 200
    body = response.json()
    assert body["tokenizerId"].startswith("spacy-de_core_news_sm@")
    assert "".join(t["surface"] for t in body["tokens"]) == "Die Häuser sind alt."
    assert {t["pronunciation"] for t in body["tokens"]} == {None}


def test_both_languages_are_listed(client):
    languages = [t["language"] for t in client.get("/v1/tokenizers").json()["tokenizers"]]

    assert languages == ["de", "ja"]
