"""How a jmdict-sqlite file normalized its lookup keys. Must do exactly what the app's
`KeyNormalization` (LookupKeys.kt) does: the file names the rule, the reader applies it to queries.

Never change what an existing value does; a new rule is a new value.
"""

from __future__ import annotations

import unicodedata
from collections.abc import Callable

KEY_NORMALIZATION = "keyNormalization"


def _none(text: str) -> str:
    return text


def _nfc_lower(text: str) -> str:
    # Like Java's Normalizer NFC + lowercase(Locale.ROOT). Not case folding: "STRASSE" does not
    # find "Straße".
    return unicodedata.normalize("NFC", text).lower()


# The meta row's value (None: no row) to the rule.
_RULES: dict[str | None, Callable[[str], str]] = {None: _none, "nfc-lower": _nfc_lower}


def rule_for(meta_value: str | None) -> Callable[[str], str]:
    """The rule for a `keyNormalization` meta value; ValueError for a rule this server doesn't
    know (a newer pack), so it fails at startup instead of answering wrongly."""
    try:
        return _RULES[meta_value]
    except KeyError:
        raise ValueError(f"Unknown key normalization {meta_value!r}") from None
