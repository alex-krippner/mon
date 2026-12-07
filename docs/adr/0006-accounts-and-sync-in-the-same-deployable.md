# 6. Accounts and sync stay in the same deployable, with their own failure domain

Date: 2026-12-01 · Status: Accepted

## Context

Milestone 2 adds accounts and offline-first sync. ADR 1 and ADR 2 asked whether that part should
become its own quantum: tokenizing is stateless, read-only and CPU-bound, while sync needs
**durability** (a saved word must never be lost once the server accepted it) and **consistency**
(every device converges to the same state). Those characteristics live in the database, not in
the processes that talk to it.

Options considered:

1. **A second service** (`mon-sync`) with its own image, instances and deploys. Clean separation,
   but it doubles the always-on instances (two more machines: over budget, ADR 7), the deploy
   pipeline and the monitoring, for a load of a few requests per user per hour.
2. **The same deployable, split by domain** (ADR 2's style): `accounts/` and `sync/` packages next
   to `tokenize/` and `dictionary/`, hexagonal inside, Postgres as a driven adapter.

## Decision

Option 2. The server stays one image and one fleet of identical, stateless instances; the state
moves to Postgres. What keeps the two profiles apart is a **separate failure domain inside the
process**:

- `/health` and `/ready` do not look at Postgres. A database outage takes sync and sign-in down
  (`503 database-unavailable` + `Retry-After`) but never tokenizing or lookups, and the load balancer
  keeps every instance in rotation.
- The engine connects lazily: an instance starts and gets ready without a database.
- Without `MON_DATABASE_URL` (local development, the CI image check) the account and sync routes
  answer `503 not-configured` and everything else works as in M1.
- The domains stay independent: `tokenize` and `dictionary` import neither SQLAlchemy nor the
  `postgres` package, `sync` does not import `accounts` (it sees an account id, resolved by a
  hook in `core/auth.py` that `main.py` wires). `import-linter` enforces all of it.

Characteristics of the new part, in order: **durability**, **consistency** (convergence),
**security** (accounts, tokens), then availability. Elasticity is unchanged: instances are still
stateless and interchangeable.

## Fitness functions

- `import-linter` contracts: domain cores use no framework or library; `accounts` and `sync` are
  independent of each other and of `tokenize`/`dictionary`; only adapters and `postgres` import
  SQLAlchemy.
- `tests/api/test_failure_domains.py`: with an unreachable database, `/ready` is 200, tokenizing
  works, sync answers 503 with `Retry-After`.
- Integration tests against a real Postgres (Testcontainers, marked `postgres`): the repositories,
  the migrations (the schema Alembic builds equals the SQLAlchemy metadata), and the sync scenarios
  with two devices. CI sets `MON_REQUIRE_POSTGRES=1`, so they fail instead of being skipped.
- The contract drift check covers the new endpoints.

## Consequences

- One deploy updates everything; a migration must be backwards compatible with the instances that
  still run the previous image (expand, deploy, contract), because deploys are rolling.
- A CPU-heavy tokenize burst can slow sync requests on the same instance. Sync requests are small
  and rare; the in-flight limit still protects the process.
- The database is a single instance (ADR 7): it is the availability bottleneck of sync, not of the
  rest.

## Revisit when

Sync load or its deploy cadence diverges from tokenizing (for example real-time sync over
WebSockets), or a team owns it: then split it out as a second service along the existing package
boundary. The import-linter contracts keep that a move, not a rewrite.
