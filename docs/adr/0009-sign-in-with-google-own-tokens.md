# 9. Sign in with Google; the server issues its own tokens

Date: 2026-12-01 · Status: Accepted

## Context

Sync needs accounts. The developer decided to start with Sign in with Google and to keep the door
open for email and password later. Clients: Android (Credential Manager), desktop (the browser,
OAuth for installed apps), later web and iOS.

## Decision

- **Clients get a Google ID token and send it once** to `POST /v1/auth/google`. The server checks
  its signature against Google's published keys (cached), the issuer, the expiry and that the
  audience is one of `MON_GOOGLE_CLIENT_IDS` (the web client id that Android's Credential Manager
  uses as server client id, and the desktop client id). The account is keyed by the identity
  `(provider "google", sub)`, never by the e-mail address.
- **The server issues its own tokens**, so the rest of the API never depends on Google:
  - an **access token**: a JWT (HS256, `MON_JWT_SECRET`, 15 minutes, `sub` = account id,
    `aud` = `mon-api`), checked without a database read;
  - a **refresh token**: 32 random bytes, stored only as a SHA-256 hash, valid 60 days, **rotated on
    every use** (`POST /v1/auth/refresh`). Tokens descend in a family; presenting a token that was
    already rotated revokes the whole family (theft detection). `POST /v1/auth/sign-out` revokes the
    family.
- **`DELETE /v1/account`** deletes the account and, by cascade, everything synced. App stores require
  it once accounts exist.
- **Ports, so other sign-ins are adapters**: `IdentityVerifier` (one per provider: Google now,
  `password` later with its own credential store), `AccountRepository`, `RefreshTokenStore`,
  `AccessTokens`. Email and password is not built.
- **Client ids and secrets are configuration**, never committed: `MON_GOOGLE_CLIENT_IDS` and
  `MON_JWT_SECRET` on the server; the Android server client id as the Gradle property
  `mon.googleServerClientId`; the desktop client id and secret as `MON_GOOGLE_DESKTOP_CLIENT_ID` and
  `MON_GOOGLE_DESKTOP_CLIENT_SECRET` (Google does not treat an installed app's secret as secret,
  but it still stays out of Git). Without them the sign-in button explains that sign-in is not set
  up.
- **A dev sign-in for local work**: `POST /v1/auth/dev {name}` is an `IdentityVerifier` for the
  provider `dev` (the identity is the name). It answers 404 unless `MON_DEV_SIGN_IN=true`, and the
  server logs a warning at start when it is on. It exists so the full stack can be tried without
  Google client ids; it is never set in a deploy.
- Clients keep the refresh token in app-private storage: on Android encrypted with a key in the
  Android Keystore, on desktop in `~/.mon/session.json` readable only by the user.

## Consequences

- Revoking an access token is not possible; it expires within 15 minutes. Signing out and account
  deletion revoke the refresh tokens at once.
- Rotating `MON_JWT_SECRET` signs everyone out of their access token (they refresh silently).
  `MON_JWT_PREVIOUS_SECRETS` keeps old access tokens valid during a rotation.
- Rate limits stay per IP; per-account limits can come later now that requests carry an account.
- Nothing personal is stored besides the Google `sub` and the e-mail address shown in the app. Logs
  never contain tokens, e-mail addresses or synced content.

## Revisit when

Email and password is added (an `IdentityVerifier` for `password`, a credential table, a reset
flow), a third-party identity broker becomes cheaper than this code, or access tokens must be
revocable.
