package com.akrippner.mon.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.akrippner.mon.core.database.entity.ReviewLogEntity
import kotlinx.coroutines.flow.Flow

/** The review history. Logs are only ever added (ADR 11). */
@Dao
interface ReviewLogDao {
  @Insert suspend fun insert(log: ReviewLogEntity)

  /** Every log of the user's visible saved words, in the order they must be replayed. */
  @Query(
    "SELECT l.* FROM review_log l JOIN saved_word w ON w.id = l.wordId " +
      "JOIN reading r ON r.id = w.readingId " +
      "WHERE r.userId = :userId AND l.deletedAt IS NULL AND w.deletedAt IS NULL " +
      "AND r.deletedAt IS NULL ORDER BY l.wordId, l.reviewedAt, l.id"
  )
  fun observeForVisibleWords(userId: String): Flow<List<ReviewLogEntity>>
}
