# Architecture decision records

Each record says why a decision was made, what it costs, and when to look at it again. A record is
not edited once accepted; a later record supersedes it.

| # | Decision | Status |
| --- | --- | --- |
| [0001](0001-server-is-its-own-quantum.md) | The server is its own quantum, designed for all clients | Accepted |
| [0002](0002-domain-split-hexagonal-plugins.md) | One service split by domain, hexagonal inside, plug-in tokenizers | Accepted |
| [0003](0003-server-data-from-mon-data.md) | Server data comes from `mon-data`, pinned and baked into the image | Accepted |
| [0004](0004-openapi-contract.md) | OpenAPI is the published contract | Accepted |
| [0005](0005-hosting-fly-io.md) | Hosting on Fly.io, portable to Hetzner | Superseded by 0007 |
| [0007](0007-hosting-hetzner.md) | Hosting on Hetzner Cloud | Accepted |

Template: Context · Decision · Consequences · Revisit when.
