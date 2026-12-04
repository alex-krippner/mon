"""Builds tiny jmdict-sqlite files, the way the app's JmdictWriter does."""

from __future__ import annotations

import json
import sqlite3
import unicodedata
from pathlib import Path

from mon_server.dictionary.domain import Source

SOURCE = Source("jmdict-eng", "JMdict (English)", "2026-11-09", "CC BY-SA 4.0, EDRDG")


def entry(number, *headwords, glosses=("gloss",), common=False, labels=(), sense_labels=()):
    """headwords: "text" or ("text", "reading")."""
    return {
        "id": number,
        "common": common,
        "headwords": [
            {"text": h} if isinstance(h, str) else {"text": h[0], "reading": h[1]}
            for h in headwords
        ],
        "senses": [{"glosses": list(glosses), "labels": [dict(x) for x in sense_labels]}],
        "labels": [dict(x) for x in labels],
    }


def write_jmdict(path: Path, entries, key_normalization: str | None = None, fmt="jmdict-sqlite"):
    def normalize(key):
        return unicodedata.normalize("NFC", key).lower() if key_normalization else key

    db = sqlite3.connect(path)
    db.executescript(
        """
        CREATE TABLE meta(key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL);
        CREATE TABLE entry(id INTEGER PRIMARY KEY NOT NULL, common INTEGER NOT NULL,
                           payload TEXT NOT NULL);
        CREATE TABLE lookup_key(key TEXT NOT NULL, entry_id INTEGER NOT NULL);
        CREATE INDEX lookup_key_key ON lookup_key(key);
        """
    )
    db.execute("INSERT INTO meta VALUES ('format', ?)", (fmt,))
    db.execute("INSERT INTO meta VALUES ('schema', '1')")
    if key_normalization:
        db.execute("INSERT INTO meta VALUES ('keyNormalization', ?)", (key_normalization,))
    for e in entries:
        payload = {k: e[k] for k in ("headwords", "senses", "labels")}
        db.execute(
            "INSERT INTO entry VALUES (?, ?, ?)",
            (e["id"], 1 if e["common"] else 0, json.dumps(payload, ensure_ascii=False)),
        )
        keys = {normalize(k) for h in e["headwords"] for k in (h["text"], h.get("reading")) if k}
        for key in keys:
            db.execute("INSERT INTO lookup_key VALUES (?, ?)", (key, e["id"]))
    db.commit()
    db.close()
    return path
