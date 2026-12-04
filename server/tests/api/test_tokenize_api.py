"""The tokenize endpoints over HTTP, on a small app wired with fakes (no NLP library)."""

from __future__ import annotations

import logging

from fastapi import FastAPI
from fastapi.testclient import TestClient

from mon_server.core import problems
from mon_server.core.health import Lifecycle
from mon_server.tokenize.adapters import http as tokenize_http
from mon_server.tokenize.service import TokenizeService
from tests.fakes import FakeCatalog, FakeTokenizer

TEXT = "ひみつ の 言葉"


def make_client(
    *tokenizers: FakeTokenizer, ready: bool = True, **lifecycle: str | None
) -> TestClient:
    app = FastAPI()
    app.state.lifecycle = Lifecycle(ready=ready, **lifecycle)
    app.state.tokenize_service = TokenizeService(FakeCatalog(tokenizers))
    problems.install(app)
    app.include_router(tokenize_http.router)
    return TestClient(app)


def test_it_tokenizes_and_answers_in_camel_case():
    client = make_client(FakeTokenizer("de", "fake-de@1"))

    response = client.post("/v1/tokenize", json={"language": "de", "text": "Das Haus"})

    assert response.status_code == 200
    assert response.json() == {
        "tokenizerId": "fake-de@1",
        "tokens": [
            {
                "surface": "Das",
                "dictionaryForm": "das",
                "pronunciation": None,
                "partOfSpeech": ["X"],
            },
            {
                "surface": " ",
                "dictionaryForm": " ",
                "pronunciation": None,
                "partOfSpeech": ["SPACE"],
            },
            {
                "surface": "Haus",
                "dictionaryForm": "haus",
                "pronunciation": None,
                "partOfSpeech": ["X"],
            },
        ],
    }


def test_an_unsupported_language_is_a_400_problem_that_never_echoes_the_text(caplog):
    caplog.set_level(logging.INFO)
    client = make_client(FakeTokenizer("de"))

    response = client.post("/v1/tokenize", json={"language": "fr", "text": TEXT})

    assert response.status_code == 400
    assert response.headers["content-type"].startswith("application/problem+json")
    body = response.json()
    assert body["type"] == "unsupported-language"
    assert "fr" in body["detail"]
    assert TEXT not in response.text


def test_a_tokenizer_that_breaks_the_contract_is_a_500_problem_and_the_text_is_not_logged(caplog):
    caplog.set_level(logging.INFO)
    client = make_client(FakeTokenizer("de", drop_last=True))

    response = client.post("/v1/tokenize", json={"language": "de", "text": TEXT})

    assert response.status_code == 500
    assert response.json()["type"] == "tokenizer-failed"
    assert TEXT not in response.text
    assert TEXT not in caplog.text


def test_an_error_inside_the_tokenizer_is_a_500_problem_too_and_never_quotes_the_text(caplog):
    caplog.set_level(logging.INFO)
    error = RuntimeError(f"cannot read {TEXT}")
    client = make_client(FakeTokenizer("de", "fake-de@1", raises=error))

    response = client.post("/v1/tokenize", json={"language": "de", "text": TEXT})

    assert response.status_code == 500
    assert response.headers["content-type"].startswith("application/problem+json")
    assert response.json()["type"] == "tokenizer-failed"
    assert TEXT not in response.text
    assert TEXT not in caplog.text


def test_an_invalid_request_is_a_422_that_names_the_fields_and_not_their_values():
    client = make_client(FakeTokenizer("de"))

    response = client.post("/v1/tokenize", json={"language": "German", "text": TEXT, "extra": 1})

    assert response.status_code == 422
    body = response.json()
    assert body["type"] == "invalid-request"
    assert "language" in body["detail"]
    assert "extra" in body["detail"]
    assert TEXT not in response.text


def test_a_text_above_the_limit_is_a_422():
    client = make_client(FakeTokenizer("de"))
    text = "a" * (tokenize_http.MAX_TEXT_CHARS + 1)

    response = client.post("/v1/tokenize", json={"language": "de", "text": text})

    assert response.status_code == 422


def test_the_tokenizers_are_listed_by_language():
    client = make_client(FakeTokenizer("ja", "fake-ja@2"), FakeTokenizer("de", "fake-de@1"))

    response = client.get("/v1/tokenizers")

    assert response.status_code == 200
    assert response.json() == {
        "tokenizers": [
            {"language": "de", "id": "fake-de@1"},
            {"language": "ja", "id": "fake-ja@2"},
        ]
    }


def test_both_endpoints_answer_503_until_the_services_are_loaded():
    client = make_client(FakeTokenizer("de"), ready=False)

    tokenize = client.post("/v1/tokenize", json={"language": "de", "text": "Haus"})
    listing = client.get("/v1/tokenizers")

    assert tokenize.status_code == listing.status_code == 503
    assert tokenize.json()["type"] == "not-ready"
    assert "Retry-After" in tokenize.headers


def test_the_openapi_document_names_the_operations_for_the_generated_clients():
    client = make_client(FakeTokenizer("de"))

    paths = client.get("/openapi.json").json()["paths"]

    assert paths["/v1/tokenize"]["post"]["operationId"] == "tokenize"
    assert paths["/v1/tokenizers"]["get"]["operationId"] == "tokenizers"
