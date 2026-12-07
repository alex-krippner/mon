# 11. FSRS reviews: the review log syncs, the schedule is derived on the device

Date: 2026-12-01 · Status: Accepted

## Context

M2 adds spaced repetition of saved words with FSRS, and the review history must sync like the
words. A scheduler's state (stability, difficulty, due date) changes on every review. If that state
were the synced record, two devices reviewing the same word offline would conflict, and
last-write-wins (ADR 10) would drop one review.

## Decision

- **The synced record is the review log**: `{id, wordId, rating (1–4), reviewedAt, durationMs}`. Logs
  are created once and never edited, so they never conflict: syncing is a union.
- **The card state is derived** on the device by replaying a word's logs in `(reviewedAt, id)`
  order through FSRS. It is computed on demand whenever the review queue is read (a few hundred
  words replay in well under a millisecond each); there is no stored card state to keep in step.
  Two devices with the same logs compute the same state. A cache table can be added later if
  collections grow large; it would never be synced.
- **FSRS-5 with its default parameters**, implemented in plain Kotlin in `:core:domain`
  (`Fsrs.kt`, about 100 lines, no library): desired retention 0.9, intervals in days, at most 36,500
  days. Again schedules the word ten minutes later, so it comes back in the same session. Elapsed time
  is measured in fractional days from the timestamps, so the replay is deterministic.
- Logs stay when their word is removed. A word saved again later (same id, ADR 10) keeps its
  history.
- The server knows nothing about FSRS. It stores logs like any other record.

## Consequences

- No lost reviews, whatever the order of syncs.
- Changing the FSRS parameters (per-user optimization later) changes every schedule at once,
  consistently on all devices, because the state is always recomputed from the history.
- Replaying is O(reviews of one word), done per word: cheap.
- A review made on a device whose clock is wrong is ordered by that clock. Accepted.

## Revisit when

Per-user parameter optimization is wanted (it needs the whole log, which the device has), or the
server must know what is due (reminders by e-mail or push).
