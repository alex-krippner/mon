"""What the tokenize service needs from the outside world, not how it is done.

Adapters satisfy these protocols structurally: they don't inherit from them, and this module
imports no adapter.
"""

from __future__ import annotations

from collections.abc import Sequence
from typing import Protocol

from mon_server.tokenize.domain import Token


class Tokenizer(Protocol):
    """Tokenizes one language. A new language is one class like this plus one line in main.py."""

    @property
    def language(self) -> str:
        """BCP 47 language tag, e.g. "ja"."""
        ...

    @property
    def id(self) -> str:
        """`name@version`; changes whenever the tokens could change."""
        ...

    @property
    def max_chunk_bytes(self) -> int | None:
        """The longest text (UTF-8 bytes) one `tokenize` call accepts; None for no limit."""
        ...

    def tokenize(self, text: str) -> list[Token]:
        """The tokens of `text`; their surfaces join to `text`. Must be safe to call from several
        threads at once."""
        ...


class TokenizerCatalog(Protocol):
    """The registered tokenizers, one per language."""

    def get(self, language: str) -> Tokenizer | None: ...

    def all(self) -> Sequence[Tokenizer]: ...
