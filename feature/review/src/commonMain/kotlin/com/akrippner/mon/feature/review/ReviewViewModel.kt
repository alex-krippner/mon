package com.akrippner.mon.feature.review

import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.akrippner.mon.core.arch.mvi.BaseViewModel
import com.akrippner.mon.core.data.ReadingRepository
import com.akrippner.mon.core.domain.review.ObserveReviewQueueUseCase
import com.akrippner.mon.core.domain.review.RecordReviewUseCase
import com.akrippner.mon.core.domain.review.ReviewCard
import com.akrippner.mon.core.model.data.ReviewRating
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

/**
 * Reviews the due words one at a time: the word, then the answer, then a rating. A rating is a
 * review log; the queue follows from the logs, so the rated word leaves it by itself.
 */
class ReviewViewModel(
  observeQueue: ObserveReviewQueueUseCase,
  private val recordReview: RecordReviewUseCase,
  readings: ReadingRepository,
  private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : BaseViewModel<ReviewState, ReviewIntent, ReviewEffect>(ReviewState()) {

  private val log = Logger.withTag("Review")

  /** When the current word was shown, for the review's duration. */
  private var shownAt: Long = now()

  init {
    // The titles only label the card, so the card shows without them if they can't be read.
    val titles =
      readings
        .observeReadingSummaries()
        .map { summaries -> summaries.associate { it.id to it.title } }
        .onStart { emit(emptyMap()) }
        .catch { e ->
          log.w(e) { "Could not read the reading titles" }
          emit(emptyMap())
        }

    viewModelScope.launch {
      combine(observeQueue(now), titles) { queue, titles -> queue to titles }
        .catch { e ->
          log.e(e) { "Could not load the review queue" }
          updateState { copy(isLoading = false, error = ReviewError.LoadFailed) }
        }
        .collect { (queue, titles) ->
          val at = now()
          val next = queue.due.firstOrNull()
          val previous = state.value.current
          val changed = next?.word?.id != previous?.word?.id
          if (changed) shownAt = at
          updateState {
            copy(
              isLoading = false,
              current =
                next?.let { card ->
                  ReviewWord(
                    word = card.word,
                    readingTitle = titles[card.word.readingId],
                    // Kept while the word stays, so the buttons don't change under the thumb.
                    intervals =
                      if (changed || previous == null) card.intervals(at) else previous.intervals,
                  )
                },
              isRevealed = isRevealed && !changed,
              // A failed save belongs to the word it was about.
              error = if (changed && error == ReviewError.SaveFailed) null else error,
              // A saved rating ends when its word leaves the queue.
              isSaving = isSaving && !changed,
              dueCount = queue.due.size,
              total = queue.total,
              nextReviewInMs = queue.nextDue?.let { it - at },
            )
          }
        }
    }
  }

  override fun onIntent(intent: ReviewIntent) {
    when (intent) {
      ReviewIntent.Back -> sendEffect(ReviewEffect.Close)
      ReviewIntent.Reveal ->
        if (state.value.current != null) updateState { copy(isRevealed = true) }
      is ReviewIntent.Rate -> rate(intent.rating)
      ReviewIntent.ShowInReading -> {
        val word = state.value.current?.word ?: return
        sendEffect(ReviewEffect.ShowInReading(word.readingId, word.id))
      }
    }
  }

  private fun rate(rating: ReviewRating) {
    val current = state.value
    val word = current.current?.word ?: return
    if (!current.isRevealed || current.isSaving) return
    val at = now()
    // Counted now: the queue can drop the word before recordReview returns, and the end screen
    // must already know it was reviewed.
    updateState { copy(isSaving = true, error = null, reviewedCount = reviewedCount + 1) }
    viewModelScope.launch {
      try {
        recordReview(word.id, rating, durationMs = at - shownAt, at = at)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        log.e(e) { "Could not save a review" }
        updateState {
          copy(isSaving = false, error = ReviewError.SaveFailed, reviewedCount = reviewedCount - 1)
        }
      }
    }
  }
}

private fun ReviewCard.intervals(at: Long): Map<ReviewRating, Long> =
  ReviewRating.entries.associateWith { dueAfter(it, at) - at }
