"""The tokenize use cases. Knows the ports, never a library or HTTP."""

from __future__ import annotations

from mon_server.tokenize import chunking
from mon_server.tokenize.domain import (
    TokenizedText,
    TokenizerFailed,
    TokenizerInfo,
    UnsupportedLanguage,
    covers,
)
from mon_server.tokenize.ports import TokenizerCatalog


class TokenizeService:
    def __init__(self, catalog: TokenizerCatalog) -> None:
        self._catalog = catalog

    def tokenize(self, language: str, text: str) -> TokenizedText:
        """Tokenizes `text` with the language's tokenizer, in chunks it accepts.

        Raises UnsupportedLanguage when no tokenizer is registered, and TokenizerFailed when the
        tokenizer raises or its tokens do not cover the text (a bug in the adapter, never the
        client's fault).
        """
        tokenizer = self._catalog.get(language)
        if tokenizer is None:
            raise UnsupportedLanguage(language)
        try:
            tokens = [
                token
                for chunk in chunking.split(text, tokenizer.max_chunk_bytes)
                for token in tokenizer.tokenize(chunk)
            ]
        except Exception as error:
            # A library error is the adapter's failure, never the client's. Only the type goes in
            # the message: a library may quote the text it choked on, and the text is private.
            raise TokenizerFailed(f"{tokenizer.id}: {type(error).__name__}") from error
        if not covers(tokens, text):
            raise TokenizerFailed(f"{tokenizer.id}: the tokens do not cover the text")
        return TokenizedText(tokenizer.id, tokens)

    def tokenizers(self) -> list[TokenizerInfo]:
        return sorted(
            (TokenizerInfo(t.language, t.id) for t in self._catalog.all()),
            key=lambda info: info.language,
        )
