"""Dictionary entries and lookup rules, in plain Python. The shapes follow the app's
`DictionaryEntry` (core/model/.../Dictionary.kt)."""

from __future__ import annotations

from dataclasses import dataclass

MAX_RESULTS = 10


@dataclass(frozen=True, slots=True)
class Source:
    """Where entries come from. `attribution` is the licence text clients must show."""

    id: str
    name: str
    version: str
    attribution: str


@dataclass(frozen=True, slots=True)
class Headword:
    text: str
    reading: str | None = None


@dataclass(frozen=True, slots=True)
class Label:
    """`kind` is one of LABEL_KINDS; `text` is the label (for gender: MASCULINE, ...)."""

    kind: str
    text: str


LABEL_KINDS = ("pos", "gender", "register", "domain", "frequency", "other")


@dataclass(frozen=True, slots=True)
class Sense:
    glosses: tuple[str, ...]
    labels: tuple[Label, ...] = ()


@dataclass(frozen=True, slots=True)
class Record:
    """One entry as a dictionary stores it, before it is ranked."""

    number: int
    common: bool
    headwords: tuple[Headword, ...]
    senses: tuple[Sense, ...]
    labels: tuple[Label, ...] = ()

    def has_reading(self, hiragana: str | None) -> bool:
        return hiragana is not None and any(
            to_hiragana(h.reading or h.text) == hiragana for h in self.headwords
        )


@dataclass(frozen=True, slots=True)
class Entry:
    """One word as one dictionary describes it. `id` is "<source id>:<number>"."""

    id: str
    source: Source
    headwords: tuple[Headword, ...]
    senses: tuple[Sense, ...]
    labels: tuple[Label, ...]

    @classmethod
    def of(cls, source: Source, record: Record) -> Entry:
        common = (Label("frequency", "common"),) if record.common else ()
        return cls(
            id=f"{source.id}:{record.number}",
            source=source,
            headwords=record.headwords,
            senses=record.senses,
            labels=common + record.labels,
        )


@dataclass(frozen=True, slots=True)
class LookupQuery:
    """`lemma` is the main key, `surface` a fallback, and `reading` only a ranking hint."""

    lemma: str
    surface: str | None = None
    reading: str | None = None


class UnsupportedLanguagePair(Exception):
    def __init__(self, source: str, gloss: str) -> None:
        super().__init__(f"No dictionary from {source!r} to {gloss!r}")
        self.source, self.gloss = source, gloss


def to_hiragana(text: str) -> str:
    """Katakana to hiragana; everything else unchanged. ァ (U+30A1) to ヶ (U+30F6) have a hiragana
    twin 0x60 code points earlier; ー and kanji are left alone. Same as the app's toHiragana()."""
    return "".join(chr(ord(c) - 0x60) if "ァ" <= c <= "ヶ" else c for c in text)
