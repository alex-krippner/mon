"""A sign-in without Google for local development (ADR 9): the credential is a name, and the name
is the identity. It is registered only when MON_DEV_SIGN_IN is set, which a deployed server never
does."""

from __future__ import annotations

import re

from mon_server.accounts.domain import InvalidCredential, VerifiedIdentity

NAME = re.compile(r"[a-z0-9][a-z0-9._-]{0,63}")


class DevIdentityVerifier:
    provider = "dev"

    def verify(self, credential: str) -> VerifiedIdentity:
        name = credential.strip().lower()
        if NAME.fullmatch(name) is None:
            raise InvalidCredential
        return VerifiedIdentity(provider=self.provider, subject=name, email=None)
