package com.akrippner.mon.core.data

import com.akrippner.mon.core.data.internal.newId
import com.akrippner.mon.core.data.mapper.toDomain
import com.akrippner.mon.core.database.dao.ReviewLogDao
import com.akrippner.mon.core.database.dao.SavedWordDao
import com.akrippner.mon.core.database.entity.ReviewLogEntity
import com.akrippner.mon.core.model.data.ReviewItem
import com.akrippner.mon.core.model.data.ReviewLog
import com.akrippner.mon.core.model.data.ReviewRating
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** The review history of the saved words (ADR 11). */
interface ReviewRepository {
  /** Every saved word the user can see, oldest saved first, each with its logs, oldest first. */
  fun observeItems(): Flow<List<ReviewItem>>

  /** Records a review. Logs are never changed afterwards. */
  suspend fun addReview(wordId: String, rating: ReviewRating, reviewedAt: Long, durationMs: Long?)
}

internal class RoomReviewRepository(
  private val savedWordDao: SavedWordDao,
  private val reviewLogDao: ReviewLogDao,
  private val userRepository: UserRepository,
) : ReviewRepository {

  @OptIn(ExperimentalCoroutinesApi::class)
  override fun observeItems(): Flow<List<ReviewItem>> = flow {
    val userId = userRepository.currentUserId()
    emitAll(
      combine(savedWordDao.observeVisible(userId), reviewLogDao.observeForVisibleWords(userId)) {
        words,
        logs ->
        val logsByWord = logs.mapNotNull { it.toDomainOrNull() }.groupBy { it.wordId }
        words.map { ReviewItem(it.toDomain(), logsByWord[it.id].orEmpty()) }
      }
    )
  }

  override suspend fun addReview(
    wordId: String,
    rating: ReviewRating,
    reviewedAt: Long,
    durationMs: Long?,
  ) {
    reviewLogDao.insert(
      ReviewLogEntity(
        id = newId(),
        wordId = wordId,
        rating = rating.value,
        reviewedAt = reviewedAt,
        durationMs = durationMs,
      )
    )
  }
}

/** Null for a rating this version does not know, so one row cannot break the schedule. */
private fun ReviewLogEntity.toDomainOrNull(): ReviewLog? =
  ReviewRating.of(rating)?.let { ReviewLog(id, wordId, it, reviewedAt, durationMs) }
