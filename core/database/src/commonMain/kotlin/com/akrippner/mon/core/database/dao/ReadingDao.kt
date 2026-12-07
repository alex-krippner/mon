package com.akrippner.mon.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.akrippner.mon.core.database.entity.PendingReadingRow
import com.akrippner.mon.core.database.entity.ReadingEntity
import com.akrippner.mon.core.database.entity.ReadingSummaryRow
import com.akrippner.mon.core.database.entity.ReadingTokenEntity
import com.akrippner.mon.core.database.entity.ReadingWithTokens
import kotlinx.coroutines.flow.Flow

/**
 * Access to readings and their tokens. A reading and its tokens form one unit, so they are written
 * together in a single transaction. A deleted reading stays as a tombstone (`deletedAt`) until sync
 * has passed the deletion on; every query here leaves tombstones out.
 */
@Dao
abstract class ReadingDao {
  @Insert protected abstract suspend fun insertReading(reading: ReadingEntity)

  @Insert protected abstract suspend fun insertTokens(tokens: List<ReadingTokenEntity>)

  @Transaction
  open suspend fun insertReadingWithTokens(
    reading: ReadingEntity,
    tokens: List<ReadingTokenEntity>,
  ) {
    insertReading(reading)
    insertTokens(tokens)
  }

  @Transaction
  @Query(
    "SELECT * FROM reading WHERE userId = :userId AND deletedAt IS NULL ORDER BY createdAt DESC"
  )
  abstract fun observeReadingsWithTokens(userId: String): Flow<List<ReadingWithTokens>>

  @Query("SELECT * FROM reading_token WHERE readingId = :readingId ORDER BY tokenIndex ASC")
  abstract suspend fun getTokens(readingId: String): List<ReadingTokenEntity>

  @Query("DELETE FROM reading_token WHERE readingId = :readingId")
  protected abstract suspend fun deleteTokens(readingId: String)

  @Query(
    "UPDATE reading SET deletedAt = :now, updatedAt = :now, dirty = 1, text = '', " +
      "translation = '', tokenizedWith = NULL WHERE id = :readingId AND deletedAt IS NULL"
  )
  protected abstract suspend fun markDeleted(readingId: String, now: Long): Int

  @Query(
    "UPDATE saved_word SET deletedAt = :now, updatedAt = :now, dirty = 1 " +
      "WHERE readingId = :readingId AND deletedAt IS NULL"
  )
  protected abstract suspend fun markWordsDeleted(readingId: String, now: Long)

  /**
   * Deletes the reading and its saved words: both become tombstones that sync passes on. The text
   * and the tokens go at once.
   */
  @Transaction
  open suspend fun deleteById(readingId: String, now: Long) {
    if (markDeleted(readingId, now) == 0) return
    deleteTokens(readingId)
    markWordsDeleted(readingId, now)
  }

  @Query(
    """
    SELECT r.id, r.title, r.sourceLanguage, r.translationLanguage, r.createdAt,
    (SELECT COUNT(*) FROM reading_token t WHERE t.readingId = r.id) AS tokenCount,
    r.tokenizedWith IS NOT NULL AS isTokenized
    FROM reading r WHERE r.userId = :userId AND r.deletedAt IS NULL ORDER BY r.createdAt DESC
  """
  )
  abstract fun observeReadingSummaries(userId: String): Flow<List<ReadingSummaryRow>>

  @Transaction
  @Query("SELECT * FROM reading WHERE id = :readingId AND deletedAt IS NULL")
  abstract suspend fun getReadingWithTokens(readingId: String): ReadingWithTokens?

  /** Emits the reading again whenever it or its tokens change; null once it is deleted. */
  @Transaction
  @Query("SELECT * FROM reading WHERE id = :readingId AND deletedAt IS NULL")
  abstract fun observeReadingWithTokens(readingId: String): Flow<ReadingWithTokens?>

  /** The user's readings that still wait for their tokens, oldest first. */
  @Query(
    "SELECT id, text, sourceLanguage FROM reading " +
      "WHERE userId = :userId AND tokenizedWith IS NULL AND deletedAt IS NULL ORDER BY createdAt ASC"
  )
  abstract suspend fun getPendingReadings(userId: String): List<PendingReadingRow>

  @Query(
    "UPDATE reading SET tokenizedWith = :tokenizedWith " +
      "WHERE id = :readingId AND tokenizedWith IS NULL AND deletedAt IS NULL"
  )
  protected abstract suspend fun markTokenized(readingId: String, tokenizedWith: String): Int

  /**
   * Gives a pending reading its tokens. Returns false and changes nothing if the reading is gone or
   * already has tokens, so two tokenizations of the same reading never write twice. Tokens are not
   * synced, so this is not a change to sync.
   */
  @Transaction
  open suspend fun setTokens(
    readingId: String,
    tokens: List<ReadingTokenEntity>,
    tokenizedWith: String,
  ): Boolean {
    if (markTokenized(readingId, tokenizedWith) == 0) return false
    insertTokens(tokens)
    return true
  }
}
