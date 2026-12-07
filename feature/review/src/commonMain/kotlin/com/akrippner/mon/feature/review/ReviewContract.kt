package com.akrippner.mon.feature.review

import androidx.compose.runtime.Immutable
import com.akrippner.mon.core.model.data.ReviewRating
import com.akrippner.mon.core.model.data.SavedWord

@Immutable
data class ReviewState(
  val isLoading: Boolean = true,
  val error: ReviewError? = null,
  /** The word being reviewed, or null when nothing is due. */
  val current: SavedWord? = null,
  /** The answer (kana, meaning, sentence) is shown. */
  val isRevealed: Boolean = false,
  /** Words due now, the current one included. */
  val dueCount: Int = 0,
  /** All saved words that can be reviewed. */
  val total: Int = 0,
  /** Words reviewed since the screen opened. */
  val reviewedCount: Int = 0,
)

enum class ReviewError {
  LoadFailed,
  SaveFailed,
}

sealed interface ReviewIntent {
  data object Back : ReviewIntent

  data object Reveal : ReviewIntent

  data class Rate(val rating: ReviewRating) : ReviewIntent
}

sealed interface ReviewEffect {
  data object Close : ReviewEffect
}
