package com.akrippner.mon.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.akrippner.mon.core.database.entity.ReadingEntity
import com.akrippner.mon.core.database.entity.ReviewLogEntity
import com.akrippner.mon.core.database.entity.SavedWordEntity
import com.akrippner.mon.core.database.entity.SyncStateEntity
import kotlinx.coroutines.flow.Flow

/** A dirty reading's id with the characters its text takes, to size a push. */
data class DirtyReadingRow(val id: String, val chars: Long)

/**
 * What sync needs that screens don't (ADR 10): the sync state, the changes not pushed yet, and raw
 * access to every row, tombstones included, to apply what the server sends.
 */
@Dao
abstract class SyncDao {
  @Query("SELECT * FROM sync_state WHERE id = ${SyncStateEntity.ROW}")
  abstract suspend fun getState(): SyncStateEntity?

  @Query("SELECT * FROM sync_state WHERE id = ${SyncStateEntity.ROW}")
  abstract fun observeState(): Flow<SyncStateEntity?>

  @Upsert abstract suspend fun putState(state: SyncStateEntity)

  /** The sync state; created with [newDeviceId] the first time. */
  @Transaction
  open suspend fun getOrCreateState(newDeviceId: String): SyncStateEntity =
    getState()
      ?: SyncStateEntity(
          deviceId = newDeviceId,
          accountId = null,
          cursor = 0,
          lastSyncedAt = null,
          lastError = null,
        )
        .also { putState(it) }

  @Query(
    "SELECT (SELECT COUNT(*) FROM reading WHERE dirty = 1) + " +
      "(SELECT COUNT(*) FROM saved_word WHERE dirty = 1) + " +
      "(SELECT COUNT(*) FROM review_log WHERE dirty = 1)"
  )
  abstract fun observePendingCount(): Flow<Int>

  @Query(
    "SELECT id, LENGTH(title) + LENGTH(text) + LENGTH(translation) AS chars FROM reading " +
      "WHERE dirty = 1 ORDER BY updatedAt, id LIMIT :limit"
  )
  abstract suspend fun dirtyReadings(limit: Int): List<DirtyReadingRow>

  @Query("SELECT * FROM reading WHERE id IN (:ids)")
  abstract suspend fun readings(ids: List<String>): List<ReadingEntity>

  @Query("SELECT * FROM saved_word WHERE dirty = 1 ORDER BY updatedAt, id LIMIT :limit")
  abstract suspend fun dirtySavedWords(limit: Int): List<SavedWordEntity>

  @Query("SELECT * FROM review_log WHERE dirty = 1 ORDER BY updatedAt, id LIMIT :limit")
  abstract suspend fun dirtyReviewLogs(limit: Int): List<ReviewLogEntity>

  // Acknowledgements: the server kept a pushed change. The row is clean unless it changed again
  // since it was pushed; either way the device has now seen the version.

  @Query(
    "UPDATE reading SET syncVersion = :version, " +
      "dirty = CASE WHEN updatedAt = :pushedUpdatedAt THEN 0 ELSE dirty END WHERE id = :id"
  )
  abstract suspend fun ackReading(id: String, pushedUpdatedAt: Long, version: Long)

  @Query(
    "UPDATE saved_word SET syncVersion = :version, " +
      "dirty = CASE WHEN updatedAt = :pushedUpdatedAt THEN 0 ELSE dirty END WHERE id = :id"
  )
  abstract suspend fun ackSavedWord(id: String, pushedUpdatedAt: Long, version: Long)

  @Query(
    "UPDATE review_log SET syncVersion = :version, " +
      "dirty = CASE WHEN updatedAt = :pushedUpdatedAt THEN 0 ELSE dirty END WHERE id = :id"
  )
  abstract suspend fun ackReviewLog(id: String, pushedUpdatedAt: Long, version: Long)

  // Raw rows, tombstones included.

  @Query("SELECT * FROM reading WHERE id = :id")
  abstract suspend fun reading(id: String): ReadingEntity?

  @Query("SELECT * FROM saved_word WHERE id = :id")
  abstract suspend fun savedWord(id: String): SavedWordEntity?

  @Query("SELECT * FROM review_log WHERE id = :id")
  abstract suspend fun reviewLog(id: String): ReviewLogEntity?

  @Upsert abstract suspend fun upsertReading(reading: ReadingEntity)

  @Upsert abstract suspend fun upsertSavedWord(word: SavedWordEntity)

  @Upsert abstract suspend fun upsertReviewLog(log: ReviewLogEntity)

  @Query("DELETE FROM reading_token WHERE readingId = :readingId")
  abstract suspend fun deleteTokens(readingId: String)

  /**
   * Rows that hold the (reading, form) of a word with another id, which the unique index forbids.
   */
  @Query(
    "DELETE FROM saved_word WHERE readingId = :readingId AND dictionaryForm = :dictionaryForm " +
      "AND id != :id"
  )
  abstract suspend fun deleteOtherWithForm(readingId: String, dictionaryForm: String, id: String)

  /**
   * Runs [block] in one transaction: an answer of the server is applied completely or not at all.
   */
  @Transaction
  open suspend fun inTransaction(block: suspend () -> Unit) {
    block()
  }

  @Query("DELETE FROM reading") protected abstract suspend fun deleteReadings()

  @Query("DELETE FROM saved_word") protected abstract suspend fun deleteSavedWords()

  @Query("DELETE FROM review_log") protected abstract suspend fun deleteReviewLogs()

  /**
   * Deletes the synced data (readings with their tokens and usage, saved words, review logs) and
   * forgets the account and the cursor. The device id stays until the next sign-in renews it.
   */
  @Transaction
  open suspend fun clearAccountData() {
    deleteReviewLogs()
    deleteSavedWords()
    deleteReadings()
    getState()?.let { putState(it.copy(accountId = null, cursor = 0, lastError = null)) }
  }
}
