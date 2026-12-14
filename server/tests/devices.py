"""A device that syncs over HTTP the way the app does (ADR 10), for scenario tests: local records
with a dirty flag, a cursor, and the same last-write-wins rule for pulled records."""

from __future__ import annotations

import uuid
from dataclasses import dataclass, field
from typing import Any

from fastapi.testclient import TestClient

COLLECTIONS = ("readings", "savedWords", "reviewLogs")


@dataclass
class Local:
    data: dict[str, Any] | None
    updated_at: int
    deleted: bool = False
    version: int | None = None  # the server version last seen
    dirty: bool = True


@dataclass
class Device:
    client: TestClient
    access_token: str
    name: str = "device"
    device_id: str = field(default_factory=lambda: str(uuid.uuid4()))
    cursor: int = 0
    store: dict[tuple[str, str], Local] = field(default_factory=dict)
    online: bool = True

    def write(self, collection: str, id: str, data: dict[str, Any], at: int) -> None:
        old = self.store.get((collection, id))
        self.store[(collection, id)] = Local(data, at, False, old.version if old else None)

    def delete(self, collection: str, id: str, at: int) -> None:
        old = self.store[(collection, id)]
        self.store[(collection, id)] = Local(None, at, True, old.version)

    def visible(self, collection: str) -> dict[str, dict[str, Any]]:
        return {
            id: local.data
            for (c, id), local in self.store.items()
            if c == collection and not local.deleted
        }

    def sync(self) -> list[dict]:
        """Syncs until nothing is left; returns the answers."""
        assert self.online, f"{self.name} is offline"
        answers = []
        while True:
            pushed = {k: v for k, v in self.store.items() if v.dirty}
            body: dict[str, Any] = {"deviceId": self.device_id, "cursor": self.cursor}
            for collection in COLLECTIONS:
                body[collection] = [
                    {
                        "id": id,
                        "baseVersion": local.version,
                        "updatedAt": local.updated_at,
                        "deleted": local.deleted,
                        "data": local.data,
                    }
                    for (c, id), local in pushed.items()
                    if c == collection
                ]
            response = self.client.post(
                "/v1/sync", json=body, headers={"Authorization": f"Bearer {self.access_token}"}
            )
            assert response.status_code == 200, response.text
            answer = response.json()
            answers.append(answer)
            for applied in answer["applied"]:
                local = self.store[(applied["collection"], applied["id"])]
                local.version, local.dirty = applied["version"], False
            for collection in COLLECTIONS:
                for record in answer[collection]:
                    self._apply(collection, record)
            self.cursor = answer["cursor"]
            if not answer["hasMore"]:
                return answers

    def _apply(self, collection: str, record: dict) -> None:
        key = (collection, record["id"])
        local = self.store.get(key)
        remote_wins = (
            local is None
            or not local.dirty
            or (record["updatedAt"], record["deleted"]) >= (local.updated_at, local.deleted)
        )
        if remote_wins:
            self.store[key] = Local(
                record["data"], record["updatedAt"], record["deleted"], record["version"], False
            )
        else:
            local.version = record["version"]  # Seen: the next push is not a conflict.


def reading(text: str, title: str = "Title") -> dict[str, Any]:
    return {
        "title": title,
        "text": text,
        "translation": "",
        "sourceLanguage": "ja",
        "translationLanguage": "en",
        "createdAt": 1,
    }


def saved_word(reading_id: str, form: str, note: str | None = None) -> dict[str, Any]:
    return {
        "readingId": reading_id,
        "dictionaryForm": form,
        "surface": form,
        "kana": "ねこ",
        "gloss": "cat",
        "jlpt": None,
        "jmdictSeq": 1467640,
        "sentenceText": f"{form}が好き。",
        "wordStart": 0,
        "wordEnd": len(form),
        "textOffset": 0,
        "note": note,
        "savedAt": 1,
    }


def review_log(word_id: str, rating: int, at: int) -> dict[str, Any]:
    return {"wordId": word_id, "rating": rating, "reviewedAt": at, "durationMs": 1200}
