import pytest

from mon_server.dictionary.adapters.catalog import StaticDictionaryCatalog
from mon_server.dictionary.domain import (
    Headword,
    Label,
    LookupQuery,
    Record,
    Sense,
    Source,
    UnsupportedLanguagePair,
    to_hiragana,
)
from mon_server.dictionary.service import LookupService


class FakeDictionary:
    def __init__(self, source_id="d", source="ja", gloss="en", records=None):
        self.source = Source(source_id, source_id, "1", "attr")
        self.source_language, self.gloss_language = source, gloss
        self.records = records or {}
        self.keys: list[str] = []

    def find(self, key):
        self.keys.append(key)
        return list(self.records.get(key, []))


def record(number, text="語", reading=None, common=False):
    return Record(number, common, (Headword(text, reading),), (Sense(("g",)),))


def service(*dictionaries):
    return LookupService(StaticDictionaryCatalog(dictionaries))


def test_lemma_first_and_surface_only_when_nothing_found():
    d = FakeDictionary(records={"食べる": [record(1)], "食べた": [record(2)]})

    assert [e.id for e in service(d).lookup("ja", "en", LookupQuery("食べる", "食べた"))] == ["d:1"]
    assert d.keys == ["食べる"]

    found = service(d).lookup("ja", "en", LookupQuery("食べ", "食べた"))
    assert [e.id for e in found] == ["d:2"]


def test_ranks_reading_match_then_common_then_number():
    records = [
        record(5, "日", "ひ"),
        record(3, "日", "にち", common=True),
        record(4, "日", "か"),
        record(1, "日", "ひ", common=True),
    ]
    d = FakeDictionary(records={"日": records})

    ranked = service(d).lookup("ja", "en", LookupQuery("日", reading="ヒ"))

    assert [e.id for e in ranked] == ["d:1", "d:5", "d:3", "d:4"]


def test_keeps_ten_per_dictionary_and_marks_common():
    d = FakeDictionary(records={"語": [record(n, common=n == 7) for n in range(20)]})

    entries = service(d).lookup("ja", "en", LookupQuery("語"))

    assert len(entries) == 10
    assert entries[0].id == "d:7"
    assert entries[0].labels == (Label("frequency", "common"),)


def test_concatenates_dictionaries_of_the_pair_and_ignores_others():
    a = FakeDictionary("a", records={"猫": [record(1)]})
    b = FakeDictionary("b", records={"猫": [record(2)]})
    german = FakeDictionary("c", gloss="de", records={"猫": [record(3)]})

    entries = service(b, german, a).lookup("ja", "en", LookupQuery("猫"))

    assert [e.id for e in entries] == ["a:1", "b:2"]


def test_no_dictionary_for_the_pair():
    with pytest.raises(UnsupportedLanguagePair):
        service(FakeDictionary()).lookup("ja", "fr", LookupQuery("猫"))


def test_to_hiragana_matches_the_app():
    assert to_hiragana("カタカナー漢字ヴァ") == "かたかなー漢字ゔぁ"
