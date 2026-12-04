"""What the lookup service needs from the outside world: dictionaries that find records by key.

Adapters satisfy these protocols structurally; this module imports no adapter.
"""

from __future__ import annotations

from collections.abc import Sequence
from typing import Protocol

from mon_server.dictionary.domain import Record, Source


class DictionaryRepository(Protocol):
    """One dictionary for one language pair."""

    @property
    def source(self) -> Source: ...

    @property
    def source_language(self) -> str:
        """Language of the headwords."""
        ...

    @property
    def gloss_language(self) -> str:
        """Language of the glosses."""
        ...

    def lookup_key(self, text: str) -> str:
        """`text` as this dictionary matches it (its key normalization), so two spellings the
        dictionary treats as one can be told apart from two that it does not."""
        ...

    def find(self, key: str) -> list[Record]:
        """Records with a headword or reading equal to `key`, in any order. The repository applies
        its own key normalization. Must be safe to call from several threads at once."""
        ...


class DictionaryCatalog(Protocol):
    """The registered dictionaries. Several may share a language pair."""

    def for_pair(self, source: str, gloss: str) -> Sequence[DictionaryRepository]: ...

    def all(self) -> Sequence[DictionaryRepository]: ...
