# 10. Offline-first sync: server versions as the cursor, record-level last-write-wins

Date: 2026-12-01 · Status: Accepted

## Context

Readings, saved words and reviews are created offline on any device. A device that comes back
online must send what it changed and get what the others changed; every device must end with the
same data. The developer decided on last-write-wins and that readings sync as text only (each
device tokenizes them itself; a saved word carries its own snapshot). A reading can be 2 MB of text.

## Decision

**Room stays the source of truth on the device.** Screens read and write Room only; sync runs in
the background and never blocks a screen.

**One endpoint, push then pull:** `POST /v1/sync {deviceId, cursor, readings, savedWords,
reviewLogs}` answers `{cursor, hasMore, applied, readings, savedWords, reviewLogs}`. One request is
one Postgres transaction under a per-account lock, so pushes of one account are serialized and a
pull never sees half a push.

**The cursor is a server version, not a timestamp.** Each account has a counter; every accepted
change gets the next value, and the record keeps it as its `version`. A device stores the highest
version it has seen and asks for `version > cursor`. Device clocks never decide what is "new", so a
device whose clock is wrong can't miss changes. The server returns at most 500 records or about
4 MB per answer (`hasMore`), and leaves out records whose latest version this device wrote itself.

**Records, not operations.** A record is `{id, baseVersion, updatedAt, deleted, data}`. Ids are
UUIDs made on the device, so creating offline never collides. A saved word's id is derived from
`(readingId, dictionaryForm)`, so the same word saved on two devices is one record, not a duplicate
that breaks the "one word per reading" rule.

**Conflicts are detected by version and resolved by time:**

1. `baseVersion` (the version the device last saw) equals the server's version, or the record is
   new: no one else changed it, the change applies.
2. Otherwise both sides changed it: the copy with the later `updatedAt` wins (device time in
   milliseconds, clamped to the server's clock plus one minute). On equal times a delete wins; if
   that ties too, the server's copy stays.
3. A losing change is not an error: its record comes back in the answer with the winning content,
   and the device overwrites its copy.

The device applies records it pulls with the same rule against its own unsent edits, so both sides
agree without another round trip.

**Deletes are tombstones.** Synced tables have `updatedAt`, `deletedAt` and a `dirty` flag; a delete
sets `deletedAt`, keeps the row, drops its content (a reading's text, tokens) and is pushed like an
edit. Deleting a reading tombstones its saved words too, each as its own change. Synced tables have
no foreign keys between them: a page can bring a saved word before its reading, and the queries
join, so an orphan stays hidden until its parent arrives.

**Readings travel as text.** A pulled reading is stored pending (no tokens) and
`PendingTokenization` tokenizes it with whatever tokenizer the device has. Readings use a route
limit of 16 MB per request; a device sends large readings in a batch of their own.

**The device syncs** on start, every 15 minutes while running, a few seconds after a local change,
and when the network returns: WorkManager on Android (periodic and expedited one-off work with
exponential backoff), a coroutine loop on desktop with the same backoff (30 s doubling to 15 min,
with jitter). A 401 refreshes the access token once; a revoked session signs the device out.

**Signing out removes the account's data from the device** after a last push; the server keeps it.
Signing in on a device with local data from before the first sign-in uploads that data to the
account.

## Consequences

- **The trade-off of last-write-wins:** with concurrent edits of the same record, one edit is lost
  completely, not merged; for example a note edited on two devices while both were offline keeps
  only the later note. The records are small and edited rarely (a note, a deletion), so this is
  rare and cheap. Reviews avoid it entirely by being insert-only (ADR 11).
- A device clock that is far ahead wins conflicts it should lose, but only up to one minute ahead
  of the server; a clock that is behind loses conflicts it should win. Neither can lose or skip
  records, because the cursor does not depend on clocks.
- A delete racing an edit: the later of the two wins. An edit made after a delete brings the record
  back (it is the user's last intention); a delete made after an edit removes it.
- Tombstones are kept forever for now. A cleanup needs a rule like "a device not seen for 180 days
  must reset", which is not built.
- Each request takes an account-wide lock: a user's devices sync one at a time. That is the point.

## Revisit when

Users need merges inside a record (collaborative notes: CRDTs), devices need changes in seconds
(push notifications or WebSockets), or tombstones grow large enough to need garbage collection.
