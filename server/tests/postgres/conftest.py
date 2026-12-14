"""A real Postgres for the tests in this folder (ADR 8): MON_TEST_DATABASE_URL if set, otherwise a
Testcontainers container (needs Docker). Without either they are skipped, unless
MON_REQUIRE_POSTGRES=1 (CI), which makes that a failure."""

from __future__ import annotations

import os

import pytest
from sqlalchemy import Engine, text

from mon_server.postgres import migrate
from mon_server.postgres.engine import create_database_engine
from mon_server.postgres.schema import metadata

IMAGE = "postgres:17-alpine"


def _unavailable(reason: str) -> None:
    if os.environ.get("MON_REQUIRE_POSTGRES") == "1":
        pytest.fail(f"Postgres is required (MON_REQUIRE_POSTGRES=1): {reason}")
    pytest.skip(f"no Postgres: {reason}")


@pytest.fixture(scope="session")
def database_url():
    url = os.environ.get("MON_TEST_DATABASE_URL")
    if url:
        yield url
        return
    try:
        from testcontainers.postgres import PostgresContainer

        container = PostgresContainer(IMAGE, driver="psycopg")
        container.start()
    except Exception as error:  # No Docker, no image, no permission.
        _unavailable(f"Testcontainers could not start {IMAGE} ({type(error).__name__}: {error})")
        return
    try:
        yield container.get_connection_url()
    finally:
        container.stop()


@pytest.fixture(scope="session")
def migrated_url(database_url) -> str:
    """The database, migrated to the newest revision once per session."""
    with create_database_engine(database_url).begin() as connection:
        connection.execute(text("DROP SCHEMA public CASCADE; CREATE SCHEMA public"))
    migrate.upgrade(database_url)
    return database_url


@pytest.fixture(scope="session")
def session_engine(migrated_url) -> Engine:
    engine = create_database_engine(migrated_url, pool_size=10)
    yield engine
    engine.dispose()


@pytest.fixture
def engine(session_engine) -> Engine:
    """The engine, on empty tables."""
    tables = ", ".join(t.name for t in reversed(metadata.sorted_tables))
    with session_engine.begin() as connection:
        connection.execute(text(f"TRUNCATE {tables} CASCADE"))
    return session_engine
