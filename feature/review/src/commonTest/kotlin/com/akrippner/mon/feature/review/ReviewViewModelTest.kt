package com.akrippner.mon.feature.review

import com.akrippner.mon.core.data.ReviewRepository
import com.akrippner.mon.core.domain.review.ObserveReviewQueueUseCase
import com.akrippner.mon.core.domain.review.RecordReviewUseCase
import com.akrippner.mon.core.model.data.ReviewItem
import com.akrippner.mon.core.model.data.ReviewLog
import com.akrippner.mon.core.model.data.ReviewRating
import com.akrippner.mon.core.model.data.SavedWord
import com.akrippner.mon.core.model.data.SentenceRef
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class ReviewViewModelTest {
  private class FakeReviews(words: List<SavedWord>) : ReviewRepository {
    val words = MutableStateFlow(words)
    val logs = MutableStateFlow(emptyList<ReviewLog>())

    override fun observeItems(): Flow<List<ReviewItem>> =
      logs.map { logs -> words.value.map { w -> ReviewItem(w, logs.filter { it.wordId == w.id }) } }

    override suspend fun addReview(
      wordId: String,
      rating: ReviewRating,
      reviewedAt: Long,
      durationMs: Long?,
    ) {
      logs.value += ReviewLog("log-${logs.value.size}", wordId, rating, reviewedAt, durationMs)
    }
  }

  private fun word(id: String) =
    SavedWord(
      id = id,
      readingId = "r",
      dictionaryForm = id,
      surface = id,
      kana = "かな",
      gloss = "gloss",
      jlpt = null,
      jmdictSeq = null,
      sentence = SentenceRef(id, 0, id.length, 0),
      note = null,
      savedAt = 0,
    )

  @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

  @AfterTest fun tearDown() = Dispatchers.resetMain()

  @Test
  fun ratingAWordRecordsAReviewAndShowsTheNext() = runTest {
    val reviews = FakeReviews(listOf(word("猫"), word("犬")))
    var clock = 1_000_000L
    val viewModel =
      ReviewViewModel(ObserveReviewQueueUseCase(reviews), RecordReviewUseCase(reviews), { clock })
    assertEquals("猫", viewModel.state.value.current?.id)
    assertEquals(2, viewModel.state.value.dueCount)

    viewModel.onIntent(ReviewIntent.Rate(ReviewRating.Good)) // Not revealed yet: ignored.
    assertEquals(0, reviews.logs.value.size)

    viewModel.onIntent(ReviewIntent.Reveal)
    clock += 4_000
    viewModel.onIntent(ReviewIntent.Rate(ReviewRating.Good))

    assertEquals(ReviewRating.Good, reviews.logs.value.single().rating)
    assertEquals(4_000L, reviews.logs.value.single().durationMs)
    assertEquals("犬", viewModel.state.value.current?.id)
    assertFalse(viewModel.state.value.isRevealed)
    assertEquals(1, viewModel.state.value.reviewedCount)

    viewModel.onIntent(ReviewIntent.Reveal)
    viewModel.onIntent(ReviewIntent.Rate(ReviewRating.Easy))
    assertNull(viewModel.state.value.current)
  }
}
