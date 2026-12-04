"""Hand-written fakes for the ports, like the app's FakeTokenizerProvider."""

from __future__ import annotations

import re
from collections.abc import Sequence

from mon_server.dictionary.domain import Record, Source
from mon_server.tokenize.domain import Token
from mon_server.tokenize.ports import Tokenizer


class FakeTokenizer:
    """Splits at spaces and keeps the spaces as tokens; records every call."""

    def __init__(
        self,
        language: str = "xx",
        id: str = "fake@1",
        max_chunk_bytes: int | None = None,
        drop_last: bool = False,
    ) -> None:
        self.language = language
        self.id = id
        self.max_chunk_bytes = max_chunk_bytes
        self.calls: list[str] = []
        self._drop_last = drop_last

    def tokenize(self, text: str) -> list[Token]:
        self.calls.append(text)
        tokens = [
            Token(part, part.lower(), None, ("SPACE",) if part.isspace() else ("X",))
            for part in re.findall(r"\s+|\S+", text)
        ]
        return tokens[:-1] if self._drop_last and tokens else tokens


class FakeCatalog:
    """A TokenizerCatalog over a list, so the service is tested without the real adapters."""

    def __init__(self, tokenizers: Sequence[Tokenizer]) -> None:
        self._by_language = {tokenizer.language: tokenizer for tokenizer in tokenizers}

    def get(self, language: str) -> Tokenizer | None:
        return self._by_language.get(language)

    def all(self) -> Sequence[Tokenizer]:
        return list(self._by_language.values())


class FakeDictionary:
    """A DictionaryRepository over a dict of key to records; records every key it is asked for."""

    def __init__(
        self,
        source_id: str = "d",
        source: str = "ja",
        gloss: str = "en",
        records: dict[str, list[Record]] | None = None,
    ) -> None:
        self.source = Source(source_id, source_id, "1", "attr")
        self.source_language, self.gloss_language = source, gloss
        self.records = records or {}
        self.keys: list[str] = []

    def find(self, key: str) -> list[Record]:
        self.keys.append(key)
        return list(self.records.get(key, []))
