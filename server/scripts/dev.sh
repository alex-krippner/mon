#!/usr/bin/env sh
# Starts the server for local development, with reload. Run from anywhere:
#   server/scripts/dev.sh                     # port 8080, this computer only, no database
#   server/scripts/dev.sh --db                # also Postgres in Docker: accounts and sync work
#   server/scripts/dev.sh --reset-db          # deletes that Postgres and its data, then exits
#   MON_HOST=0.0.0.0 server/scripts/dev.sh    # also reachable from a phone on the same network
# MON_PORT changes the port. They are not HOST and PORT, which other tools often export.
#
# --db starts (or reuses) a postgres:17-alpine container named mon-dev-postgres, with its data in
# the Docker volume mon-dev-pgdata, on 127.0.0.1:$MON_DB_PORT (default 55432, so it can't clash with
# a Postgres you already run). It applies the migrations, and sets what accounts and sync need:
#   MON_DATABASE_URL  the container, unless you set it yourself (then no container is started)
#   MON_JWT_SECRET    a fixed development secret, unless you set one
#   MON_DEV_SIGN_IN   true: POST /v1/auth/dev signs in a named account without Google (ADR 9)
# MON_DEV_SIGN_IN lets anyone who reaches the port sign in as anyone: with --db keep MON_HOST at
# its default, and never copy these settings to a deployed server.
set -eu
cd "$(dirname "$0")/.."

CONTAINER=mon-dev-postgres
VOLUME=mon-dev-pgdata
DB_PORT="${MON_DB_PORT:-55432}"

with_db=false
for arg in "$@"; do
  case "$arg" in
    --db) with_db=true ;;
    --reset-db)
      docker rm -f "$CONTAINER" >/dev/null 2>&1 || true
      docker volume rm "$VOLUME" >/dev/null 2>&1 || true
      echo "Deleted $CONTAINER and its data."
      exit 0
      ;;
    *)
      echo "Unknown option: $arg (use --db or --reset-db)" >&2
      exit 2
      ;;
  esac
done

start_postgres() {
  command -v docker >/dev/null 2>&1 || {
    echo "--db needs Docker (for example: brew install colima docker && colima start)." >&2
    exit 1
  }
  docker info >/dev/null 2>&1 || {
    echo "Docker is installed but not running (for example: colima start)." >&2
    exit 1
  }
  if [ "$(docker inspect -f '{{.State.Running}}' "$CONTAINER" 2>/dev/null || true)" != "true" ]; then
    if docker inspect "$CONTAINER" >/dev/null 2>&1; then
      docker start "$CONTAINER" >/dev/null
    else
      docker run -d --name "$CONTAINER" \
        -p "127.0.0.1:$DB_PORT:5432" \
        -e POSTGRES_USER=mon -e POSTGRES_PASSWORD=mon -e POSTGRES_DB=mon \
        -v "$VOLUME:/var/lib/postgresql/data" \
        postgres:17-alpine >/dev/null
    fi
  fi
  printf "Waiting for Postgres"
  for _ in $(seq 1 60); do
    if docker exec "$CONTAINER" pg_isready -U mon -d mon >/dev/null 2>&1; then
      echo " ready."
      return 0
    fi
    printf "."
    sleep 1
  done
  echo " it did not become ready: docker logs $CONTAINER" >&2
  exit 1
}

if [ "$with_db" = true ] && [ -z "${MON_DATABASE_URL:-}" ]; then
  start_postgres
  export MON_DATABASE_URL="postgresql+psycopg://mon:mon@127.0.0.1:$DB_PORT/mon"
fi

uv sync --quiet
# Skips every pack that already matches data.lock.json, so it costs nothing when all are there.
uv run python scripts/fetch_packs.py

if [ "$with_db" = true ]; then
  export MON_JWT_SECRET="${MON_JWT_SECRET:-dev-secret-for-local-use-only-0123456789}"
  export MON_DEV_SIGN_IN="${MON_DEV_SIGN_IN:-true}"
  # A server on all interfaces plus dev sign-in is an open door; say so.
  case "${MON_HOST:-127.0.0.1}" in
    127.0.0.1 | localhost) ;;
    *) echo "Warning: dev sign-in is on and the server is reachable from the network." >&2 ;;
  esac
  uv run python -m mon_server.postgres.migrate
fi

exec uv run uvicorn --factory mon_server.main:create_app \
  --host "${MON_HOST:-127.0.0.1}" --port "${MON_PORT:-8080}" --reload
