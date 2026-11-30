"""The dictionary registry: a fixed set built once in main.py."""

from __future__ import annotations

from collections.abc import Iterable, Sequence

from mon_server.dictionary.ports import DictionaryRepository


class StaticDictionaryCatalog:
    """Implements `DictionaryCatalog`; several dictionaries may share a language pair."""

    def __init__(self, dictionaries: Iterable[DictionaryRepository]) -> None:
        self._all = sorted(dictionaries, key=lambda d: d.source.id)

    def for_pair(self, source: str, gloss: str) -> Sequence[DictionaryRepository]:
        return [d for d in self._all if d.source_language == source and d.gloss_language == gloss]

    def all(self) -> Sequence[DictionaryRepository]:
        return list(self._all)
