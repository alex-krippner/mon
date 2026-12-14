"""The development sign-in: the name is the identity."""

from __future__ import annotations

import pytest

from mon_server.accounts.adapters.dev import DevIdentityVerifier
from mon_server.accounts.domain import InvalidCredential, VerifiedIdentity


def test_the_name_is_the_subject_in_lower_case():
    identity = DevIdentityVerifier().verify("  Alex.K  ")

    assert identity == VerifiedIdentity("dev", "alex.k", None)


@pytest.mark.parametrize("name", ["", " ", "a b", "../x", "-a", "a" * 65, "é"])
def test_other_names_are_invalid(name):
    with pytest.raises(InvalidCredential):
        DevIdentityVerifier().verify(name)
