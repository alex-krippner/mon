"""The lookup use case against fake dictionaries: no SQLite, no HTTP."""

from __future__ import annotations

import pytest

from mon_server.dictionary.adapters.catalog import StaticDictionaryCatalog
from mon_server.dictionary.domain import (
    Headword,
    Label,
    LookupQuery,
    Record,
    Sense,
    UnsupportedLanguagePair,
    to_hiragana,
)
from mon_server.dictionary.service import LookupService
from tests.fakes import FakeDictionary


def record(number, text="語", reading=None, common=False):
    return Record(number, common, (Headword(text, reading),), (Sense(("g",)),))


def service(*dictionaries):
    return LookupService(StaticDictionaryCatalog(dictionaries))


def test_the_lemma_is_tried_first_and_the_surface_only_when_it_finds_nothing():
    d = FakeDictionary(records={"食べる": [record(1)], "食べた": [record(2)]})

    found = service(d).lookup("ja", "en", LookupQuery("食べる", "食べた"))
    assert [e.id for e in found] == ["d:1"]
    assert d.keys == ["食べる"]

    fallback = service(d).lookup("ja", "en", LookupQuery("食べ", "食べた"))
    assert [e.id for e in fallback] == ["d:2"]


def test_the_surface_is_not_asked_again_when_it_is_the_lemma():
    d = FakeDictionary()

    service(d).lookup("ja", "en", LookupQuery("猫", "猫"))

    assert d.keys == ["猫"]


def test_a_surface_that_is_the_lemma_after_normalization_is_not_asked_again():
    d = FakeDictionary(source="de", lower_keys=True)

    service(d).lookup("de", "en", LookupQuery("Haus", "haus"))

    assert d.keys == ["Haus"]  # "Haus" and "haus" are one key to this dictionary.


def test_a_surface_that_differs_after_normalization_is_the_fallback():
    d = FakeDictionary(source="de", lower_keys=True, records={"häuser": [record(2)]})

    found = service(d).lookup("de", "en", LookupQuery("Haus", "Häuser"))

    assert [e.id for e in found] == ["d:2"]
    assert d.keys == ["Haus", "Häuser"]


def test_entries_are_ranked_by_reading_match_then_common_then_number():
    records = [
        record(5, "日", "ひ"),
        record(3, "日", "にち", common=True),
        record(4, "日", "か"),
        record(1, "日", "ひ", common=True),
    ]
    d = FakeDictionary(records={"日": records})

    ranked = service(d).lookup("ja", "en", LookupQuery("日", reading="ヒ"))

    assert [e.id for e in ranked] == ["d:1", "d:5", "d:3", "d:4"]


def test_a_dictionary_keeps_its_best_ten_and_marks_the_common_ones():
    d = FakeDictionary(records={"語": [record(n, common=n == 7) for n in range(20)]})

    entries = service(d).lookup("ja", "en", LookupQuery("語"))

    assert len(entries) == 10
    assert entries[0].id == "d:7"
    assert entries[0].labels == (Label("frequency", "common"),)


def test_the_dictionaries_of_the_pair_are_joined_in_id_order_and_others_are_ignored():
    a = FakeDictionary("a", records={"猫": [record(1)]})
    b = FakeDictionary("b", records={"猫": [record(2)]})
    german = FakeDictionary("c", gloss="de", records={"猫": [record(3)]})

    entries = service(b, german, a).lookup("ja", "en", LookupQuery("猫"))

    assert [e.id for e in entries] == ["a:1", "b:2"]


def test_a_word_that_is_not_found_is_an_empty_list():
    assert service(FakeDictionary()).lookup("ja", "en", LookupQuery("犬")) == []


def test_no_dictionary_for_the_pair_is_not_the_same_as_not_found():
    with pytest.raises(UnsupportedLanguagePair) as error:
        service(FakeDictionary()).lookup("ja", "fr", LookupQuery("猫"))

    assert (error.value.source, error.value.gloss) == ("ja", "fr")


def test_the_dictionaries_are_listed_by_id():
    listed = service(FakeDictionary("b"), FakeDictionary("a")).dictionaries()

    assert [d.source.id for d in listed] == ["a", "b"]


def test_to_hiragana_matches_the_app():
    assert to_hiragana("カタカナー漢字ヴァ") == "かたかなー漢字ゔぁ"
