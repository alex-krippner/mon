"""The dictionary endpoints over HTTP, on a small app with a real SQLite file and no main.py."""

from __future__ import annotations

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from mon_server.core import problems
from mon_server.core.health import Lifecycle
from mon_server.dictionary.adapters import http as dictionary_http
from mon_server.dictionary.adapters.catalog import StaticDictionaryCatalog
from mon_server.dictionary.adapters.sqlite_jmdict import SqliteJmdictRepository
from mon_server.dictionary.service import LookupService
from tests.jmdict_file import SOURCE, entry, write_jmdict

SOURCE_JSON = {
    "id": "jmdict-eng",
    "name": "JMdict (English)",
    "version": "2026-11-09",
    "attribution": "CC BY-SA 4.0, EDRDG",
}


def make_client(repository, ready: bool = True) -> TestClient:
    app = FastAPI()
    app.state.lifecycle = Lifecycle(ready=ready)
    app.state.lookup_service = LookupService(StaticDictionaryCatalog([repository]))
    problems.install(app)
    app.include_router(dictionary_http.router)
    return TestClient(app)


@pytest.fixture
def repository(tmp_path):
    file = write_jmdict(
        tmp_path / "d.db",
        [
            entry(
                1358280,
                ("食べる", "たべる"),
                glosses=("to eat",),
                common=True,
                labels=[{"kind": "pos", "text": "v1"}],
            )
        ],
    )
    return SqliteJmdictRepository(file, SOURCE, "ja", "en")


@pytest.fixture
def client(repository) -> TestClient:
    return make_client(repository)


def lookup(client: TestClient, term: str, **params: str):
    return client.get(f"/v1/dictionary/{term}", params={"source": "ja", "gloss": "en", **params})


def test_a_lookup_returns_entries_with_their_source_and_attribution(client):
    response = lookup(client, "食べる")

    assert response.status_code == 200
    assert response.json() == {
        "entries": [
            {
                "id": "jmdict-eng:1358280",
                "source": SOURCE_JSON,
                "headwords": [{"text": "食べる", "reading": "たべる"}],
                "senses": [{"glosses": ["to eat"], "labels": []}],
                "labels": [{"kind": "frequency", "text": "common"}, {"kind": "pos", "text": "v1"}],
            }
        ]
    }


def test_the_surface_is_the_fallback_when_the_term_finds_nothing(client):
    response = lookup(client, "食べ", surface="たべる")

    assert [e["id"] for e in response.json()["entries"]] == ["jmdict-eng:1358280"]


def test_a_word_that_is_not_found_is_an_empty_list_not_an_error(client):
    response = lookup(client, "犬")

    assert response.status_code == 200
    assert response.json() == {"entries": []}


def test_a_language_pair_without_a_dictionary_is_a_400_problem(client):
    response = client.get("/v1/dictionary/猫", params={"source": "ja", "gloss": "fr"})

    assert response.status_code == 400
    assert response.headers["content-type"].startswith("application/problem+json")
    assert response.json()["type"] == "unsupported-language-pair"
    assert "猫" not in response.text


def test_invalid_parameters_are_422s_that_name_the_fields_and_not_the_values(client):
    missing = client.get("/v1/dictionary/猫")
    bad_tag = client.get("/v1/dictionary/猫", params={"source": "Japanese", "gloss": "en"})
    too_long = lookup(client, "語" * 101)

    assert missing.status_code == bad_tag.status_code == too_long.status_code == 422
    assert "query.source" in missing.json()["detail"]
    assert "query.source" in bad_tag.json()["detail"]
    assert "語" not in too_long.text


def test_the_dictionaries_are_listed_with_their_attribution(client):
    assert client.get("/v1/dictionaries").json() == {
        "dictionaries": [{"source": SOURCE_JSON, "sourceLanguage": "ja", "glossLanguage": "en"}]
    }


def test_both_endpoints_answer_503_until_the_services_are_loaded(repository):
    client = make_client(repository, ready=False)

    assert lookup(client, "食べる").status_code == 503
    assert client.get("/v1/dictionaries").status_code == 503


def test_the_openapi_document_names_the_operations_for_the_generated_clients(client):
    paths = client.get("/openapi.json").json()["paths"]

    assert paths["/v1/dictionary/{term}"]["get"]["operationId"] == "lookup"
    assert paths["/v1/dictionaries"]["get"]["operationId"] == "dictionaries"
