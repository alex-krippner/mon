"""The tokenizer registry: a fixed set built once in main.py."""

from __future__ import annotations

from collections.abc import Iterable, Sequence

from mon_server.tokenize.ports import Tokenizer


class StaticCatalog:
    """Implements `TokenizerCatalog` with one tokenizer per language."""

    def __init__(self, tokenizers: Iterable[Tokenizer]) -> None:
        self._by_language: dict[str, Tokenizer] = {}
        for tokenizer in tokenizers:
            if tokenizer.language in self._by_language:
                raise ValueError(f"Two tokenizers for {tokenizer.language!r}")
            self._by_language[tokenizer.language] = tokenizer

    def get(self, language: str) -> Tokenizer | None:
        return self._by_language.get(language)

    def all(self) -> Sequence[Tokenizer]:
        return list(self._by_language.values())
