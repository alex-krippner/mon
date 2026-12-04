"""End to end with the real JMdict packs, through the real app. Marked `data`: it needs the packs
(scripts/fetch_packs.py)."""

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


@pytest.mark.parametrize(("gloss", "source_id"), [("en", "jmdict-eng"), ("de", "jmdict-ger")])
def test_a_common_verb_is_found_in_english_and_in_german(client, gloss, source_id):
    response = client.get(
        "/v1/dictionary/食べる", params={"source": "ja", "gloss": gloss, "reading": "タベル"}
    )

    assert response.status_code == 200
    first = response.json()["entries"][0]
    assert first["id"] == f"{source_id}:1358280"
    assert {"kind": "frequency", "text": "common"} in first["labels"]
    assert first["source"]["attribution"].startswith("This app uses the JMdict")


def test_an_inflected_surface_falls_back_to_the_surface(client):
    response = client.get(
        "/v1/dictionary/食べ", params={"source": "ja", "gloss": "en", "surface": "食べる"}
    )

    assert response.json()["entries"][0]["id"] == "jmdict-eng:1358280"


def test_the_baked_in_dictionaries_are_listed(client):
    listed = client.get("/v1/dictionaries").json()["dictionaries"]

    assert [d["source"]["id"] for d in listed] == ["jmdict-eng", "jmdict-ger"]
