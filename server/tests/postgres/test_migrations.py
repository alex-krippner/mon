"""The migrations build exactly the schema the code uses (a fitness function, ADR 8)."""

from __future__ import annotations

from alembic.autogenerate import compare_metadata
from alembic.migration import MigrationContext
from sqlalchemy import inspect

from mon_server.postgres.schema import metadata


def test_migrations_match_the_schema(session_engine):
    with session_engine.connect() as connection:
        context = MigrationContext.configure(connection, opts={"compare_type": True})
        differences = compare_metadata(context, metadata)

    assert differences == []


def test_migrations_are_at_head(session_engine):
    with session_engine.connect() as connection:
        version = MigrationContext.configure(connection).get_current_revision()
        tables = set(inspect(connection).get_table_names())

    assert version is not None
    assert {t.name for t in metadata.sorted_tables} <= tables
