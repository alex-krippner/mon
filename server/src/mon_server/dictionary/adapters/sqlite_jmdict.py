"""The `jmdict-sqlite` pack format (core/dictionary/.../jmdict/JmdictSchema.kt), read-only.
The only module that imports sqlite3."""

from __future__ import annotations

import json
import sqlite3
import threading
from pathlib import Path

from mon_server.dictionary.adapters.normalization import KEY_NORMALIZATION, rule_for
from mon_server.dictionary.domain import LABEL_KINDS, Headword, Label, Record, Sense, Source

FORMAT = "jmdict-sqlite"
SCHEMA = "1"
_FIND = (
    "SELECT e.id, e.common, e.payload FROM lookup_key k JOIN entry e ON e.id = k.entry_id "
    "WHERE k.key = ?"
)


class SqliteJmdictRepository:
    """Implements `DictionaryRepository` on one pack file.

    The file never changes inside the image, so it is opened immutable (no locks, no journal), with
    one connection per thread because sqlite3 connections must stay in their thread.
    """

    def __init__(
        self, file: Path, source: Source, source_language: str, gloss_language: str
    ) -> None:
        self.source = source
        self.source_language = source_language
        self.gloss_language = gloss_language
        self._uri = f"{file.resolve().as_uri()}?mode=ro&immutable=1"
        self._local = threading.local()
        # Read at construction, so a wrong file fails at startup and not on the first lookup.
        meta = dict(self._connection().execute("SELECT key, value FROM meta").fetchall())
        if meta.get("format") != FORMAT or meta.get("schema") != SCHEMA:
            raise ValueError(f"{file}: not a {FORMAT} v{SCHEMA} file")
        self._normalize = rule_for(meta.get(KEY_NORMALIZATION))

    def lookup_key(self, text: str) -> str:
        return self._normalize(text)

    def find(self, key: str) -> list[Record]:
        rows = self._connection().execute(_FIND, (self._normalize(key),)).fetchall()
        return [_record(number, common, payload) for number, common, payload in rows]

    def _connection(self) -> sqlite3.Connection:
        connection = getattr(self._local, "connection", None)
        if connection is None:
            connection = sqlite3.connect(self._uri, uri=True)
            self._local.connection = connection
        return connection


def _record(number: int, common: int, payload: str) -> Record:
    data = json.loads(payload)
    return Record(
        number=number,
        common=common == 1,
        headwords=tuple(Headword(h["text"], h.get("reading")) for h in data["headwords"]),
        senses=tuple(
            Sense(tuple(s["glosses"]), _labels(s.get("labels", []))) for s in data["senses"]
        ),
        labels=_labels(data.get("labels", [])),
    )


def _labels(items: list[dict]) -> tuple[Label, ...]:
    # An unknown kind becomes "other", as in the app, so a newer pack still reads.
    return tuple(
        Label(i["kind"] if i["kind"] in LABEL_KINDS else "other", i["text"]) for i in items
    )
