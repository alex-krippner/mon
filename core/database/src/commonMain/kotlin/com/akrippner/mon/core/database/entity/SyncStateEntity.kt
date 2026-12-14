package com.akrippner.mon.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Where this device is in syncing (ADR 10). There is one row, with [id] [SyncStateEntity.ROW].
 *
 * @property deviceId A UUID made again at every sign-in; the server leaves this device's own
 *   changes out of what it sends back, so it must never outlive the data it was used with.
 * @property accountId The account the local data belongs to, or null before the first sign-in.
 * @property cursor The cursor of the server's last answer; 0 before the first sync.
 * @property lastSyncedAt When the last sync finished, in milliseconds since epoch, or null.
 * @property lastError Why the last sync failed (a `SyncError` name), or null if it worked.
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
  @PrimaryKey val id: Int = ROW,
  val deviceId: String,
  val accountId: String?,
  val cursor: Long,
  val lastSyncedAt: Long?,
  val lastError: String?,
) {
  companion object {
    const val ROW = 0
  }
}
