# 1. The server is its own quantum, designed for all clients

Date: 2026-11-30 · Status: Accepted

## Context

Milestone 1 adds a Python server that tokenizes text and looks up words. The Android and desktop
apps can tokenize Japanese offline with the `sudachi-core` pack, so for them the server is a
fallback. Other clients are not so lucky: the web client (M3) and iOS have no local tokenizer, and
no client has one for German. For them, a server outage means the feature is down.

## Decision

The server is a separate architecture quantum with its own characteristics. Its top three, which
drive the design:

1. **Availability:** at least two instances always run; liveness (`/health`) and readiness
   (`/ready`) are separate; deploys are rolling.
2. **Elasticity** (with horizontal scalability): instances are stateless and identical, start fast,
   and are added or removed by the host's autoscaler on the number of requests in flight.
3. **Extensibility:** a new language is one plug-in class and one line of registration.

Supported but not driving: interoperability (enforced by the contract, ADR 4), testability,
performance, deployability. Essential: security (size caps, rate limits, a cap on instances) and
privacy (request bodies are never logged or stored). **Cost** is a constraint, not a
characteristic: hosting must stay within $10–15 a month.

The server defines and publishes the contract. Clients adapt to it (`RemoteTokenizer` in the app),
not the other way round.

## Consequences

- The offline app's tolerance of outages is no reason to lower the server's requirements.
- Two always-on instances use most of the budget; there is no money for a second region, a cache or
  a queue. The design allows them later as infrastructure changes.
- Statelessness is a rule that tests check (two app instances give the same answers).

## Revisit when

M2 adds accounts and sync: they need durability and consistency, a different profile. That part
may become its own quantum.
