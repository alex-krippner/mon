"""Access tokens as JWTs signed with HS256 (PyJWT). Only this server issues and reads them."""

from __future__ import annotations

from collections.abc import Sequence
from datetime import datetime, timedelta

import jwt

from mon_server.accounts.domain import InvalidAccessToken

ISSUER = "mon"
AUDIENCE = "mon-api"
ALGORITHM = "HS256"
MIN_SECRET_BYTES = 32


class JwtAccessTokens:
    def __init__(
        self,
        secret: str,
        previous_secrets: Sequence[str] = (),
        lifetime: timedelta = timedelta(minutes=15),
    ) -> None:
        for s in (secret, *previous_secrets):
            if len(s.encode()) < MIN_SECRET_BYTES:
                raise ValueError(f"JWT secrets must have at least {MIN_SECRET_BYTES} bytes")
        self._secret = secret
        self._accepted = (secret, *previous_secrets)
        self._lifetime = lifetime

    @property
    def lifetime_seconds(self) -> int:
        return int(self._lifetime.total_seconds())

    def issue(self, account_id: str, now: datetime) -> str:
        claims = {
            "iss": ISSUER,
            "aud": AUDIENCE,
            "sub": account_id,
            "iat": now,
            "exp": now + self._lifetime,
        }
        return jwt.encode(claims, self._secret, algorithm=ALGORITHM)

    def verify(self, token: str) -> str:
        for secret in self._accepted:
            try:
                claims = jwt.decode(
                    token,
                    secret,
                    algorithms=[ALGORITHM],
                    audience=AUDIENCE,
                    issuer=ISSUER,
                    options={"require": ["exp", "iat", "sub", "aud", "iss"]},
                )
            except jwt.InvalidSignatureError:
                continue  # Maybe signed with an older secret.
            except jwt.InvalidTokenError:
                raise InvalidAccessToken from None
            return str(claims["sub"])
        raise InvalidAccessToken
