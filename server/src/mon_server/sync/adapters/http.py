"""The driving adapter for sync: `POST /v1/sync` (ADR 10). The DTOs define what each collection's
data looks like; the service sees plain dicts."""

from __future__ import annotations

from collections.abc import Sequence
from enum import StrEnum
from typing import Annotated, Any, Self

from fastapi import APIRouter, Depends, Request
from pydantic import BaseModel, Field, model_validator

from mon_server.core.api import CamelModel, CamelRequest
from mon_server.core.auth import AccountId, not_configured, unauthenticated
from mon_server.core.health import require_ready
from mon_server.core.problems import problem_responses
from mon_server.sync.domain import Change, Record, UnknownAccount
from mon_server.sync.service import SyncService

MAX_CHANGES = 500
# A reading comes from a text file of at most 2 MB, so it has at most this many characters.
MAX_TEXT_CHARS = 2 * 1024 * 1024
MAX_SHORT_CHARS = 1000

router = APIRouter(prefix="/v1", tags=["sync"], dependencies=[Depends(require_ready)])


def sync_service(request: Request) -> SyncService:
    service = getattr(request.app.state, "sync_service", None)
    if service is None:
        raise not_configured("Sync")
    return service


Service = Annotated[SyncService, Depends(sync_service)]
RecordId = Annotated[str, Field(pattern=r"^[A-Za-z0-9-]{1,64}$", description="A UUID")]
# int64, so generated clients use a 64-bit type: milliseconds and versions outgrow 32 bits.
Int64 = Annotated[int, Field(json_schema_extra={"format": "int64"})]
Millis = Annotated[Int64, Field(ge=0, description="Milliseconds since the epoch")]
Short = Annotated[str, Field(max_length=MAX_SHORT_CHARS)]
LanguageTag = Annotated[str, Field(pattern=r"^[a-z]{2,3}$")]


class Collection(StrEnum):
    READINGS = "readings"
    SAVED_WORDS = "savedWords"
    REVIEW_LOGS = "reviewLogs"


# The data of each collection. Fields only ever get added, with defaults (ADR 4).


class ReadingData(CamelModel):
    """A reading as text only: each device tokenizes it itself."""

    title: Short
    text: str = Field(max_length=MAX_TEXT_CHARS)
    translation: str = Field(max_length=MAX_TEXT_CHARS)
    source_language: LanguageTag
    translation_language: LanguageTag
    created_at: Millis


class SavedWordData(CamelModel):
    """A snapshot of a saved word: it shows without a dictionary."""

    reading_id: RecordId
    dictionary_form: Short
    surface: Short
    kana: Short
    gloss: Short
    jlpt: str | None = Field(default=None, pattern=r"^N[1-5]$")
    jmdict_seq: Int64 | None = None
    sentence_text: str = Field(max_length=10_000)
    word_start: int = Field(ge=0)
    word_end: int = Field(ge=0)
    text_offset: int = Field(ge=0)
    note: Short | None = None
    saved_at: Millis


class ReviewLogData(CamelModel):
    """One review of a saved word. Logs are never edited (ADR 11)."""

    word_id: RecordId
    rating: int = Field(ge=1, le=4, description="1 Again, 2 Hard, 3 Good, 4 Easy")
    reviewed_at: Millis
    duration_ms: Int64 | None = Field(default=None, ge=0)


class _Change(CamelRequest):
    id: RecordId
    base_version: Int64 | None = Field(
        ge=0, description="The record's version the device last saw; null if it never saw it"
    )
    updated_at: Millis = Field(description="When the device made the change")
    deleted: bool = False

    @model_validator(mode="after")
    def _data_unless_deleted(self) -> Self:
        if not self.deleted and getattr(self, "data", None) is None:
            raise ValueError("data is required unless deleted")
        return self


class ReadingChange(_Change):
    data: ReadingData | None = None


class SavedWordChange(_Change):
    data: SavedWordData | None = None


class ReviewLogChange(_Change):
    data: ReviewLogData | None = None


class _Record(CamelModel):
    id: str
    version: Int64 = Field(description="The record's version; send it back as baseVersion")
    updated_at: Int64
    deleted: bool
    data: Any = None


class ReadingRecord(_Record):
    data: ReadingData | None = Field(description="Null when deleted")


class SavedWordRecord(_Record):
    data: SavedWordData | None = Field(description="Null when deleted")


class ReviewLogRecord(_Record):
    data: ReviewLogData | None = Field(description="Null when deleted")


class SyncRequest(CamelRequest):
    device_id: str = Field(
        pattern=r"^[A-Za-z0-9-]{1,64}$", description="A UUID the device made once, at install"
    )
    cursor: Int64 = Field(ge=0, description="The cursor of the last answer; 0 the first time")
    readings: list[ReadingChange] = Field(default_factory=list)
    saved_words: list[SavedWordChange] = Field(default_factory=list)
    review_logs: list[ReviewLogChange] = Field(default_factory=list)

    @model_validator(mode="after")
    def _not_too_many(self) -> Self:
        if len(self.readings) + len(self.saved_words) + len(self.review_logs) > MAX_CHANGES:
            raise ValueError(f"at most {MAX_CHANGES} changes per request")
        return self


class AppliedDto(CamelModel):
    collection: Collection
    id: str
    version: Int64


class SyncResponse(CamelModel):
    cursor: Int64 = Field(description="Send it with the next sync")
    has_more: bool = Field(description="More changes wait: sync again at once")
    applied: list[AppliedDto] = Field(description="The pushed changes the server kept")
    readings: list[ReadingRecord] = Field(
        description="Changed by other devices, or the server's copy of a rejected change"
    )
    saved_words: list[SavedWordRecord]
    review_logs: list[ReviewLogRecord]


_DATA: dict[Collection, type[BaseModel]] = {
    Collection.READINGS: ReadingData,
    Collection.SAVED_WORDS: SavedWordData,
    Collection.REVIEW_LOGS: ReviewLogData,
}


def _changes(collection: Collection, changes: Sequence[_Change]) -> list[Change]:
    return [
        Change(
            collection=collection.value,
            id=c.id,
            base_version=c.base_version,
            updated_at=c.updated_at,
            deleted=c.deleted,
            data=None if c.deleted else c.data.model_dump(by_alias=True),  # type: ignore[attr-defined]
        )
        for c in changes
    ]


def _records(records: Sequence[Record], collection: Collection, dto: type[_Record]) -> list[Any]:
    data_type = _DATA[collection]
    return [
        dto(
            id=r.id,
            version=r.version,
            updated_at=r.updated_at,
            deleted=r.deleted,
            data=None if r.data is None else data_type.model_validate(r.data),
        )
        for r in records
        if r.collection == collection.value
    ]


@router.post("/sync", operation_id="sync", responses=problem_responses(401, 413, 422, 429, 503))
def sync(service: Service, account_id: AccountId, body: SyncRequest) -> SyncResponse:
    """Pushes the device's changes and pulls everyone else's since `cursor`. Keep calling while
    `hasMore` is true. Conflicts are resolved by the server (last write wins, ADR 10)."""
    changes = (
        _changes(Collection.READINGS, body.readings)
        + _changes(Collection.SAVED_WORDS, body.saved_words)
        + _changes(Collection.REVIEW_LOGS, body.review_logs)
    )
    try:
        result = service.sync(account_id, body.device_id, body.cursor, changes)
    except UnknownAccount:
        raise unauthenticated("The account no longer exists") from None
    return SyncResponse(
        cursor=result.cursor,
        has_more=result.has_more,
        applied=[
            AppliedDto(collection=a.collection, id=a.id, version=a.version) for a in result.applied
        ],
        readings=_records(result.records, Collection.READINGS, ReadingRecord),
        saved_words=_records(result.records, Collection.SAVED_WORDS, SavedWordRecord),
        review_logs=_records(result.records, Collection.REVIEW_LOGS, ReviewLogRecord),
    )
