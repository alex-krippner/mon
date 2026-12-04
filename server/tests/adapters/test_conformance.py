"""Every registered tokenizer must pass this suite. A new language adds itself to SAMPLES and the
suite runs against it unchanged; that is the plug-in contract."""

from __future__ import annotations

import re
from concurrent.futures import ThreadPoolExecutor

import pytest

from mon_server.core.packs import installed_pack
from mon_server.tokenize.adapters.spacy import SpacyTokenizer
from mon_server.tokenize.adapters.sudachi import SudachiTokenizer
from mon_server.tokenize.ports import Tokenizer

pytestmark = pytest.mark.data

ID = re.compile(r"^[a-z0-9_.-]+@[\w.-]+$")

SAMPLES = {
    "ja": [
        "今日は良い天気ですね。",
        "猫が  二匹\n\nいる。\r\n「本当？」と彼は言った。",
        "ＡＢＣと123、ｶﾀｶﾅも。",
        " 先頭と末尾に空白 ",
    ],
    "de": [
        "Die Häuser standen am Fluss.",
        "Er sagte:  „Ja!“\n\nDann ging er.\r\n",
        " Leerzeichen am Anfang und Ende ",
        "Straße, STRASSE und 3,5 km.",
    ],
}


@pytest.fixture(scope="session")
def tokenizers(settings) -> list[Tokenizer]:
    """The real tokenizers, loaded once. main.py builds the same list (part 4)."""
    sudachi = installed_pack(settings.data_dir, "sudachi-core")
    return [
        SudachiTokenizer(sudachi.file, sudachi.version),
        SpacyTokenizer("de", "de_core_news_sm"),
    ]


def test_every_language_has_samples(tokenizers):
    assert {tokenizer.language for tokenizer in tokenizers} <= SAMPLES.keys()


@pytest.fixture(params=sorted(SAMPLES))
def tokenizer(request, tokenizers) -> Tokenizer:
    found = [t for t in tokenizers if t.language == request.param]
    if not found:
        pytest.skip(f"no tokenizer registered for {request.param}")
    return found[0]


def test_id_is_name_at_version(tokenizer):
    assert ID.match(tokenizer.id), tokenizer.id


def test_tokens_cover_the_text(tokenizer):
    for text in SAMPLES[tokenizer.language]:
        tokens = tokenizer.tokenize(text)

        assert "".join(token.surface for token in tokens) == text


def test_no_empty_token_and_a_part_of_speech(tokenizer):
    for text in SAMPLES[tokenizer.language]:
        for token in tokenizer.tokenize(text):
            assert token.surface
            assert token.dictionary_form
            assert token.part_of_speech
            assert all(token.part_of_speech)


def test_empty_text_has_no_tokens(tokenizer):
    assert tokenizer.tokenize("") == []


def test_accepts_its_largest_chunk(tokenizer):
    if tokenizer.max_chunk_bytes is None:
        pytest.skip("no limit")
    unit = "これは文です。" if tokenizer.language == "ja" else "Das ist ein Satz. "
    text = unit * (tokenizer.max_chunk_bytes // len(unit.encode()))
    assert len(text.encode()) <= tokenizer.max_chunk_bytes

    tokens = tokenizer.tokenize(text)

    assert "".join(token.surface for token in tokens) == text


def test_safe_from_several_threads(tokenizer):
    text = SAMPLES[tokenizer.language][0]
    expected = tokenizer.tokenize(text)

    with ThreadPoolExecutor(8) as pool:
        results = list(pool.map(lambda _: tokenizer.tokenize(text), range(32)))

    assert all(result == expected for result in results)
