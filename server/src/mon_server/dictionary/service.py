"""The lookup use case: the same rules as the app's JmdictDictionary and LookupWordUseCase."""

from __future__ import annotations

from mon_server.dictionary.domain import (
    MAX_RESULTS,
    Entry,
    LookupQuery,
    Record,
    UnsupportedLanguagePair,
    to_hiragana,
)
from mon_server.dictionary.ports import DictionaryCatalog, DictionaryRepository


class LookupService:
    def __init__(self, catalog: DictionaryCatalog) -> None:
        self._catalog = catalog

    def lookup(self, source: str, gloss: str, query: LookupQuery) -> list[Entry]:
        """Entries from every dictionary of the pair, each dictionary's best `MAX_RESULTS` first.

        Raises UnsupportedLanguagePair when no dictionary translates `source` into `gloss`, so a
        client can tell "no dictionary" from "not found".
        """
        dictionaries = self._catalog.for_pair(source, gloss)
        if not dictionaries:
            raise UnsupportedLanguagePair(source, gloss)
        return [entry for d in dictionaries for entry in self._lookup_in(d, query)]

    def dictionaries(self) -> list[DictionaryRepository]:
        return sorted(self._catalog.all(), key=lambda d: d.source.id)

    @staticmethod
    def _lookup_in(dictionary: DictionaryRepository, query: LookupQuery) -> list[Entry]:
        # The lemma first; the surface only when the lemma finds nothing (an unknown lemma).
        records = dictionary.find(query.lemma)
        # Compared as the dictionary matches them, like the app: "Haus" and "haus" are one key.
        if (
            not records
            and query.surface
            and dictionary.lookup_key(query.surface) != dictionary.lookup_key(query.lemma)
        ):
            records = dictionary.find(query.surface)
        reading = to_hiragana(query.reading) if query.reading else None

        def rank(record: Record) -> tuple[bool, bool, int]:
            return (not record.has_reading(reading), not record.common, record.number)

        best = sorted(records, key=rank)[:MAX_RESULTS]
        return [Entry.of(dictionary.source, record) for record in best]
