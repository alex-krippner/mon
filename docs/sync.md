# Sync

How a reading, a saved word or a review gets from one device to another. The decisions and their
alternatives are in the ADRs: accounts (ADR 9), the protocol (ADR 10), reviews (ADR 11), and the
failure domain (ADR 6). This page is how it works, as built.

## What syncs

| Collection | Record | Notes |
| --- | --- | --- |
| `readings` | title, text, translation, languages, `createdAt` | Text only. Tokens never sync: each device tokenizes a pulled reading itself, as a pending reading. |
| `savedWords` | the snapshot: dictionary form, surface, kana, gloss, sentence and offsets, note, `savedAt` | The id is derived from `(readingId, dictionaryForm)`, so the same word saved on two devices offline is one record. |
| `reviewLogs` | `wordId`, rating 1–4, `reviewedAt`, `durationMs` | Insert-only. A word's FSRS schedule is replayed from its logs, never synced. |

Every synced row on the device has `updatedAt`, `deletedAt` (a tombstone), `syncVersion` (the
server version it last saw) and `dirty` (a change the server has not got). Screens never see
tombstones; a saved word whose reading is missing or deleted stays hidden (sync can bring a word
before its reading, so there are no foreign keys between synced tables).

## One sync

The device sends what changed since it last synced and gets back what other devices changed. It is
one request type, `POST /v1/sync`, repeated until nothing is left either way.

```mermaid
sequenceDiagram
  autonumber
  participant UI as Screen (save word)
  participant DB as Room (device)
  participant E as SyncEngine
  participant A as AccountManager
  participant S as Server (/v1/sync)
  participant P as Postgres

  UI->>DB: save word (dirty = 1, updatedAt = now)
  DB-->>E: pending count changed (debounced 5 s)
  E->>DB: pendingChanges(500 records, 2 M chars)
  E->>A: authorized { token }
  A-->>E: access token (refreshed first if expired)
  E->>S: deviceId, cursor, changes (each with baseVersion, updatedAt, deleted)
  S->>P: lock the account's counter (FOR UPDATE)
  loop each change
    alt baseVersion = current version, or later updatedAt (delete wins a tie)
      S->>P: write record, version = ++counter
    else the server's copy wins
      S->>S: remember the winner
    end
  end
  S->>P: records with version > cursor, not from this device (one page)
  S-->>E: applied [id → version], winners + page, cursor, hasMore
  E->>DB: one transaction: ack applied (clean unless changed meanwhile),<br/>apply records unless a later local change is dirty, store cursor
  alt pushed something, or hasMore
    E->>S: again
  end
  E->>DB: lastSyncedAt / lastError
  E-->>UI: pulled readings → PendingTokenization.request()
```

## The rules

- **Versions, not clocks, for "what is new".** The server keeps one counter per account. Every kept
  change gets the next value; the cursor is the highest version the device has seen. Clock skew
  can't hide a change from a pull.
- **Clocks only to break conflicts.** A change whose `baseVersion` is not the current version was
  made without seeing the other one. The later `updatedAt` wins; on equal times a delete wins; on a
  full tie the server's copy stays. The device applies a pulled record with the same order, so both
  sides agree. The server clamps `updatedAt` to its own time plus 60 s, so a device with a clock in
  the future can't win every conflict for long.
- **Last write wins, per record.** Two devices that edit the same note offline: one note is lost.
  The data is personal and small, edits of the same record on two devices at once are rare, and
  the result is always one of the two versions, never a mix (ADR 10 compares this with field
  merges and CRDTs). Reviews avoid the trade-off entirely: logs are never edited, so they never
  conflict.
- **A delete racing an edit.** The later of the two wins on every device. A delete that wins also
  clears the reading's text; a later edit brings a deleted word back.
- **Own writes are left out** of a pull, except the winners of rejected changes, which the device
  must take.
- **Pages.** At most 500 records or 4 MB per answer; `hasMore` asks for the next one at once.
- **A restored server** (cursor beyond the counter) sends everything again from 0; applying a record
  twice is harmless.

## When it runs

| | Android | Desktop |
| --- | --- | --- |
| At start | one-off work with a network constraint | at once |
| Periodically | `PeriodicWorkRequest`, 15 min, network constraint | every 15 min |
| After a local change | one-off work, 5 s after the last change | 5 s after the last change |
| After a failure | WorkManager's exponential backoff from 30 s, at most 8 attempts | 30 s doubling to 15 min, minus up to 20 % jitter |
| Signed out | does nothing | does nothing |

The Android work is not expedited: expedited work needs a foreground notification below Android
12, and a sync a few seconds later costs the user nothing.

A failure is `Offline` (retry), `Rejected` (retry later), `SignedOut` (the refresh token was
refused) or `OtherAccount` (this device holds another account's data, see below). The last two
are not `retryable`: nothing helps until the user signs in again. The account screen shows them.

## Accounts and local data

- **Sign in** with Google (ADR 9). The server verifies the ID token and answers with its own access
  token (15 min) and refresh token (60 days, rotated on every use). Android keeps the session
  encrypted with an Android Keystore key; the desktop in `~/.mon/session.json`, readable only by
  the user. The desktop flow sends a `nonce` and checks it in the token.
- **Dev sign-in**, for a local server only: `POST /v1/auth/dev {name}` signs in the account named
  `name`. The server takes it only with `MON_DEV_SIGN_IN=true` (otherwise 404); the app offers it
  only with `-Pmon.devSignIn=true` (a debug Android build) or `MON_DEV_SIGN_IN=1` (desktop).
- **First sign-in** adopts what is on the device: it is all dirty, so it is pushed.
- **Signing in to another account** than the one the data belongs to never deletes unsent changes
  silently. If the server has everything, the old data is replaced. If not, the new session is
  dropped, the data stays, and the screen asks (`LocalDataOfAnotherAccountException`); agreeing
  signs in again and deletes it. A sync never runs over another account's data (`OtherAccount`).
- **Sign out** tries one last sync, then deletes the synced data from the device (the warning says
  how many changes have not reached the server). **Delete account** deletes it on the server
  (cascading to every record) and on the device.
- **Without a server URL** (`MON_API_URL` unset, the default), there is no account screen to sign
  in from and sync never runs. The app works as before.

## Where the code is

| | |
| --- | --- |
| Server rules | `server/src/mon_server/sync/domain.py` (`accepts`, `clamp`), `service.py`; Postgres in `adapters/postgres.py` |
| Device rules | `core/data/.../sync/LocalSyncStore.kt` (`remoteWins`), `RoomSyncStore.kt`, `core/database/.../dao/SyncDao.kt` |
| Engine and scheduling | `core/sync/` (`SyncEngine`, `SyncScheduler`, `WorkManagerSyncScheduler`, `AccountSync`) |
| Session | `core/account/` (`AccountManager`, `SessionStore`) |
| Tests | server: `tests/unit/test_sync_service.py`, `tests/postgres/test_sync_scenarios.py` (real Postgres); app: `core/sync/src/jvmTest/.../TwoDeviceSyncTest.kt` (two Room databases, a fake server that follows the same rules), `AccountSyncTest.kt` (signing in and out, switching accounts), `core/data/src/jvmTest/.../RoomSyncStoreTest.kt`, `feature/account/.../AccountViewModelTest.kt` |
| Load | `server/loadtest/sync.js` (k6, a local server with dev sign-in) |

## Try it locally

`server/scripts/dev.sh --db` starts Postgres in Docker, applies the migrations and runs the server
with dev sign-in (`server/README.md`, "Local full stack"). Then sign in with the same name on two
devices (desktop, the emulator), save words offline on one, reconnect, and sync the other.
