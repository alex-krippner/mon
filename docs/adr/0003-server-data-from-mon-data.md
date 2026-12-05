# 3. Server data comes from mon-data, pinned and baked into the image

Date: 2026-11-30 · Status: Accepted

## Context

The server needs the Sudachi system dictionary (tokenizing Japanese) and the JMdict word lists
(`/v1/dictionary`). The app gets the same data as packs from `mon-data` releases. The JMdict packs
(`jmdict-sqlite` format) exist only there. Sudachi could also come from PyPI
(`sudachidict-core==20260428`), which ships the same upstream `system_core.dic`.

Japanese tokens must be identical on both sides: saved words are keyed by dictionary form, and M2
syncs them between devices.

## Decision

- All server data comes from `mon-data` packs, listed in `server/data.lock.json` with id, version,
  URL and the SHA-256 of the `.gz`.
- `server/scripts/fetch_packs.py` downloads, checks the hash and unpacks at build time, the same
  steps as the app's `PackInstaller`. The files are baked into the image. Nothing is downloaded at
  runtime.
- The server never follows the catalog's "latest". An update is a deliberate PR that changes the
  lock file and regenerates the fixtures.

Rejected: the PyPI wheel for Sudachi. It is the standard Python way, but the server needs the
`mon-data` fetch step for JMdict anyway, and with the same file on both sides the hash proves the
dictionaries are identical, so the token fixtures only watch the engines.

## Consequences

- `mon-data` releases that the lock file points to must not be deleted (`docs/publishing.md`).
- A rebuild needs GitHub to be reachable; a running or already built image does not.
- The Sudachi version moves with the app. SudachiDict 20261015+ uses the V1 format that the app's
  Sudachi 0.7.5 can't read, so both stay on 20260428 until the app moves to Sudachi 0.8.x. The
  same split exists in Python: SudachiPy 0.7 reads only V1 ("Invalid description: V0 version"), so
  the server pins SudachiPy 0.6.x. Upgrading means: a V1 pack in `mon-data`, Sudachi 0.8.x in the
  app, SudachiPy 0.7 on the server, new fixtures, in one change.
- JMdict's licence asks for current data, so the lock file follows each JMdict release.

## Revisit when

The app upgrades Sudachi, or the server needs data that is not a pack.
