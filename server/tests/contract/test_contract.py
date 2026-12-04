"""The published contract: the server answers every fixture exactly, and the committed OpenAPI
document matches the code."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

CONTRACT = Path(__file__).resolve().parents[3] / "contract"
FIXTURES = sorted((CONTRACT / "fixtures" / "tokenize").glob("*.json"))


def test_there_are_fixtures_for_every_language():
    languages = {json.loads(f.read_text("utf-8"))["language"] for f in FIXTURES}
    assert languages == {"ja", "de"}


@pytest.mark.data
@pytest.mark.parametrize("fixture", FIXTURES, ids=lambda f: f.stem)
def test_server_answers_the_fixture(real_client, fixture):
    expected = json.loads(fixture.read_text("utf-8"))

    response = real_client.post(
        "/v1/tokenize", json={"language": expected["language"], "text": expected["text"]}
    )

    assert response.status_code == 200
    assert response.json() == {"tokenizerId": expected["tokenizerId"], "tokens": expected["tokens"]}


@pytest.mark.parametrize("fixture", FIXTURES, ids=lambda f: f.stem)
def test_fixture_tokens_cover_their_text(fixture):
    data = json.loads(fixture.read_text("utf-8"))
    assert "".join(t["surface"] for t in data["tokens"]) == data["text"]


def test_openapi_document_is_up_to_date():
    from scripts.export_openapi import OUT, render

    assert OUT.read_text("utf-8") == render(), "run: uv run python scripts/export_openapi.py"


@pytest.mark.data
def test_chunking_does_not_change_the_tokens(real_client):
    """A text above Sudachi's limit is cut at line breaks; its tokens equal those of its lines."""
    lines = [json.loads(f.read_text("utf-8"))["text"] for f in FIXTURES if f.stem.startswith("ja")]
    line = "".join(text.replace("\r\n", "\n").rstrip("\n") + "\n" for text in lines)
    text = line * (60_000 // len(line.encode()) + 1)
    assert len(text.encode()) > 49_149

    def tokens(t):
        return real_client.post("/v1/tokenize", json={"language": "ja", "text": t}).json()["tokens"]

    assert tokens(text) == tokens(line) * (text.count(line))
