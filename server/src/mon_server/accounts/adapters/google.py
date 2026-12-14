"""Verifies Google ID tokens (PyJWT): Google's signature, issuer, expiry, and an audience that is
one of our OAuth client ids. Google's keys are fetched from its JWKS endpoint and cached."""

from __future__ import annotations

from collections.abc import Callable, Sequence
from typing import Any

import jwt

from mon_server.accounts.domain import InvalidCredential, ProviderUnavailable, VerifiedIdentity

JWKS_URL = "https://www.googleapis.com/oauth2/v3/certs"
ISSUERS = ("accounts.google.com", "https://accounts.google.com")
LEEWAY_SECONDS = 60


class GoogleIdTokenVerifier:
    provider = "google"

    def __init__(
        self,
        client_ids: Sequence[str],
        signing_key: Callable[[str], Any] | None = None,
    ) -> None:
        """`signing_key(token)` returns the key for a token; tests pass their own."""
        if not client_ids:
            raise ValueError("At least one Google client id is needed")
        self._client_ids = list(client_ids)
        if signing_key is None:
            client = jwt.PyJWKClient(JWKS_URL, cache_keys=True, lifespan=3600, timeout=5)

            def signing_key(token: str) -> Any:
                return client.get_signing_key_from_jwt(token).key

        self._signing_key = signing_key

    def verify(self, credential: str) -> VerifiedIdentity:
        try:
            key = self._signing_key(credential)
        except jwt.PyJWKClientConnectionError as error:
            raise ProviderUnavailable("Google's keys could not be fetched") from error
        except (jwt.PyJWKClientError, jwt.InvalidTokenError):
            raise InvalidCredential from None
        try:
            claims = jwt.decode(
                credential,
                key,
                algorithms=["RS256"],
                audience=self._client_ids,
                issuer=ISSUERS,
                leeway=LEEWAY_SECONDS,
                options={"require": ["exp", "iat", "iss", "aud", "sub"]},
            )
        except jwt.InvalidTokenError:
            raise InvalidCredential from None
        email = claims.get("email") if claims.get("email_verified") is True else None
        return VerifiedIdentity(provider=self.provider, subject=str(claims["sub"]), email=email)
