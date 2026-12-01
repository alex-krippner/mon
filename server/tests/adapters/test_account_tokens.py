"""The token adapters against PyJWT: our access tokens, and Google ID tokens signed with a key
made here (no network)."""

from __future__ import annotations

from datetime import UTC, datetime, timedelta

import jwt
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa

from mon_server.accounts.adapters.google import GoogleIdTokenVerifier
from mon_server.accounts.adapters.tokens import JwtAccessTokens
from mon_server.accounts.domain import InvalidAccessToken, InvalidCredential, ProviderUnavailable

SECRET = "a" * 32
OTHER = "b" * 32
CLIENT_ID = "123-app.apps.googleusercontent.com"


def now() -> datetime:
    return datetime.now(UTC)


class TestAccessTokens:
    def test_round_trip(self):
        tokens = JwtAccessTokens(SECRET)

        assert tokens.verify(tokens.issue("account-1", now())) == "account-1"

    def test_expired_token_is_refused(self):
        tokens = JwtAccessTokens(SECRET, lifetime=timedelta(minutes=15))
        token = tokens.issue("account-1", now() - timedelta(minutes=16))

        with pytest.raises(InvalidAccessToken):
            tokens.verify(token)

    def test_token_of_another_secret_is_refused(self):
        token = JwtAccessTokens(OTHER).issue("account-1", now())

        with pytest.raises(InvalidAccessToken):
            JwtAccessTokens(SECRET).verify(token)

    def test_previous_secret_is_accepted_during_a_rotation(self):
        token = JwtAccessTokens(OTHER).issue("account-1", now())

        assert JwtAccessTokens(SECRET, previous_secrets=[OTHER]).verify(token) == "account-1"

    def test_unsigned_token_is_refused(self):
        token = jwt.encode(
            {"sub": "x", "aud": "mon-api", "iss": "mon", "iat": now(), "exp": now()},
            key=None,
            algorithm="none",
        )

        with pytest.raises(InvalidAccessToken):
            JwtAccessTokens(SECRET).verify(token)

    def test_short_secret_is_rejected_at_start(self):
        with pytest.raises(ValueError):
            JwtAccessTokens("short")


@pytest.fixture(scope="module")
def google_key():
    return rsa.generate_private_key(public_exponent=65537, key_size=2048)


def google_token(key, **overrides) -> str:
    claims = {
        "iss": "https://accounts.google.com",
        "aud": CLIENT_ID,
        "sub": "1234567890",
        "email": "learner@example.com",
        "email_verified": True,
        "iat": now(),
        "exp": now() + timedelta(hours=1),
    }
    claims.update(overrides)
    return jwt.encode(claims, key, algorithm="RS256")


def verifier(key) -> GoogleIdTokenVerifier:
    return GoogleIdTokenVerifier([CLIENT_ID], signing_key=lambda _: key.public_key())


class TestGoogleIdTokens:
    def test_valid_token(self, google_key):
        identity = verifier(google_key).verify(google_token(google_key))

        assert (identity.provider, identity.subject) == ("google", "1234567890")
        assert identity.email == "learner@example.com"

    def test_unverified_email_is_not_kept(self, google_key):
        identity = verifier(google_key).verify(google_token(google_key, email_verified=False))

        assert identity.email is None

    @pytest.mark.parametrize(
        "claims",
        [
            {"aud": "someone-elses-app.apps.googleusercontent.com"},
            {"iss": "https://evil.example.com"},
            {"exp": now() - timedelta(hours=1)},
        ],
        ids=["wrong audience", "wrong issuer", "expired"],
    )
    def test_invalid_claims_are_refused(self, google_key, claims):
        with pytest.raises(InvalidCredential):
            verifier(google_key).verify(google_token(google_key, **claims))

    def test_token_signed_by_another_key_is_refused(self, google_key):
        forger = rsa.generate_private_key(public_exponent=65537, key_size=2048)

        with pytest.raises(InvalidCredential):
            verifier(google_key).verify(google_token(forger))

    def test_garbage_is_refused(self, google_key):
        with pytest.raises(InvalidCredential):
            verifier(google_key).verify("not.a.jwt")

    def test_keys_that_can_not_be_fetched_mean_try_again(self):
        def unreachable(_):
            raise jwt.PyJWKClientConnectionError("offline")

        with pytest.raises(ProviderUnavailable):
            GoogleIdTokenVerifier([CLIENT_ID], signing_key=unreachable).verify("x.y.z")
