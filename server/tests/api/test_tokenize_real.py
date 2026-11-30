"""End to end with the real tokenizers and packs."""

from __future__ import annotations

import pytest

pytestmark = pytest.mark.data


def tokenize(client, language, text):
    response = client.post("/v1/tokenize", json={"language": language, "text": text})
    assert response.status_code == 200, response.text
    return response.json()


def test_japanese_matches_the_apps_sudachi_settings(real_client):
    body = tokenize(real_client, "ja", "食べた")

    assert body["tokenizerId"] == "sudachipy-core@20260428"
    # Split mode A: 食べ + た; the reading form in katakana; six POS levels.
    assert body["tokens"] == [
        {
            "surface": "食べ",
            "dictionaryForm": "食べる",
            "pronunciation": "タベ",
            "partOfSpeech": ["動詞", "一般", "*", "*", "下一段-バ行", "連用形-一般"],
        },
        {
            "surface": "た",
            "dictionaryForm": "た",
            "pronunciation": "タ",
            "partOfSpeech": ["助動詞", "*", "*", "*", "助動詞-タ", "終止形-一般"],
        },
    ]


def test_german_has_lemmas_and_no_pronunciation(real_client):
    body = tokenize(real_client, "de", "Die Häuser.")

    assert body["tokenizerId"] == "spacy-de_core_news_sm@3.8.0"
    assert [(t["surface"], t["dictionaryForm"]) for t in body["tokens"]] == [
        ("Die", "der"),
        (" ", " "),
        ("Häuser", "Haus"),
        (".", "."),
    ]
    assert all(t["pronunciation"] is None for t in body["tokens"])


def test_a_text_above_sudachis_input_limit_is_chunked(real_client):
    text = ("吾輩は猫である。名前はまだ無い。\n" * 2_000)[:49_000]
    assert len(text.encode()) > 49_149

    body = tokenize(real_client, "ja", text)

    assert "".join(t["surface"] for t in body["tokens"]) == text


def test_lists_both_tokenizers(real_client):
    assert real_client.get("/v1/tokenizers").json() == {
        "tokenizers": [
            {"language": "de", "id": "spacy-de_core_news_sm@3.8.0"},
            {"language": "ja", "id": "sudachipy-core@20260428"},
        ]
    }
