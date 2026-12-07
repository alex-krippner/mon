"""A database outage stops accounts and sync, never tokenizing (ADR 6, a fitness function)."""

from __future__ import annotations

from mon_server.core.config import Settings
from mon_server.main import build_account_service
from mon_server.postgres.engine import create_database_engine
from tests.account_fakes import SECRET
from tests.apps import running, services

# Nothing listens on port 1.
UNREACHABLE = "postgresql+psycopg://mon:mon@127.0.0.1:1/mon"


def test_without_the_database_only_accounts_fail():
    settings = Settings(database_url=UNREACHABLE, jwt_secret=SECRET, google_client_ids=["x"])
    engine = create_database_engine(UNREACHABLE)
    built = services(accounts=build_account_service(settings, engine), close=engine.dispose)

    with running(built) as client:
        ready = client.get("/ready")
        tokenized = client.post("/v1/tokenize", json={"language": "de", "text": "Das Haus"})
        refresh = client.post("/v1/auth/refresh", json={"refreshToken": "x"})

    assert ready.status_code == 200
    assert tokenized.status_code == 200
    assert refresh.status_code == 503
    assert refresh.json()["type"] == "database-unavailable"
    assert refresh.headers["retry-after"] == "30"
