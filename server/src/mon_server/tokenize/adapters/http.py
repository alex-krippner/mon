"""The driving adapter: HTTP in, TokenizeService call, HTTP out. The DTOs live here, not in the
domain, so the wire format can change without touching the use case and the other way round."""

from __future__ import annotations

import logging
from typing import Annotated

from fastapi import APIRouter, Depends, Request
from pydantic import Field

from mon_server.core.api import CamelModel, CamelRequest
from mon_server.core.health import require_ready
from mon_server.core.problems import ProblemException, problem_responses
from mon_server.tokenize.domain import Token, TokenizedText, TokenizerFailed, UnsupportedLanguage
from mon_server.tokenize.service import TokenizeService

MAX_TEXT_CHARS = 50_000

log = logging.getLogger(__name__)

router = APIRouter(prefix="/v1", tags=["tokenize"], dependencies=[Depends(require_ready)])


def tokenize_service(request: Request) -> TokenizeService:
    return request.app.state.tokenize_service


Service = Annotated[TokenizeService, Depends(tokenize_service)]


class TokenizeRequest(CamelRequest):
    language: str = Field(
        pattern=r"^[a-z]{2,3}$", examples=["ja"], description="BCP 47 language tag"
    )
    text: str = Field(
        max_length=MAX_TEXT_CHARS,
        examples=["今日は良い天気ですね。"],
        description=f"At most {MAX_TEXT_CHARS} characters; clients split longer texts at line "
        "breaks.",
    )


class TokenDto(CamelModel):
    surface: str = Field(description="The text as written. All surfaces joined are the input.")
    dictionary_form: str = Field(description="The form to look up, e.g. 食べる for 食べた")
    pronunciation: str | None = Field(
        description="Reading in katakana (Japanese); null when the language has none. "
        "An empty string or null means: show no furigana."
    )
    part_of_speech: list[str] = Field(
        description="Japanese: Sudachi's six levels. Others: [universal POS, language tag]."
    )

    @classmethod
    def of(cls, token: Token) -> TokenDto:
        return cls(
            surface=token.surface,
            dictionary_form=token.dictionary_form,
            pronunciation=token.pronunciation,
            part_of_speech=list(token.part_of_speech),
        )


class TokenizeResponse(CamelModel):
    tokenizer_id: str = Field(
        examples=["sudachipy-core@20260428"],
        description="name@version of the tokenizer; store it with the tokens",
    )
    tokens: list[TokenDto]

    @classmethod
    def of(cls, result: TokenizedText) -> TokenizeResponse:
        return cls(tokenizer_id=result.tokenizer_id, tokens=[TokenDto.of(t) for t in result.tokens])


class TokenizerDto(CamelModel):
    language: str
    id: str


class TokenizersResponse(CamelModel):
    tokenizers: list[TokenizerDto]


@router.post(
    "/tokenize",
    operation_id="tokenize",
    responses=problem_responses(400, 413, 422, 429, 500, 503),
)
def tokenize(body: TokenizeRequest, service: Service) -> TokenizeResponse:
    """Splits a text into tokens. The surfaces, joined without a separator, are the text."""
    try:
        return TokenizeResponse.of(service.tokenize(body.language, body.text))
    except UnsupportedLanguage as error:
        raise ProblemException(
            400,
            "unsupported-language",
            "Unsupported language",
            f"No tokenizer for {error.language!r}; see GET /v1/tokenizers",
        ) from None
    except TokenizerFailed as error:
        log.error("tokenizer failed", extra={"fields": {"error": str(error)}})  # Never the text.
        raise ProblemException(500, "tokenizer-failed", "Tokenizer failed") from None


@router.get("/tokenizers", operation_id="tokenizers", responses=problem_responses(429, 503))
def tokenizers(service: Service) -> TokenizersResponse:
    """The languages the server can tokenize, and the tokenizer id each answer will carry."""
    return TokenizersResponse(
        tokenizers=[
            TokenizerDto(language=info.language, id=info.tokenizer_id)
            for info in service.tokenizers()
        ]
    )
