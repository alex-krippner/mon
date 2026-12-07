# Milestone 2: accounts and offline-first sync

The plan and the architecture pass behind it. Decisions are in ADRs 6–11; the protocol is
described with a sequence diagram in [sync.md](sync.md).

## Goal

Words saved offline on one device appear on a second device after it reconnects. Readings, saved
words and review history sync through an account; review uses FSRS.

Done when: integration tests run against real Postgres (Testcontainers); a two-device test shows
words saved offline arriving on the other device; conflict tests cover the same word edited on two
devices and a delete racing an edit; the sync design is written up with a sequence diagram.

## Drivers

- **Data of a learner must not get lost.** Saved words and reviews are months of work.
- **Offline first.** The app is used on trains and planes; nothing waits for the network.
- **Several devices per person** (phone and desktop today, web and iOS later).
- **Budget** about €21 a month (developer's decision), one developer.
- **Privacy:** the server stores what is needed to sync and logs none of it.

## Characteristics

The M1 server keeps availability, elasticity and extensibility (ADR 1). Sync adds a part with a
different profile:

| Part | Top characteristics | Where they live |
| --- | --- | --- |
| Tokenize, dictionary | availability, elasticity, extensibility | stateless instances |
| Accounts, sync | durability, consistency (convergence), security | Postgres, the protocol |
| App | offline operation, data integrity | Room as the source of truth |

ADR 6 keeps both server parts in one deployable but separates their failure domains: a database
outage stops sync and sign-in, never tokenizing.

## Fitness functions

| Characteristic | Check | Where |
| --- | --- | --- |
| Modularity (hexagonal, independent domains) | `uv run lint-imports`: domain cores import no framework; `accounts` ⟂ `sync` ⟂ `tokenize` ⟂ `dictionary`; SQLAlchemy only in adapters and `postgres` | CI, server job |
| Failure isolation | database unreachable: `/ready` 200, tokenizing works, sync 503 | `tests/api/test_failure_domains.py` |
| Durability, consistency | repositories, migrations and two-device scenarios against real Postgres | `tests/postgres/`, Testcontainers, required in CI |
| Convergence | conflict tests: same word on two devices, delete vs edit, stale push, pagination | `tests/unit/test_sync_service.py`, `tests/postgres/test_sync_scenarios.py`, `:core:sync` tests |
| Interoperability | `contract/openapi.json` matches the code | CI drift check |
| Schema integrity | `alembic upgrade head` builds exactly the SQLAlchemy metadata | `tests/postgres/test_migrations.py` |
| Security | expired, forged, wrong-audience and replayed tokens are refused; refresh reuse revokes the family | `tests/unit/test_account_service.py`, `tests/adapters/test_tokens.py` |
| Privacy | no request body, token or e-mail in logs | `tests/api/test_logging_privacy.py` |

## Phases

Each phase is one commit and leaves everything green: server
`ruff format --check && ruff check && lint-imports && pytest`, app
`spotlessCheck jvmTest :tools:pack-converter:test :androidApp:assembleDebug`.

0. **Architecture pass** (this document, ADRs 6–11).
1. **Server: Postgres and accounts.** `postgres/` (engine, schema, Alembic), Testcontainers
   fixtures, `accounts/` (Google verifier, JWT access tokens, rotating refresh tokens, account
   deletion), the `core/auth.py` hook, the failure-domain behaviour, CI with Postgres.
2. **Server: sync.** `sync/` (domain rules, service, Postgres repository, `POST /v1/sync`), the
   collections `readings`, `savedWords`, `reviewLogs`, conflict and two-device tests, the contract.
3. **Hosting as code.** Deferred to the first deploy (the database server, its volume and backups
   join ADR 7's setup then). M2 runs locally: `server/scripts/dev.sh --db` starts Postgres in Docker.
4. **App: local schema.** `updatedAt`, `deletedAt`, `dirty`, `syncVersion` on readings and saved
   words; `review_log`, `review_card`, `sync_state`; soft deletes in the repositories; derived
   saved word ids; queries hide tombstones and orphans.
5. **App: accounts and sync engine.** `MonApi` auth and sync calls, `:core:account` (session,
   token refresh, token storage, Google sign-in on Android and desktop), `:core:sync` (engine,
   scheduler with backoff, WorkManager, desktop loop), the two-device test.
6. **App: review and account screens.** FSRS in `:core:domain`, `:feature:review`,
   `:feature:account`, navigation.
7. **Docs.** `docs/sync.md`, `server/README.md`, `docs/architecture.md`, `AGENTS.md`.

## Local development without Google

`MON_DEV_SIGN_IN=true` on the server enables `POST /v1/auth/dev {name}`, which signs in a named
dev account without Google client ids (ADR 9). The apps show a dev sign-in button only when
`mon.devSignIn` is set. A release server never sets it.

## Out of scope

Email and password sign-in (the port exists), tombstone garbage collection, per-user FSRS
parameters, real-time sync, the web client.
