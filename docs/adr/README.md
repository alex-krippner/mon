# Architecture decision records

Each record says why a decision was made, what it costs, and when to look at it again. A record is
not edited once accepted; a later record supersedes it.

| # | Decision | Status |
| --- | --- | --- |
| [0001](0001-server-is-its-own-quantum.md) | The server is its own quantum, designed for all clients | Accepted |
| [0002](0002-domain-split-hexagonal-plugins.md) | One service split by domain, hexagonal inside, plug-in tokenizers | Accepted |
| [0003](0003-server-data-from-mon-data.md) | Server data comes from `mon-data`, pinned and baked into the image | Accepted |
| [0004](0004-openapi-contract.md) | OpenAPI is the published contract | Accepted |
| [0005](0005-hosting-fly-io.md) | Hosting on Fly.io, portable to Hetzner | Superseded by 0007 (hosting) |
| [0006](0006-accounts-and-sync-in-the-same-deployable.md) | Accounts and sync stay in the same deployable, with their own failure domain | Accepted |
| [0007](0007-hosting-hetzner.md) | Hosting on Hetzner Cloud, as code | Accepted |
| [0008](0008-postgres-sqlalchemy-alembic.md) | Postgres through SQLAlchemy Core, schema by Alembic, tested with Testcontainers | Accepted |
| [0009](0009-sign-in-with-google-own-tokens.md) | Sign in with Google; the server issues its own tokens | Accepted |
| [0010](0010-sync-protocol.md) | Offline-first sync: server versions as the cursor, record-level last-write-wins | Accepted |
| [0011](0011-fsrs-review-from-synced-logs.md) | FSRS reviews: the review log syncs, the schedule is derived on the device | Accepted |

Template: Context · Decision · Consequences · Revisit when.
