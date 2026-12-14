# Mon server

Text analysis for every Mon client: it splits text into tokens (Japanese with SudachiPy, German with
spaCy) and looks words up in JMdict. The Android and desktop apps use it when they have no local
tokenizer pack; the web client (M3) and iOS rely on it.

Why it is built this way is in the [architecture decision records](../docs/adr/README.md):
availability, elasticity and extensibility drive the design, and the budget is $10–15 a month.

## The API

The contract is [`contract/openapi.json`](../contract/openapi.json), generated from the code. Live
docs: `/docs` on a running server. JSON is camelCase; errors are `application/problem+json`.

| Endpoint | What it does |
| --- | --- |
| `POST /v1/tokenize` `{language, text}` | `{tokenizerId, tokens: [{surface, dictionaryForm, pronunciation, partOfSpeech}]}`. The surfaces joined are the text, whitespace included. At most 50,000 characters; clients split longer texts at line breaks. |
| `GET /v1/tokenizers` | The languages it can tokenize, and the `tokenizerId` each answer carries (store it with the tokens). |
| `GET /v1/dictionary/{term}?source=ja&gloss=en&surface=&reading=` | JMdict entries, best match first, each with its source's attribution (CC BY-SA 4.0, must be shown). |
| `GET /v1/dictionaries` | The dictionaries and their language pairs. |
| `POST /v1/auth/google` `{idToken}` | Signs in with a Google ID token; `{account, accessToken, accessTokenExpiresIn, refreshToken}` (ADR 9). |
| `POST /v1/auth/dev` `{name}` | Signs in a named account without Google, for local development. 404 unless the server runs with `MON_DEV_SIGN_IN=true` (ADR 9). |
| `POST /v1/auth/refresh` `{refreshToken}` | New tokens; the refresh token is used up. Reusing an old one revokes the session. |
| `POST /v1/auth/sign-out` `{refreshToken}` | Ends the session. |
| `GET /v1/account`, `DELETE /v1/account` | The signed-in account (`Authorization: Bearer`); deleting removes everything synced to it. |
| `POST /v1/sync` | Push changes and pull other devices' changes (ADR 10, [docs/sync.md](../docs/sync.md)). Body at most 16 MB. |
| `GET /health`, `GET /ready`, `GET /metrics` | Liveness, readiness (models loaded), Prometheus metrics. |

Without `MON_DATABASE_URL` the account and sync routes answer `503 not-configured`; when Postgres
is down, `503 database-unavailable`. Tokenizing and lookups never need the database (ADR 6).
`401` means the access token is missing, expired or revoked.

Retry on `429` and `503` after `Retry-After` seconds, and on timeouts. `400` means the language
(pair) is not offered, `413` a body above 512 KB, `422` an invalid request.

## Layout: hexagonal, one package per domain

```
src/mon_server/
  main.py              composition root: the only module that knows every concrete class
  core/                HTTP plumbing, no domain: config (env), limits, health, metrics, logging
  tokenize/
    domain.py          Token, TokenizedText, errors          plain Python
    ports.py           Tokenizer, TokenizerCatalog           typing.Protocol
    service.py         TokenizeService: pick, chunk, check   plain Python
    chunking.py        splitting long texts at line and sentence ends
    adapters/          http.py (FastAPI, driving); sudachi.py, spacy.py, catalog.py (driven)
  dictionary/          the same shape: LookupService, DictionaryRepository, sqlite_jmdict.py
```

Dependencies point inward: adapters → service → ports → domain. Each library lives in exactly one
adapter (SudachiPy in `sudachi.py`, spaCy in `spacy.py`, sqlite3 in `sqlite_jmdict.py`, FastAPI and
Pydantic in the `http.py` files and `core/`). `uv run lint-imports` enforces this
([`.importlinter`](.importlinter)).

The `Tokenizer` port mirrors the app's `Tokenizer` (`core/tokenizer/.../Tokenizer.kt`): a language,
an id (`name@version`) and `tokenize(text)`. In the app, `RemoteTokenizer` implements it by calling
this server, next to `SudachiReader`, which reads the local pack.

## Adding a language

1. **An adapter** in `tokenize/adapters/`: a class with `language`, `id` (`name@version`),
   `max_chunk_bytes` and `tokenize(text) -> list[Token]`. Its tokens must cover the text: whitespace
   and line breaks are tokens too. For a spaCy language, reuse `SpacyTokenizer("<tag>", "<model>")`.
2. **One line** in `build_tokenizers()` in `main.py`.
3. **The model pin** in `pyproject.toml` (spaCy models by wheel URL, as `de_core_news_sm`), then
   `uv lock`.
4. **Samples** in `SAMPLES` of `tests/adapters/test_conformance.py`: the conformance suite then
   runs against the new tokenizer unchanged (id format, coverage, no empty token, thread safety).
5. **Fixtures:** add samples to `scripts/make_fixtures.py`, run it, and review the new
   `contract/fixtures/tokenize/*.json` by hand.
6. **The app:** the language must be a `Language` in `:core:model`, or the app skips it.

Nothing else changes: the service, the API and the app's `RemoteTokenizerProvider` pick it up from
`GET /v1/tokenizers`.

## Running it

Requires [uv](https://docs.astral.sh/uv/). From `server/`:

```shell
uv sync                                   # Python 3.12 and the dependencies
uv run python scripts/fetch_packs.py      # the packs pinned in data.lock.json (~110 MB) into data/
uv run uvicorn --factory mon_server.main:create_app --port 8080
```

`scripts/dev.sh` does the same with reload, and first fetches any pack that is missing or differs
from `data.lock.json`. `MON_HOST` and `MON_PORT` change where it listens (default `127.0.0.1:8080`).

### Local full stack

Run the server, then a client against it. The app has no server URL by default, so it uses its
installed packs only.

For accounts and sync too, start the server with a database: `scripts/dev.sh --db` runs Postgres 17
in Docker (container `mon-dev-postgres`, data in the volume `mon-dev-pgdata`, port 55432 or
`MON_DB_PORT`), applies the migrations, and sets `MON_JWT_SECRET` and `MON_DEV_SIGN_IN=true`. It
needs Docker (`brew install colima docker && colima start`). `scripts/dev.sh --reset-db` deletes
that database. With your own Postgres, set `MON_DATABASE_URL` and no container is started.

- **Desktop:** `MON_API_URL=http://localhost:8080 MON_DEV_SIGN_IN=1 ./gradlew :desktopApp:run`
- **Android emulator:**
  `./gradlew :androidApp:installDebug -Pmon.apiUrl=http://10.0.2.2:8080 -Pmon.devSignIn=true`
  (`10.0.2.2` is the emulator's name for your computer). To keep the settings, put
  `mon.apiUrl=...` in `~/.gradle/gradle.properties`.
- **Signing in:** Library → Account. With the flags above the screen offers "Sign in as this name"
  next to Google; the same name on two devices is the same account. Real Google sign-in needs
  OAuth client ids (`MON_GOOGLE_CLIENT_IDS` on the server, `-Pmon.googleServerClientId` for
  Android, `MON_GOOGLE_DESKTOP_CLIENT_ID`/`_SECRET` for the desktop); see ADR 9.
- **A phone on a USB cable:** `adb reverse tcp:8080 tcp:8080`, then
  `-Pmon.apiUrl=http://localhost:8080`. On a device, `localhost` is the device itself, so this
  works only with `adb reverse`.
- **A phone on the same network:** start the server with `MON_HOST=0.0.0.0 scripts/dev.sh`, and use
  `-Pmon.apiUrl=http://<your computer's address>:8080`. The debug build allows plain `http` only
  to `10.0.2.2` and `localhost`, so for an address add it to
  `androidApp/src/debug/res/xml/network_security_config.xml`.

`mon.apiUrl` must be a plain `http(s)` URL without quotes; the build fails with a message otherwise.

Only debug builds take the URL and allow plain `http`; a release build has neither. The pack
catalog and the pack downloads still come from GitHub, so the app needs internet for those.

Load tests (k6, a local server; not in CI): `k6 run -e BASE_URL=... loadtest/smoke.js` for
tokenizing, and `loadtest/sync.js` for sync (it uses the dev sign-in, so start the server with
`scripts/dev.sh --db`, and raise `MON_RATE_LIMIT_PER_MINUTE`: every virtual user shares one IP).

With Docker (packs baked in): `docker build -t mon-server . && docker run -p 8080:8080 mon-server`.

Checks (as CI runs them):

```shell
uv run ruff format --check . && uv run ruff check .
uv run lint-imports
uv run pytest -q                           # tests marked "data" need the fetched packs
uv run python scripts/export_openapi.py    # after changing a DTO; commit contract/openapi.json
uv run python scripts/make_fixtures.py     # after changing tokens; review and commit the diff
```

Settings are environment variables (`MON_DATA_DIR`, `MON_MAX_IN_FLIGHT`, `MON_MAX_BODY_BYTES`,
`MON_RATE_LIMIT_PER_MINUTE`, `MON_TRUSTED_PROXY_HOPS`, `MON_LOG_LEVEL`; see `core/config.py`).
Accounts and sync add `MON_DATABASE_URL` (`postgresql+psycopg://…`), `MON_DATABASE_POOL_SIZE`,
`MON_JWT_SECRET` (and `MON_JWT_PREVIOUS_SECRETS` while rotating), `MON_GOOGLE_CLIENT_IDS` (a
JSON list: the web client the Android app uses and the desktop client), `MON_ACCESS_TOKEN_MINUTES`,
`MON_REFRESH_TOKEN_DAYS` and `MON_MAX_SYNC_BODY_BYTES`. None of them is ever committed.
`MON_DEV_SIGN_IN=true` turns on the sign-in without Google (the server warns at start): local
development only, never on a deployed server.

The database: `uv run python -m mon_server.postgres.migrate` applies the Alembic migrations (the
deploy runs it before starting the new version). Tests marked `postgres` use
`MON_TEST_DATABASE_URL`, or start Postgres with Testcontainers (Docker); without either they are
skipped locally, and CI sets `MON_REQUIRE_POSTGRES=1` so they can't be skipped there.

## Data

The Sudachi dictionary and the JMdict word lists are `mon-data` packs, pinned by URL and SHA-256 in
[`data.lock.json`](data.lock.json) and baked into the image (ADR 3). The server uses the same
Sudachi file as the app, so both produce the same tokens; the app's `TokenizeContractTest` checks it
when the pack is installed. Updating a pack: copy its catalog entry into `data.lock.json`, run
`fetch_packs.py` and `make_fixtures.py`, and review the fixture diff.

SudachiPy is pinned to 0.6.x: 0.7 reads only the newer dictionary format, which the app's Sudachi
0.7.5 can't read. Both move together.

## Deploying (Hetzner)

Hosting is ADR 7: two app servers behind a Hetzner load balancer, HTTPS on a custom domain. The
image is the same everywhere; it needs no Hetzner-specific configuration.

- **Image:** build and push it (`docker build -t <registry>/mon-server:<tag> server/`), and run it on
  each app server with `docker run -d --restart unless-stopped -p 8080:8080
  -e MON_TRUSTED_PROXY_HOPS=1 <registry>/mon-server:<tag>`. The setting makes the rate limit see the
  client's address behind the load balancer, and keeps `/metrics` away from public traffic.
- **Load balancer:** health check `GET /ready` on port 8080 (the Docker `HEALTHCHECK` uses `/health`
  and only restarts a machine that failed to start); a managed certificate for `api.<domain>`.
- **Capacity:** one worker per server (`--workers 1`, tokenizing is CPU-bound) and
  `MON_MAX_IN_FLIGHT` requests at once; more get `503` + `Retry-After`. Scale by adding servers.
- **Smoke test** against the deployed URL (not run in CI, it costs machine time):
  `k6 run -e BASE_URL=https://api.<domain> loadtest/smoke.js`.

Privacy: request bodies and looked-up words are never logged or stored; logs name the route
template only.
