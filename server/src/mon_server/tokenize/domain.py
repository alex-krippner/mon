"""What tokenizing means, in plain Python. No framework or NLP library is imported here."""

from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True, slots=True)
class Token:
    """One token of a text, the same shape as the app's `MonToken`.

    `pronunciation` is None when the tokenizer has no reading (every language but Japanese); the
    reader then shows no furigana. Japanese readings are katakana.
    """

    surface: str
    dictionary_form: str
    pronunciation: str | None
    part_of_speech: tuple[str, ...]


@dataclass(frozen=True, slots=True)
class TokenizedText:
    """The tokens of a text and the id of the tokenizer that made them (`name@version`).

    Clients store the id with the text (`tokenizedWith` in the app), so a new dictionary or model
    version is a new id.
    """

    tokenizer_id: str
    tokens: list[Token]


@dataclass(frozen=True, slots=True)
class TokenizerInfo:
    """A language the server can tokenize, and the id its tokens will carry."""

    language: str
    tokenizer_id: str


class UnsupportedLanguage(Exception):
    """No tokenizer is registered for the language."""

    def __init__(self, language: str) -> None:
        super().__init__(f"No tokenizer for language {language!r}")
        self.language = language


class TokenizerFailed(Exception):
    """The tokenizer broke the contract, e.g. its tokens do not cover the text."""


def covers(tokens: list[Token], text: str) -> bool:
    """The contract every tokenizer keeps: the surfaces, joined without a separator, are the text.

    Clients draw the text by joining the surfaces, so whitespace and line breaks are tokens too.
    """
    return "".join(token.surface for token in tokens) == text
