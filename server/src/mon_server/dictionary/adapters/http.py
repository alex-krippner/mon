"""The driving adapter for lookups. The DTOs live here; the service sees plain values."""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends, Path, Query, Request
from pydantic import Field

from mon_server.core.api import CamelModel
from mon_server.core.health import require_ready
from mon_server.core.problems import ProblemException, problem_responses
from mon_server.dictionary.domain import (
    Entry,
    Headword,
    Label,
    LookupQuery,
    Sense,
    Source,
    UnsupportedLanguagePair,
)
from mon_server.dictionary.ports import DictionaryRepository
from mon_server.dictionary.service import LookupService

MAX_TERM_CHARS = 100

router = APIRouter(prefix="/v1", tags=["dictionary"], dependencies=[Depends(require_ready)])


def lookup_service(request: Request) -> LookupService:
    return request.app.state.lookup_service


Service = Annotated[LookupService, Depends(lookup_service)]
LanguageTag = Annotated[str, Query(pattern=r"^[a-z]{2,3}$", examples=["ja"])]
Term = Annotated[str, Query(min_length=1, max_length=MAX_TERM_CHARS)]


class SourceDto(CamelModel):
    id: str
    name: str
    version: str
    attribution: str = Field(description="Licence text; clients must show it with the entries")

    @classmethod
    def of(cls, source: Source) -> SourceDto:
        return cls(
            id=source.id, name=source.name, version=source.version, attribution=source.attribution
        )


class LabelDto(CamelModel):
    kind: str = Field(description="pos, gender, register, domain, frequency or other")
    text: str

    @classmethod
    def of(cls, label: Label) -> LabelDto:
        return cls(kind=label.kind, text=label.text)


class HeadwordDto(CamelModel):
    text: str
    reading: str | None

    @classmethod
    def of(cls, headword: Headword) -> HeadwordDto:
        return cls(text=headword.text, reading=headword.reading)


class SenseDto(CamelModel):
    glosses: list[str]
    labels: list[LabelDto]

    @classmethod
    def of(cls, sense: Sense) -> SenseDto:
        return cls(glosses=list(sense.glosses), labels=[LabelDto.of(x) for x in sense.labels])


class EntryDto(CamelModel):
    id: str = Field(examples=["jmdict-eng:1358280"], description="<source id>:<entry number>")
    source: SourceDto
    headwords: list[HeadwordDto]
    senses: list[SenseDto]
    labels: list[LabelDto]

    @classmethod
    def of(cls, entry: Entry) -> EntryDto:
        return cls(
            id=entry.id,
            source=SourceDto.of(entry.source),
            headwords=[HeadwordDto.of(h) for h in entry.headwords],
            senses=[SenseDto.of(s) for s in entry.senses],
            labels=[LabelDto.of(x) for x in entry.labels],
        )


class LookupResponse(CamelModel):
    entries: list[EntryDto] = Field(description="Best match first; empty when not found")


class DictionaryDto(CamelModel):
    source: SourceDto
    source_language: str
    gloss_language: str

    @classmethod
    def of(cls, dictionary: DictionaryRepository) -> DictionaryDto:
        return cls(
            source=SourceDto.of(dictionary.source),
            source_language=dictionary.source_language,
            gloss_language=dictionary.gloss_language,
        )


class DictionariesResponse(CamelModel):
    dictionaries: list[DictionaryDto]


@router.get(
    "/dictionary/{term}",
    operation_id="lookup",
    responses=problem_responses(400, 422, 429, 503),
)
def lookup(
    service: Service,
    term: Annotated[str, Path(min_length=1, max_length=MAX_TERM_CHARS)],
    source: LanguageTag,
    gloss: LanguageTag,
    surface: Term | None = None,
    reading: Term | None = None,
) -> LookupResponse:
    """Looks up a word: `term` is the dictionary form, `surface` the form in the text (tried when
    the term finds nothing), `reading` the surface's reading (ranks entries with that reading
    first; send it only when the surface is the dictionary form)."""
    try:
        entries = service.lookup(source, gloss, LookupQuery(term, surface, reading))
    except UnsupportedLanguagePair as error:
        raise ProblemException(
            400,
            "unsupported-language-pair",
            "No dictionary for this language pair",
            f"No dictionary from {error.source!r} to {error.gloss!r}; see GET /v1/dictionaries",
        ) from None
    return LookupResponse(entries=[EntryDto.of(e) for e in entries])


@router.get("/dictionaries", operation_id="dictionaries", responses=problem_responses(429, 503))
def dictionaries(service: Service) -> DictionariesResponse:
    """The dictionaries the server can look words up in, with their attribution."""
    return DictionariesResponse(dictionaries=[DictionaryDto.of(d) for d in service.dictionaries()])
