package com.akrippner.mon.feature.review

import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.akrippner.mon.core.arch.mvi.BaseViewModel
import com.akrippner.mon.core.domain.review.ObserveReviewQueueUseCase
import com.akrippner.mon.core.domain.review.RecordReviewUseCase
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/**
 * Reviews the due words one at a time: the word, then the answer, then a rating. A rating is a
 * review log; the queue follows from the logs, so the rated word leaves it by itself.
 */
class ReviewViewModel(
  observeQueue: ObserveReviewQueueUseCase,
  private val recordReview: RecordReviewUseCase,
  private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : BaseViewModel<ReviewState, ReviewIntent, ReviewEffect>(ReviewState()) {

  private val log = Logger.withTag("Review")

  /** When the current word was shown, for the review's duration. */
  private var shownAt: Long = now()

  init {
    viewModelScope.launch {
      observeQueue(now)
        .catch { e ->
          log.e(e) { "Could not load the review queue" }
          updateState { copy(isLoading = false, error = ReviewError.LoadFailed) }
        }
        .collect { queue ->
          val next = queue.due.firstOrNull()?.word
          if (next?.id != state.value.current?.id) shownAt = now()
          updateState {
            copy(
              isLoading = false,
              current = next,
              isRevealed = isRevealed && next?.id == current?.id,
              dueCount = queue.due.size,
              total = queue.total,
            )
          }
        }
    }
  }

  override fun onIntent(intent: ReviewIntent) {
    when (intent) {
      ReviewIntent.Back -> sendEffect(ReviewEffect.Close)
      ReviewIntent.Reveal -> updateState { copy(isRevealed = true) }
      is ReviewIntent.Rate -> {
        val word = state.value.current ?: return
        if (!state.value.isRevealed) return
        val at = now()
        updateState { copy(isRevealed = false, error = null) }
        viewModelScope.launch {
          try {
            recordReview(word.id, intent.rating, durationMs = at - shownAt, at = at)
            updateState { copy(reviewedCount = reviewedCount + 1) }
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            log.e(e) { "Could not save a review" }
            updateState { copy(isRevealed = true, error = ReviewError.SaveFailed) }
          }
        }
      }
    }
  }
}
