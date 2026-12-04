"""The real app with the real packs and models: what `uvicorn --factory mon_server.main:create_app`
serves. Needs the packs (scripts/fetch_packs.py), so it is marked `data`."""

from __future__ import annotations

import pytest

pytestmark = pytest.mark.data


def test_japanese_comes_with_katakana_readings(real_client):
    response = real_client.post(
        "/v1/tokenize", json={"language": "ja", "text": "今日は良い天気です。"}
    )

    assert response.status_code == 200
    body = response.json()
    assert body["tokenizerId"].startswith("sudachipy-core@")
    assert "".join(t["surface"] for t in body["tokens"]) == "今日は良い天気です。"
    assert body["tokens"][0]["pronunciation"] == "キョウ"


def test_german_has_no_readings_and_keeps_the_spaces(real_client):
    response = real_client.post(
        "/v1/tokenize", json={"language": "de", "text": "Die Häuser sind alt."}
    )

    assert response.status_code == 200
    body = response.json()
    assert body["tokenizerId"].startswith("spacy-de_core_news_sm@")
    assert "".join(t["surface"] for t in body["tokens"]) == "Die Häuser sind alt."
    assert {t["pronunciation"] for t in body["tokens"]} == {None}


def test_both_languages_are_listed(real_client):
    languages = [t["language"] for t in real_client.get("/v1/tokenizers").json()["tokenizers"]]

    assert languages == ["de", "ja"]
