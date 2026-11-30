# 2. One service split by domain, hexagonal inside, plug-in tokenizers

Date: 2026-11-30 · Status: Accepted

## Context

Tokenizing and dictionary lookups are stateless, read-only and scale the same way. The drivers
(ADR 1) are availability, elasticity and extensibility, within a small budget and one developer.
The earlier prototype, `mon-nlp`, used ports and adapters (an `NlpProcessor` port with a spaCy
adapter); that idea is kept.

Options considered: a layered monolith (adding a language touches every layer), microservices per
language (each needs two always-on instances: over budget, and every fallacy of distributed
computing for nothing), a job queue (a broker that must itself be available), and a single service
split by domain.

## Decision

- **One deployable service, split by domain:** top-level packages `tokenize/` and `dictionary/`
  (later `accounts/`, `sync/`), not `routers/`, `services/`, `models/`.
- **Hexagonal inside each domain:** `domain.py` (types and rules, stdlib only), `ports.py`
  (`typing.Protocol` interfaces), `service.py` (use cases), `adapters/` (driving: HTTP with FastAPI
  and Pydantic; driven: SudachiPy, spaCy, sqlite3). Dependencies point inward only. `main.py` is the
  composition root, the only module that knows every concrete class.
- **Plug-in tokenizers:** every language is a `Tokenizer` adapter registered in `main.py`. One
  conformance test suite runs against every registered tokenizer.
- **Stateless instances,** one uvicorn worker per vCPU (tokenizing is CPU-bound; the GIL limits a
  process to one core). Scale by adding machines.
- `core/` holds HTTP plumbing (config, limits, health, metrics, logging) and knows no domain.

## Consequences

- Swapping a library (spaCy, SQLite → Postgres) changes one adapter and one line in `main.py`.
- Services are tested with fakes in milliseconds; adapters against the real libraries.
- `import-linter` enforces the layers, the forbidden imports and the independence of the domains in
  CI.
- A bit more structure than a 300-line FastAPI app strictly needs. Accepted: it is the point of the
  portfolio piece, and it pays off in M2.

## Revisit when

M2's sync needs differ from the stateless domains: split it out as a second service
("service-based" style). Or texts outgrow synchronous requests: consider a job queue.
