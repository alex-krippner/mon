# 5. Hosting on Fly.io, portable to Hetzner

Date: 2026-11-30 · Status: Superseded by [ADR 7](0007-hosting-hetzner.md) (hosting); the portability rules still hold

## Context

ADR 1 needs at least two always-on instances, autoscaling with a hard upper limit, rolling deploys
and health checks, within $10–15 a month. The developer lives in the EU (VAT applies, an EU region
is closest). Options priced (Nov 2026): Fly.io (shared-cpu-1x 1 GB ≈ $6.70 a month per running
machine; stopped machines cost almost nothing), Hetzner (2 × CX22 + LB11 ≈ €21 with VAT, more ops
work, good for learning), Railway (billed per GB-month of RAM, over budget for two instances),
Cloud Run (an idle minimum instance alone is ≈ $13).

## Decision

- Fly.io in `fra`, one worker per shared-cpu-1x machine with 1 GB.
- Four machines: `min_machines_running = 2`, the other two stopped and started by Fly's proxy when
  the concurrency soft limit is reached. The pool size is the cost cap. About €15 a month with VAT.
- Portability rules, so that moving to Hetzner later takes a few evenings and no app release:
  - a custom domain (`api.<domain>`) from day one; clients never see `*.fly.dev` (Fly app names
    are global: a client pointed at one would send its users' texts to whoever holds the name).
    Until the domain exists, the app's `MON_API_URL` is null and it uses packs only;
  - configuration only through environment variables;
  - rate limits and backpressure in the app, not in Fly configuration;
  - metrics as a Prometheus `/metrics` endpoint, logs as JSON on stdout;
  - `fly.toml` and the deploy step are the only Fly-specific files; the image runs anywhere.

## Consequences

- Rate limits are per instance (in memory), so the effective limit is the number of running
  machines times the setting. Good enough while there is no login.
- Fly's autoscaling only starts machines that already exist; adding capacity beyond four is a
  manual `fly scale count`.

## Revisit when

M2 adds Postgres: move to Hetzner before that, or keep the database portable (no Fly-only
features). Or traffic needs more than four machines.
