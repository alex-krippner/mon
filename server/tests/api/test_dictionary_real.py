"""End to end with the real JMdict packs."""

import pytest

pytestmark = pytest.mark.data


def test_looks_up_a_common_verb_in_english_and_german(real_client):
    for gloss, source_id in (("en", "jmdict-eng"), ("de", "jmdict-ger")):
        response = real_client.get(
            "/v1/dictionary/食べる", params={"source": "ja", "gloss": gloss, "reading": "タベル"}
        )
        assert response.status_code == 200
        first = response.json()["entries"][0]
        assert first["id"] == f"{source_id}:1358280"
        assert {"kind": "frequency", "text": "common"} in first["labels"]
        assert first["source"]["attribution"].startswith("This app uses the JMdict")


def test_inflected_surface_falls_back(real_client):
    response = real_client.get(
        "/v1/dictionary/食べ", params={"source": "ja", "gloss": "en", "surface": "食べる"}
    )
    assert response.json()["entries"][0]["id"] == "jmdict-eng:1358280"


def test_lists_the_baked_in_dictionaries(real_client):
    ids = [d["source"]["id"] for d in real_client.get("/v1/dictionaries").json()["dictionaries"]]
    assert ids == ["jmdict-eng", "jmdict-ger"]
