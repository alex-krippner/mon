"""Japanese, with SudachiPy and the `sudachi-core` pack. The only module that imports sudachipy.

It mirrors the app's `SudachiReader`: split mode A, the reading form as pronunciation, the full
part-of-speech list, and the same dictionary file, so both sides produce the same tokens.
"""

from __future__ import annotations

import threading
from pathlib import Path

from sudachipy import Dictionary, SplitMode

from mon_server.tokenize.domain import Token

# SudachiPy 0.6 rejects one input above 49,149 bytes ("Input is too long"); stay well below it.
MAX_CHUNK_BYTES = 32_000


class SudachiTokenizer:
    """Implements the `Tokenizer` port for Japanese."""

    language = "ja"
    max_chunk_bytes = MAX_CHUNK_BYTES

    def __init__(self, dictionary_file: Path, version: str) -> None:
        # The dictionary is memory-mapped once and shared; a SudachiPy tokenizer may only be used
        # by the thread that created it, so each worker thread gets its own.
        self._dictionary = Dictionary(dict=str(dictionary_file.resolve()))
        self._local = threading.local()
        self.id = f"sudachipy-core@{version}"
        self.tokenize("準備")  # Fail at startup, not on the first request.

    def tokenize(self, text: str) -> list[Token]:
        tokenizer = getattr(self._local, "tokenizer", None)
        if tokenizer is None:
            tokenizer = self._dictionary.create(mode=SplitMode.A)
            self._local.tokenizer = tokenizer
        return [
            Token(
                surface=m.surface(),
                dictionary_form=m.dictionary_form(),
                pronunciation=_reading(m.surface(), m.reading_form()),
                part_of_speech=tuple(m.part_of_speech()),
            )
            for m in tokenizer.tokenize(text)
        ]


def _reading(surface: str, reading: str) -> str:
    """SudachiPy gives a line break itself as its reading; the app's Java Sudachi gives "". The app's
    is kept, so both sides store the same tokens (checked by the app's TokenizeContractTest)."""
    return "" if not surface.strip("\r\n") else reading
