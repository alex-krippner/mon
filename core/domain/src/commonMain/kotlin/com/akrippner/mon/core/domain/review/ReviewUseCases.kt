package com.akrippner.mon.core.domain.review

import com.akrippner.mon.core.data.ReviewRepository
import com.akrippner.mon.core.model.data.ReviewRating
import com.akrippner.mon.core.model.data.SavedWord
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** A saved word with its schedule; [state] is null for a word never reviewed. */
data class ReviewCard(val word: SavedWord, val state: CardState?) {
  val due: Long?
    get() = state?.due

  /** When the word would be due again if it were rated [rating] at [at]. */
  fun dueAfter(rating: ReviewRating, at: Long): Long = Fsrs.next(state, rating, at).due
}

/** What there is to review. */
data class ReviewQueue(
  /** Words due now: reviewed words by due time, then new words in the order they were saved. */
  val due: List<ReviewCard>,
  /** When the next word not yet due becomes due, or null. */
  val nextDue: Long?,
  /** All saved words that can be reviewed. */
  val total: Int,
)

/**
 * The review queue at [now]: every saved word's schedule is computed from its logs (ADR 11), so
 * reviews synced from another device count at once.
 */
class ObserveReviewQueueUseCase(private val reviews: ReviewRepository) {
  operator fun invoke(now: () -> Long = ::currentMillis): Flow<ReviewQueue> =
    reviews.observeItems().map { items ->
      val at = now()
      val cards = items.map { ReviewCard(it.word, Fsrs.replay(it.logs)) }
      val (reviewed, fresh) = cards.partition { it.state != null }
      val dueReviewed = reviewed.filter { it.due!! <= at }.sortedBy { it.due }
      ReviewQueue(
        due = dueReviewed + fresh,
        nextDue = reviewed.mapNotNull { it.due }.filter { it > at }.minOrNull(),
        total = cards.size,
      )
    }
}

/** Records one review. The log is synced; the schedule follows from it. */
class RecordReviewUseCase(private val reviews: ReviewRepository) {
  suspend operator fun invoke(
    wordId: String,
    rating: ReviewRating,
    durationMs: Long?,
    at: Long = currentMillis(),
  ) {
    reviews.addReview(wordId, rating, at, durationMs)
  }
}

private fun currentMillis(): Long = Clock.System.now().toEpochMilliseconds()
