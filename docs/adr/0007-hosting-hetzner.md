# 7. Hosting on Hetzner Cloud, as code

Date: 2026-12-01 · Status: Accepted · Supersedes the hosting decision of [ADR 5](0005-hosting-fly-io.md)

## Context

M2 needs Postgres. ADR 5 chose Fly.io for M1 and said to move to Hetzner before Postgres arrives
or keep the database portable. Fly's managed Postgres is priced above the budget, and an unmanaged
Postgres on Fly machines is the same amount of operations work as on Hetzner, with less control.
The developer decided to move to Hetzner now and accepted about €21 a month. Nothing was deployed
on Fly.io yet, so there is nothing to migrate.

Hetzner offers servers, load balancers, private networks, volumes, firewalls and backups, but no
managed Postgres. Prices (Nov 2026, incl. 19 % VAT, check before applying): CX22 (2 vCPU, 4 GB)
≈ €4.50, LB11 ≈ €6.40, backups +20 % of a server, a 10 GB volume ≈ €0.50.

## Decision

- **Two app servers** (CX22, Falkenstein or Nuremberg, `server_type` is a variable) behind an
  **LB11** that terminates TLS for `api.<domain>`, checks `/ready` every 10 s and spreads requests.
  Each app server runs the image with Docker Compose, one uvicorn worker per vCPU (2).
- **One Postgres server** (CX22, Postgres 17 in Docker) on the private network only, data on a
  Hetzner Volume, Hetzner backups on, and a nightly `pg_dump` kept on the volume for seven days.
- **Everything as code** in `deploy/hetzner/`: Terraform (`hcloud` provider) for the network,
  firewall, servers, volume, load balancer and certificate; cloud-init installs Docker; Compose
  files for the app and the database; `deploy.sh` runs the migrations once and then restarts the
  app servers one at a time, waiting for `/ready` (a rolling deploy).
- **Configuration only through environment variables** (ADR 5's rule still holds): an `.env` file
  on each server that the developer writes by hand from `deploy/hetzner/app.env.example`. Secrets
  (database password, JWT secret, Google client ids) are never in Git, never Terraform variables
  (they would land in the state file), and never baked into the image.
- The image is unchanged: the same Dockerfile runs on a laptop, in CI and on Hetzner. `fly.toml` is
  removed.

## Consequences

- Cost: 2 × CX22 + LB11 ≈ €15.40, plus the database server, its backups and volume ≈ €6, so
  **≈ €21–22 a month**. Running Postgres on one of the app servers would save €5 but make that
  server a single point of failure for both halves of ADR 6; rejected.
- No autoscaling: two instances is the capacity. The in-flight limit and rate limit (in the app)
  shed load; adding a third server is one Terraform count change. ADR 1's elasticity becomes
  "manual, in minutes" until the load justifies more.
- The database is a single instance: a server failure means restoring from the Hetzner backup or
  the dump (RPO ≤ 24 h, RTO about an hour, documented in `deploy/hetzner/README.md`). Clients are
  offline-first, so they keep working and push again later; only changes accepted after the last
  backup and never pulled by another device can be lost. Accepted for a personal app.
- More operations work than Fly.io: OS updates (unattended-upgrades), Docker, Postgres upgrades.
- The developer provisions it: create the Hetzner project and API token, run Terraform, point DNS,
  write the `.env` files, run `deploy.sh`. Nothing in the repository does it automatically.

## Revisit when

Data loss within a day becomes unacceptable (add WAL archiving to object storage, or a managed
Postgres in the EU), load needs more than two instances regularly, or Hetzner changes its server
line-up (CX22's successor is a variable change).
