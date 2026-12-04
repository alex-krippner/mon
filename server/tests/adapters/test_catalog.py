"""The registry of tokenizers: one per language."""

from __future__ import annotations

import pytest

from mon_server.tokenize.adapters.catalog import StaticCatalog
from tests.fakes import FakeTokenizer


def test_it_finds_a_tokenizer_by_language():
    german = FakeTokenizer("de", "a@1")
    catalog = StaticCatalog([FakeTokenizer("ja", "b@1"), german])

    assert catalog.get("de") is german
    assert catalog.get("fr") is None


def test_it_lists_every_tokenizer():
    catalog = StaticCatalog([FakeTokenizer("ja", "b@1"), FakeTokenizer("de", "a@1")])

    assert {tokenizer.id for tokenizer in catalog.all()} == {"a@1", "b@1"}


def test_an_empty_catalog_is_fine():
    catalog = StaticCatalog([])

    assert catalog.get("de") is None
    assert list(catalog.all()) == []


def test_two_tokenizers_for_one_language_are_rejected():
    with pytest.raises(ValueError, match="'de'"):
        StaticCatalog([FakeTokenizer("de"), FakeTokenizer("de")])
