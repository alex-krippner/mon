# Hosting on Hetzner Cloud

Mon's server as code (ADR 7): two app servers behind a load balancer and one Postgres server, on a
private network. Nothing here runs by itself: these are the steps to provision and operate it.

```
                 api.<domain> (A/AAAA)
                        │ 443 (TLS ends here), 80 → 443
                 ┌──────┴──────┐
                 │  LB11       │  health check: GET /ready every 10 s
                 └──┬───────┬──┘
     private net    │       │      10.0.1.0/24
           ┌────────┴──┐ ┌──┴────────┐
           │ mon-app-1 │ │ mon-app-2 │  CX22, the server image (Compose), :8080 on the private IP
           └────────┬──┘ └──┬────────┘
                    └───┬───┘
                 ┌──────┴──────┐
                 │   mon-db    │  CX22, Postgres 17 (Compose), :5432 on 10.0.1.5
                 │  + volume   │  /mnt/pgdata: data and nightly dumps; Hetzner backups on
                 └─────────────┘
```

Cost (Nov 2026, with VAT; check the current prices): 3 × CX22 ≈ €13.50, LB11 ≈ €6.40, backups of
the database server ≈ €0.90, a 10 GB volume ≈ €0.50: **about €21–22 a month**.

## What you need

- A Hetzner Cloud project and an API token with read/write rights (`export HCLOUD_TOKEN=...`).
- [Terraform](https://developer.hashicorp.com/terraform) ≥ 1.6, `jq`, Docker, an SSH key.
- The domain. For a certificate managed by Hetzner, its DNS zone must be in Hetzner DNS;
  otherwise upload a certificate and set `managed_certificate = false` and `certificate_id`.
- A Google Cloud OAuth setup (see below).

## 1. Provision

```shell
cd deploy/hetzner/terraform
cp terraform.tfvars.example terraform.tfvars   # domain, SSH key, your IP; no secrets
terraform init
terraform apply
```

Then point `api.<domain>` (A and AAAA) at `load_balancer_ipv4` / `load_balancer_ipv6`. Commit
`.terraform.lock.hcl`; keep `terraform.tfstate` out of Git (it is ignored) and backed up, or move
it to a remote backend.

## 2. Secrets, by hand, on the servers

Secrets never go into Git, Terraform variables or the image.

```shell
db=$(terraform output -raw db_public_ip)
scp ../db.env.example root@$db:/etc/mon/db.env        # then edit: the password
ssh root@$db 'chmod 600 /etc/mon/db.env && cd /opt/mon && docker compose up -d'

for app in $(terraform output -json app_public_ips | jq -r '.[]'); do
  scp ../app.env.example root@$app:/etc/mon/app.env    # then edit: URL, JWT secret, client ids
  ssh root@$app 'chmod 600 /etc/mon/app.env'
done
```

`MON_JWT_SECRET` must be the same on both app servers.

## 3. Deploy

```shell
deploy/hetzner/deploy.sh          # builds, copies, migrates once, restarts one server at a time
curl https://api.<domain>/ready
```

A deploy runs `python -m mon_server.postgres.migrate` once before the rollout, so migrations
must keep the previous image working (expand, deploy, contract; ADR 8). Clients retry 5xx and
timeouts, so the seconds in which the load balancer still sends to a restarting server are
harmless. Roll back by deploying the previous tag.

## Google Cloud OAuth (Sign in with Google, ADR 9)

In the Google Cloud console (APIs & Services → Credentials), one project:

1. The OAuth consent screen: app name, support e-mail, scopes `openid` and `email`.
2. A **Web application** client. Its id is the Android app's *server client id* (Gradle property
   `mon.googleServerClientId`) and goes into `MON_GOOGLE_CLIENT_IDS`.
3. An **Android** client for each signing key (debug and release): package
   `com.akrippner.mon.app.debug` / `com.akrippner.mon.app` and the key's SHA-1
   (`./gradlew :androidApp:signingReport`). It has no id to configure; Google checks the app.
4. A **Desktop app** client. Its id goes into `MON_GOOGLE_CLIENT_IDS` and, with its secret, into
   the desktop app's environment (`MON_GOOGLE_DESKTOP_CLIENT_ID`,
   `MON_GOOGLE_DESKTOP_CLIENT_SECRET`).

## Operations

- **Logs:** `ssh root@<app> 'cd /opt/mon && docker compose logs -f api'`: JSON lines, no user text.
- **Metrics:** `curl http://<private ip>:8080/metrics` from inside the network (the load balancer
  hides `/metrics` from the internet: it sets X-Forwarded-For, and the app refuses those).
- **Updates:** unattended-upgrades installs security updates; reboot now and then, one server at
  a time (`docker compose` restarts the containers).
- **Scaling:** `app_count = 3` in `terraform.tfvars`, `terraform apply`, write its `app.env`, deploy.
- **Rotating the JWT secret:** set the new `MON_JWT_SECRET` and the old one in
  `MON_JWT_PREVIOUS_SECRETS` on all app servers, deploy, and remove the old one 15 minutes later.

## Backups and restore

- Hetzner backs up the whole database server daily (7 kept), and `mon-backup` writes a
  `pg_dump` to `/mnt/pgdata/backups` every night at 03:17 (7 kept). Copy dumps off the server now
  and then (`scp root@$db:/mnt/pgdata/backups/*.dump .`).
- **Restore a dump:**

  ```shell
  ssh root@$db
  cd /opt/mon && docker compose exec -T postgres sh -c \
    'pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --clean --if-exists /backups/mon-<date>.dump'
  ```

- **After any restore**, move every account's sync counter past what devices may already have
  seen, so new changes are never skipped (ADR 10):

  ```shell
  docker compose exec -T postgres sh -c \
    'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "UPDATE sync_cursors SET version = version + 1000000"'
  ```

  Devices push their unsent changes again on their own. Changes the server had accepted after the
  backup, and that no other device pulled, exist only on the device that made them (RPO ≤ 24 h).
