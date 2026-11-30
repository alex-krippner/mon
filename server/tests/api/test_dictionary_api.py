import pytest

from mon_server.dictionary.adapters.sqlite_jmdict import SqliteJmdictRepository
from tests.api.test_operations import client_for, fake_services
from tests.conftest import wait_ready
from tests.jmdict_file import SOURCE, entry, write_jmdict


@pytest.fixture
def client(tmp_path):
    file = write_jmdict(
        tmp_path / "d.db",
        [
            entry(
                1358280,
                ("食べる", "たべる"),
                glosses=("to eat",),
                common=True,
                labels=[{"kind": "pos", "text": "v1"}],
            ),
        ],
    )
    repo = SqliteJmdictRepository(file, SOURCE, "ja", "en")
    with client_for(fake_services(dictionaries=[repo])) as client:
        yield wait_ready(client)


def test_lookup_returns_entries_with_source_and_attribution(client):
    response = client.get("/v1/dictionary/食べる", params={"source": "ja", "gloss": "en"})

    assert response.status_code == 200
    assert response.json() == {
        "entries": [
            {
                "id": "jmdict-eng:1358280",
                "source": {
                    "id": "jmdict-eng",
                    "name": "JMdict (English)",
                    "version": "2026-11-09",
                    "attribution": "CC BY-SA 4.0, EDRDG",
                },
                "headwords": [{"text": "食べる", "reading": "たべる"}],
                "senses": [{"glosses": ["to eat"], "labels": []}],
                "labels": [{"kind": "frequency", "text": "common"}, {"kind": "pos", "text": "v1"}],
            }
        ]
    }


def test_falls_back_to_the_surface(client):
    response = client.get(
        "/v1/dictionary/食べ", params={"source": "ja", "gloss": "en", "surface": "たべる"}
    )
    assert [e["id"] for e in response.json()["entries"]] == ["jmdict-eng:1358280"]


def test_not_found_is_an_empty_list(client):
    response = client.get("/v1/dictionary/犬", params={"source": "ja", "gloss": "en"})
    assert response.status_code == 200
    assert response.json() == {"entries": []}


def test_unknown_pair_is_400(client):
    response = client.get("/v1/dictionary/猫", params={"source": "ja", "gloss": "fr"})
    assert response.status_code == 400
    assert response.json()["type"] == "unsupported-language-pair"


def test_missing_languages_are_422(client):
    assert client.get("/v1/dictionary/猫").status_code == 422


def test_lists_dictionaries(client):
    assert client.get("/v1/dictionaries").json() == {
        "dictionaries": [
            {
                "source": {
                    "id": "jmdict-eng",
                    "name": "JMdict (English)",
                    "version": "2026-11-09",
                    "attribution": "CC BY-SA 4.0, EDRDG",
                },
                "sourceLanguage": "ja",
                "glossLanguage": "en",
            }
        ]
    }
