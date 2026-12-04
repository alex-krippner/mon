"""Any language with a spaCy pipeline (German in M1). The only module that imports spacy."""

from __future__ import annotations

import threading

import spacy

from mon_server.tokenize.domain import Token

# Components the tokens need: tok2vec, tagger, morphologizer, lemmatizer, attribute_ruler.
_UNUSED = ["parser", "ner", "senter"]
# German pipelines give punctuation the lemma "--"; the surface is the better dictionary form.
_NO_LEMMA = {"PUNCT", "SPACE", "SYM", "X"}
_SPACE_POS = ("SPACE", "_SP")


class SpacyTokenizer:
    """Implements the `Tokenizer` port with a spaCy pipeline. spaCy has no readings, so
    `pronunciation` is None. Part of speech is `[universal POS, language-specific tag]`."""

    max_chunk_bytes = 100_000

    def __init__(self, language: str, model: str) -> None:
        self._nlp = spacy.load(model, exclude=_UNUSED)
        meta = self._nlp.meta
        if meta["lang"] != language:
            raise ValueError(f"{model} is a {meta['lang']!r} pipeline, not {language!r}")
        self.language = language
        self.id = f"spacy-{meta['lang']}_{meta['name']}@{meta['version']}"
        # spaCy does not promise that one pipeline may run in several threads at once.
        self._lock = threading.Lock()

    def tokenize(self, text: str) -> list[Token]:
        with self._lock:
            doc = self._nlp(text)
        tokens: list[Token] = []
        for t in doc:
            lemma = t.text if t.pos_ in _NO_LEMMA or not t.lemma_ else t.lemma_
            tokens.append(Token(t.text, lemma, None, (t.pos_, t.tag_)))
            # The space after a token is not a token in spaCy; clients need it to draw the text.
            if t.whitespace_:
                tokens.append(Token(t.whitespace_, t.whitespace_, None, _SPACE_POS))
        return tokens
