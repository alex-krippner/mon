"""Splitting long texts into pieces a tokenizer accepts, without losing a character.

Splitting can change the tokens at a boundary, so it prefers boundaries where no word crosses:
line breaks first, then sentence ends, and only as a last resort the middle of a sentence.
"""

from __future__ import annotations

import re
from collections.abc import Iterator

# A sentence ends after one of these, plus any closing quotes or brackets and spaces that follow.
_SENTENCE = re.compile(r".*?(?:[。！？!?.]+[」』）)\]\"']*\s*|$)", re.DOTALL)


def split(text: str, max_bytes: int | None) -> list[str]:
    """Pieces of `text`, each at most `max_bytes` long in UTF-8, that join back to `text`."""
    if max_bytes is None or _size(text) <= max_bytes:
        return [text]
    if max_bytes < 4:
        raise ValueError("max_bytes must fit any one character (4 bytes)")
    return list(_pack(_pieces(text, max_bytes), max_bytes))


def _pieces(text: str, max_bytes: int) -> Iterator[str]:
    """Lines, or sentences of a line that is too long, or hard cuts of a sentence that is too long.
    Each piece fits on its own."""
    for line in text.splitlines(keepends=True):
        if _size(line) <= max_bytes:
            yield line
            continue
        for sentence in _sentences(line):
            if _size(sentence) <= max_bytes:
                yield sentence
            else:
                yield from _hard_cut(sentence, max_bytes)


def _sentences(line: str) -> Iterator[str]:
    for match in _SENTENCE.finditer(line):
        if match.group():
            yield match.group()


def _hard_cut(text: str, max_bytes: int) -> Iterator[str]:
    piece: list[str] = []
    size = 0
    for char in text:
        char_size = _size(char)
        if size + char_size > max_bytes:
            yield "".join(piece)
            piece, size = [], 0
        piece.append(char)
        size += char_size
    if piece:
        yield "".join(piece)


def _pack(pieces: Iterator[str], max_bytes: int) -> Iterator[str]:
    """Joins neighbouring pieces greedily, so there are as few calls as possible."""
    chunk: list[str] = []
    size = 0
    for piece in pieces:
        piece_size = _size(piece)
        if chunk and size + piece_size > max_bytes:
            yield "".join(chunk)
            chunk, size = [], 0
        chunk.append(piece)
        size += piece_size
    if chunk:
        yield "".join(chunk)


def _size(text: str) -> int:
    return len(text.encode("utf-8"))
