import random

import pytest

from mon_server.tokenize.chunking import split


def size(text: str) -> int:
    return len(text.encode())


def test_short_text_is_one_chunk():
    assert split("今日は晴れ。", 100) == ["今日は晴れ。"]
    assert split("anything", None) == ["anything"]
    assert split("", 10) == [""]


def test_splits_at_line_breaks_first():
    text = "一行目です。\n二行目です。\n三行目です。\n"
    chunks = split(text, size("一行目です。\n二行目です。\n"))
    assert chunks == ["一行目です。\n二行目です。\n", "三行目です。\n"]


def test_splits_a_long_line_at_sentence_ends():
    text = "これは文です。「次の文！」最後の文？"
    chunks = split(text, size("これは文です。"))
    assert chunks == ["これは文です。", "「次の文！」", "最後の文？"]


def test_closing_quotes_stay_with_their_sentence():
    assert split('Er sagte "Ja." Dann ging er.', 16) == ['Er sagte "Ja." ', "Dann ging er."]


def test_cuts_a_long_sentence_without_splitting_characters():
    text = "あ" * 10  # 3 bytes each
    chunks = split(text, 7)
    assert chunks == ["ああ"] * 5
    assert all(size(c) <= 7 for c in chunks)


def test_rejects_a_limit_below_one_character():
    with pytest.raises(ValueError):
        split("abcdef", 3)


@pytest.mark.parametrize("seed", range(200))
def test_chunks_always_join_back_and_fit(seed):
    rng = random.Random(seed)
    alphabet = ["a", " ", "\n", "。", "！", ".", "」", "漢", "😀", "\r\n"]
    text = "".join(rng.choice(alphabet) for _ in range(rng.randint(0, 120)))
    max_bytes = rng.randint(4, 40)
    chunks = split(text, max_bytes)
    assert "".join(chunks) == text
    assert all(size(c) <= max_bytes for c in chunks)
