"""Hand-written fakes for the ports, like the app's FakeTokenizerProvider."""

from __future__ import annotations

import re

from mon_server.tokenize.domain import Token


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
