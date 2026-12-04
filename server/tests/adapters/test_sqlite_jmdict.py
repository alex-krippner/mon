"""The jmdict-sqlite reader on tiny files built like the app's JmdictWriter builds them."""

from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor

import pytest

from mon_server.dictionary.adapters.sqlite_jmdict import SqliteJmdictRepository
from mon_server.dictionary.domain import Headword, Label
from tests.jmdict_file import SOURCE, entry, write_jmdict


def repository(path):
    return SqliteJmdictRepository(path, SOURCE, "ja", "en")


def test_it_finds_by_headword_and_by_reading(tmp_path):
    file = write_jmdict(
        tmp_path / "d.db", [entry(1, ("猫", "ねこ"), glosses=("cat",), common=True)]
    )
    repo = repository(file)

    by_text, by_reading = repo.find("猫"), repo.find("ねこ")

    assert by_text == by_reading
    [record] = by_text
    assert record.number == 1
    assert record.common
    assert record.headwords == (Headword("猫", "ねこ"),)
    assert record.senses[0].glosses == ("cat",)
    assert repo.find("犬") == []


def test_labels_are_mapped_and_an_unknown_kind_becomes_other(tmp_path):
    file = write_jmdict(
        tmp_path / "d.db",
        [
            entry(
                1,
                "走る",
                labels=[{"kind": "pos", "text": "v5r"}],
                sense_labels=[{"kind": "future-kind", "text": "x"}],
            )
        ],
    )

    [record] = repository(file).find("走る")

    assert record.labels == (Label("pos", "v5r"),)
    assert record.senses[0].labels == (Label("other", "x"),)


def test_the_files_key_normalization_is_applied_to_queries(tmp_path):
    file = write_jmdict(
        tmp_path / "d.db", [entry(1, "Haus"), entry(2, "Bär")], key_normalization="nfc-lower"
    )
    repo = repository(file)

    assert [r.number for r in repo.find("HAUS")] == [1]
    assert [r.number for r in repo.find("BÄR")] == [2]  # A decomposed ä finds the composed.


def test_the_lookup_key_is_the_text_as_the_file_matches_it(tmp_path):
    raw = repository(write_jmdict(tmp_path / "a.db", [entry(1, "Haus")]))
    lower = repository(
        write_jmdict(tmp_path / "b.db", [entry(1, "Haus")], key_normalization="nfc-lower")
    )

    assert raw.lookup_key("HAUS") == "HAUS"
    assert lower.lookup_key("HAUS") == "haus"
    assert lower.lookup_key("BA\u0308R") == "b\u00e4r"


def test_without_the_meta_row_keys_are_matched_exactly(tmp_path):
    file = write_jmdict(tmp_path / "d.db", [entry(1, "Haus")])

    assert repository(file).find("haus") == []


def test_a_rule_it_does_not_know_or_another_format_fails_at_startup(tmp_path):
    with pytest.raises(ValueError, match="normalization"):
        repository(write_jmdict(tmp_path / "a.db", [], key_normalization="nfkc-fold"))
    with pytest.raises(ValueError, match="jmdict-sqlite"):
        repository(write_jmdict(tmp_path / "b.db", [], fmt="other"))


def test_it_is_safe_to_use_from_several_threads(tmp_path):
    file = write_jmdict(tmp_path / "d.db", [entry(n, f"語{n}") for n in range(50)])
    repo = repository(file)

    with ThreadPoolExecutor(8) as pool:
        results = list(pool.map(lambda n: repo.find(f"語{n}")[0].number, range(50)))

    assert results == list(range(50))


def test_the_file_is_opened_read_only(tmp_path):
    repo = repository(write_jmdict(tmp_path / "d.db", [entry(1, "猫")]))

    with pytest.raises(Exception, match="readonly"):
        repo._connection().execute("DELETE FROM entry")
