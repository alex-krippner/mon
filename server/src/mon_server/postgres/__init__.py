"""Postgres, shared by the stateful domains (ADR 8): the engine, the one schema, the migrations.

It knows no domain type. Each domain's `adapters/postgres.py` uses its own tables from `schema`.
"""
