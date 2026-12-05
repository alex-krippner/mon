# 4. OpenAPI is the published contract

Date: 2026-11-30 · Status: Accepted

## Context

The server has several clients in different languages: Kotlin today, TypeScript in M3. Field names
and types (weak coupling) are easy to keep in step with generated code. The meaning of values (an
empty reading means "no furigana", readings are katakana, the surfaces join to the input) and the
tokenizer's algorithm (the same tokens as the app's Sudachi) are stronger coupling and need tests.

## Decision

- FastAPI generates the OpenAPI document from the Pydantic DTOs. `server/scripts/export_openapi.py`
  writes it to `contract/openapi.json`; CI fails if the committed file differs.
- Client models are generated from it (Kotlin: openapi-generator, models only, in `:core:network`;
  hand-written DTOs if the generator fights the KMP build).
- Meaning is pinned in types where possible (`pronunciation: string | null`) and otherwise in
  contract fixtures (`contract/fixtures/tokenize/*.json`) that pytest checks against the server and
  Kotlin tests check against `RemoteTokenizer` and, when the pack is installed, `SudachiReader`.
- The API is versioned under `/v1`; JSON is camelCase; errors are `application/problem+json`.

## Consequences

- A change to a DTO is a change to `contract/` in the same PR, which reviewers see.
- Breaking changes need `/v2`, because store apps can't be updated at will.

## Revisit when

A client needs streaming or a binary format.
