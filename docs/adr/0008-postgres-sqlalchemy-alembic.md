# 8. Postgres through SQLAlchemy Core, schema by Alembic, tested with Testcontainers

Date: 2026-12-01 · Status: Accepted

## Context

Accounts, refresh tokens and synced records need a durable, transactional store that several
instances share. The developer chose Postgres with SQLAlchemy and Alembic. Within that, the
choices are ORM or Core, sync or async, and how to store records whose shape belongs to the
clients (a reading, a saved word, a review).

## Decision

- **SQLAlchemy 2 Core** (tables and SQL expressions), not the ORM. The adapters map rows to the
  domain's frozen dataclasses themselves; there is no identity map or lazy loading to leak into
  the services. `psycopg` 3 is the driver.
- **Synchronous engine** with a small pool (`MON_DATABASE_POOL_SIZE`, default 5). Routes are plain
  `def`, run in FastAPI's thread pool like the tokenizer routes; the in-flight limit bounds the
  threads.
- **One schema module** (`mon_server/postgres/schema.py`) holds every table, because Alembic needs
  one `MetaData`. It knows no domain types. Each domain's Postgres adapter
  (`accounts/adapters/postgres.py`, `sync/adapters/postgres.py`) uses only its own tables.
- **Synced records are rows with a JSON payload**: `sync_record(account_id, collection, id,
  version, updated_at, deleted, device_id, size_bytes, data jsonb)`. The server checks the shape
  of each collection at the HTTP edge (Pydantic DTOs in the contract) and otherwise treats the
  payload as opaque. A new synced collection is a new DTO, not a migration.
- **Migrations are Alembic revisions** in `mon_server/postgres/migrations/`, run by the deploy
  (`alembic upgrade head`), never by the app at start (two instances would race). Revisions are
  expand/contract: a deploy never needs the old and new code to disagree about a column.
- **Tests run against real Postgres** with Testcontainers (`postgres:17-alpine`), or against
  `MON_TEST_DATABASE_URL` when set. Service tests use hand-written in-memory fakes of the ports.

## Consequences

- The server can't query inside payloads efficiently (no "all words due today" on the server). It
  doesn't need to: the clients own the queries (ADR 10, ADR 11).
- Validation is in one place (the DTOs), and the payload stored is the validated DTO, camelCase, as
  the contract defines it.
- Docker is needed to run the Postgres tests locally; without it they are skipped with a reason. CI
  requires them.

## Revisit when

The server needs to read inside records (server-side search, shared decks): give that collection
its own typed table. Or request concurrency grows past the thread pool: move to the async engine.
