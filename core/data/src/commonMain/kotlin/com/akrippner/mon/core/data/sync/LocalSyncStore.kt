package com.akrippner.mon.core.data.sync

import kotlinx.coroutines.flow.Flow

/** The device's side of sync (ADR 10): what to push, and applying what the server answers. */
interface LocalSyncStore {
  suspend fun state(): SyncState

  fun observeState(): Flow<SyncState>

  /**
   * The changes the server has not got yet: at most [maxRecords], and readings only while their
   * text stays under [maxChars] (but at least one, so a large reading goes alone).
   */
  suspend fun pendingChanges(maxRecords: Int, maxChars: Long): SyncBatch

  /**
   * Applies one answer of the server in one transaction: marks the pushed changes the server kept
   * as synced (unless they changed again meanwhile), takes the records it sent unless an unsent
   * local change is later (the server's rule), and stores the new [cursor].
   */
  suspend fun applyAnswer(
    pushed: SyncBatch,
    acks: List<SyncAck>,
    remote: SyncBatch,
    cursor: Long,
  ): AppliedAnswer

  /** Records when a sync finished and how. */
  suspend fun recordResult(at: Long, error: String?)

  /**
   * Binds the local data to [accountId]. Data from before the first sign-in joins the account and
   * is pushed. Returns false, and changes nothing, when the data belongs to another account:
   * [switchAccount] replaces it.
   */
  suspend fun bindAccount(accountId: String): Boolean

  /** Deletes the data of the account this device was bound to, and binds it to [accountId]. */
  suspend fun switchAccount(accountId: String)

  /** Deletes the synced data from this device and forgets the account. */
  suspend fun clearAccountData()

  /**
   * Gives this device a new id. The server leaves a device's own records out of what it sends back,
   * so an id that outlived the data it was used with (signed out and in again, a database a backup
   * copied to a second phone) would hide records this device needs. A sign-in calls it.
   */
  suspend fun renewDeviceId()
}

/**
 * Whether a record from the server replaces a local change it has not seen: the later change wins,
 * on equal times a delete wins, and on a full tie the server's copy (ADR 10). The server applies
 * the same order, so both sides agree.
 */
fun remoteWins(
  remoteUpdatedAt: Long,
  remoteDeleted: Boolean,
  localUpdatedAt: Long,
  localDeleted: Boolean,
): Boolean =
  when {
    remoteUpdatedAt != localUpdatedAt -> remoteUpdatedAt > localUpdatedAt
    remoteDeleted != localDeleted -> remoteDeleted
    else -> true
  }
