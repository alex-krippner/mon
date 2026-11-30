import pytest

from mon_server.tokenize.adapters.catalog import StaticCatalog
from mon_server.tokenize.domain import TokenizerFailed, TokenizerInfo, UnsupportedLanguage
from mon_server.tokenize.service import TokenizeService
from tests.fakes import FakeTokenizer


def test_tokenizes_with_the_languages_tokenizer():
    service = TokenizeService(StaticCatalog([FakeTokenizer("de", "fake-de@1")]))

    result = service.tokenize("de", "Das Haus")

    assert result.tokenizer_id == "fake-de@1"
    assert [t.surface for t in result.tokens] == ["Das", " ", "Haus"]


def test_unknown_language_is_unsupported():
    service = TokenizeService(StaticCatalog([FakeTokenizer("de")]))

    with pytest.raises(UnsupportedLanguage) as error:
        service.tokenize("fr", "Bonjour")
    assert error.value.language == "fr"


def test_long_text_is_tokenized_in_chunks_and_joined():
    tokenizer = FakeTokenizer("de", max_chunk_bytes=10)
    service = TokenizeService(StaticCatalog([tokenizer]))
    text = "eins zwei\ndrei vier\nfünf\n"

    result = service.tokenize("de", text)

    assert len(tokenizer.calls) > 1
    assert all(len(call.encode()) <= 10 for call in tokenizer.calls)
    assert "".join(t.surface for t in result.tokens) == text


def test_tokens_that_do_not_cover_the_text_are_a_failure():
    service = TokenizeService(StaticCatalog([FakeTokenizer("de", drop_last=True)]))

    with pytest.raises(TokenizerFailed):
        service.tokenize("de", "Das Haus")


def test_lists_tokenizers_by_language():
    service = TokenizeService(
        StaticCatalog([FakeTokenizer("ja", "b@1"), FakeTokenizer("de", "a@1")])
    )

    assert service.tokenizers() == [TokenizerInfo("de", "a@1"), TokenizerInfo("ja", "b@1")]


def test_catalog_rejects_two_tokenizers_for_one_language():
    with pytest.raises(ValueError):
        StaticCatalog([FakeTokenizer("de"), FakeTokenizer("de")])
