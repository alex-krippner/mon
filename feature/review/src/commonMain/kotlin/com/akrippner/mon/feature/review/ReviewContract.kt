package com.akrippner.mon.feature.review

import androidx.compose.runtime.Immutable
import com.akrippner.mon.core.model.data.ReviewRating
import com.akrippner.mon.core.model.data.SavedWord

@Immutable
data class ReviewState(
  val isLoading: Boolean = true,
  val error: ReviewError? = null,
  /** The word being reviewed, or null when nothing is due. */
  val current: ReviewWord? = null,
  /** The answer (kana, meaning, note) is shown. */
  val isRevealed: Boolean = false,
  /** A rating is being saved: the rating buttons wait until the next word shows. */
  val isSaving: Boolean = false,
  /** Words due now, the current one included. */
  val dueCount: Int = 0,
  /** All saved words that can be reviewed. */
  val total: Int = 0,
  /** Words reviewed since the screen opened. */
  val reviewedCount: Int = 0,
  /** How long until the next word that is not due yet becomes due, in milliseconds; or null. */
  val nextReviewInMs: Long? = null,
) {
  /** How far through the words due this session, from 0 to 1. */
  val progress: Float
    get() {
      val session = reviewedCount + dueCount
      return if (session == 0) 0f else reviewedCount.toFloat() / session
    }
}

/** A word on the card, with what the screen shows around it. */
@Immutable
data class ReviewWord(
  val word: SavedWord,
  /** The reading it was saved from, or null when that reading is not in the library. */
  val readingTitle: String?,
  /** How long until the word comes back after each rating, in milliseconds. */
  val intervals: Map<ReviewRating, Long>,
)

enum class ReviewError {
  LoadFailed,
  SaveFailed,
}

sealed interface ReviewIntent {
  data object Back : ReviewIntent

  data object Reveal : ReviewIntent

  data class Rate(val rating: ReviewRating) : ReviewIntent

  /** Open the reading at the sentence the current word was saved from. */
  data object ShowInReading : ReviewIntent
}

sealed interface ReviewEffect {
  data object Close : ReviewEffect

  data class ShowInReading(val readingId: String, val wordId: String) : ReviewEffect
}
