"""The tokenize use cases, against a fake catalog: no NLP library, no HTTP."""

from __future__ import annotations

import pytest

from mon_server.tokenize.domain import (
    Token,
    TokenizerFailed,
    TokenizerInfo,
    UnsupportedLanguage,
    covers,
)
from mon_server.tokenize.service import TokenizeService
from tests.fakes import FakeCatalog, FakeTokenizer


def test_it_tokenizes_with_the_languages_tokenizer():
    service = TokenizeService(FakeCatalog([FakeTokenizer("de", "fake-de@1")]))

    result = service.tokenize("de", "Das Haus")

    assert result.tokenizer_id == "fake-de@1"
    assert [token.surface for token in result.tokens] == ["Das", " ", "Haus"]


def test_an_unknown_language_is_unsupported():
    service = TokenizeService(FakeCatalog([FakeTokenizer("de")]))

    with pytest.raises(UnsupportedLanguage) as error:
        service.tokenize("fr", "Bonjour")

    assert error.value.language == "fr"
    assert "fr" in str(error.value)


def test_a_long_text_is_tokenized_in_chunks_and_joined():
    tokenizer = FakeTokenizer("de", max_chunk_bytes=10)
    service = TokenizeService(FakeCatalog([tokenizer]))
    text = "eins zwei\ndrei vier\nfünf\n"

    result = service.tokenize("de", text)

    assert len(tokenizer.calls) > 1
    assert all(len(call.encode()) <= 10 for call in tokenizer.calls)
    assert "".join(token.surface for token in result.tokens) == text


def test_a_tokenizer_without_a_limit_gets_the_whole_text_in_one_call():
    tokenizer = FakeTokenizer("de", max_chunk_bytes=None)
    service = TokenizeService(FakeCatalog([tokenizer]))
    text = "eins zwei\ndrei vier\nfünf\n" * 50

    service.tokenize("de", text)

    assert tokenizer.calls == [text]


def test_an_empty_text_has_no_tokens():
    service = TokenizeService(FakeCatalog([FakeTokenizer("de")]))

    result = service.tokenize("de", "")

    assert result.tokens == []


def test_tokens_that_do_not_cover_the_text_are_a_failure():
    service = TokenizeService(FakeCatalog([FakeTokenizer("de", "broken@1", drop_last=True)]))

    with pytest.raises(TokenizerFailed, match=r"broken@1"):
        service.tokenize("de", "Das Haus")


def test_it_lists_the_tokenizers_by_language():
    service = TokenizeService(FakeCatalog([FakeTokenizer("ja", "b@1"), FakeTokenizer("de", "a@1")]))

    assert service.tokenizers() == [TokenizerInfo("de", "a@1"), TokenizerInfo("ja", "b@1")]


def test_covers_is_true_only_when_the_surfaces_join_to_the_text():
    tokens = [Token("Das", "das", None, ("X",)), Token(" ", " ", None, ("SPACE",))]

    assert covers(tokens, "Das ")
    assert not covers(tokens, "Das")
    assert not covers([], "Das")
    assert covers([], "")


def test_an_error_of_the_tokenizer_is_a_failure_that_does_not_quote_the_text():
    text = "ひみつの言葉"
    tokenizer = FakeTokenizer("de", "fake-de@1", raises=RuntimeError(f"cannot read {text}"))
    service = TokenizeService(FakeCatalog([tokenizer]))

    with pytest.raises(TokenizerFailed) as error:
        service.tokenize("de", text)

    assert str(error.value) == "fake-de@1: RuntimeError"
    assert text not in str(error.value)
