# 7. Hosting on Hetzner Cloud

Date: 2026-12-01 · Status: Accepted · Supersedes [0005](0005-hosting-fly-io.md)

## Context

ADR 5 chose Fly.io and named its own revisit trigger: Milestone 2 adds Postgres, and the move to
Hetzner was to happen before that. Accounts and sync need a database that sits next to the app
servers, and a fixed pool of servers is easier to reason about than machines that start and stop.
Nothing was ever deployed on Fly.io, so there is nothing to migrate.

## Decision

- Hetzner Cloud: two app servers behind a Hetzner load balancer, always on. Milestone 2 adds the
  Postgres server beside them.
- HTTPS on a custom domain (`api.<domain>`), with the load balancer's managed certificate. Clients
  never see a provider hostname.
- The same host-neutral image and the same portability rules as ADR 5: configuration only through
  environment variables, rate limits and backpressure in the app, Prometheus `/metrics`, JSON logs
  on stdout.
- Behind the load balancer, `MON_TRUSTED_PROXY_HOPS=1`, so the rate limit sees the client's address
  and `/metrics` is not served to public traffic. The load balancer's health check is `GET /ready`.

## Consequences

- Capacity is the number of servers, added by hand. Each server works on `MON_MAX_IN_FLIGHT`
  requests at once and answers the rest with `503` and `Retry-After`; nothing starts more servers
  under load.
- Rate limits stay per instance (in memory), so the effective limit is the number of servers times
  the setting.
- More operations work than a managed platform: the servers, their updates and the deploy step are
  ours.

## Revisit when

Traffic needs more than a few servers, or the operations work costs more time than the money it
saves.
