#!/usr/bin/env sh
# Starts the server for local development, with reload. Run from anywhere:
#   server/scripts/dev.sh                     # port 8080, this computer only
#   MON_HOST=0.0.0.0 server/scripts/dev.sh    # also reachable from a phone on the same network
# MON_PORT changes the port. They are not HOST and PORT, which other tools often export.
set -eu
cd "$(dirname "$0")/.."

uv sync --quiet
# Skips every pack that already matches data.lock.json, so it costs nothing when all are there.
uv run python scripts/fetch_packs.py
exec uv run uvicorn --factory mon_server.main:create_app \
  --host "${MON_HOST:-127.0.0.1}" --port "${MON_PORT:-8080}" --reload
