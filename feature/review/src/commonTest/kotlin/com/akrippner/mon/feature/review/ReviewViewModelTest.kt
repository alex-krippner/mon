package com.akrippner.mon.feature.review

import com.akrippner.mon.core.data.ReadingRepository
import com.akrippner.mon.core.data.ReviewRepository
import com.akrippner.mon.core.domain.review.Fsrs
import com.akrippner.mon.core.domain.review.ObserveReviewQueueUseCase
import com.akrippner.mon.core.domain.review.RecordReviewUseCase
import com.akrippner.mon.core.model.data.Language
import com.akrippner.mon.core.model.data.PendingReading
import com.akrippner.mon.core.model.data.Reading
import com.akrippner.mon.core.model.data.ReadingSummary
import com.akrippner.mon.core.model.data.ReviewItem
import com.akrippner.mon.core.model.data.ReviewLog
import com.akrippner.mon.core.model.data.ReviewRating
import com.akrippner.mon.core.model.data.SavedWord
import com.akrippner.mon.core.model.data.SentenceRef
import com.akrippner.mon.core.model.data.TokenAnalysis
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class ReviewViewModelTest {
  private class FakeReviews(words: List<SavedWord>) : ReviewRepository {
    val words = MutableStateFlow(words)
    val logs = MutableStateFlow(emptyList<ReviewLog>())
    var failure: Exception? = null

    /** When set, a review waits for it before it is stored. */
    var gate: CompletableDeferred<Unit>? = null

    override fun observeItems(): Flow<List<ReviewItem>> =
      combine(words, logs) { words, logs ->
        words.map { w -> ReviewItem(w, logs.filter { it.wordId == w.id }) }
      }

    override suspend fun addReview(
      wordId: String,
      rating: ReviewRating,
      reviewedAt: Long,
      durationMs: Long?,
    ) {
      gate?.await()
      failure?.let { throw it }
      logs.value += ReviewLog("log-${logs.value.size}", wordId, rating, reviewedAt, durationMs)
    }
  }

  private class FakeReadings : ReadingRepository {
    val summaries = MutableStateFlow<List<ReadingSummary>>(emptyList())
    var failure: Exception? = null

    override fun observeReadingSummaries(): Flow<List<ReadingSummary>> {
      val failure = failure ?: return summaries
      return flow { throw failure }
    }

    override suspend fun getReading(readingId: String): Reading? = null

    override fun observeReading(readingId: String): Flow<Reading?> = MutableStateFlow(null)

    override suspend fun addReading(
      title: String,
      text: String,
      translation: String,
      sourceLanguage: Language,
      translationLanguage: Language,
      analysis: TokenAnalysis?,
    ): String = error("Not used here")

    override suspend fun getPendingReadings(): List<PendingReading> = emptyList()

    override suspend fun saveAnalysis(readingId: String, analysis: TokenAnalysis) = false

    override suspend fun deleteReading(readingId: String) = Unit

    override suspend fun recordReadingOpened(readingId: String) = Unit
  }

  private fun word(id: String, readingId: String = "r") =
    SavedWord(
      id = id,
      readingId = readingId,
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

  private fun summary(id: String, title: String) =
    ReadingSummary(
      id = id,
      title = title,
      sourceLanguage = Language.entries.first(),
      translationLanguage = Language.entries.first(),
      tokenCount = 0,
      isTokenized = true,
      createdAt = 0,
    )

  private val readings = FakeReadings()
  private var clock = 1_000_000L

  private fun viewModel(reviews: FakeReviews) =
    ReviewViewModel(
      ObserveReviewQueueUseCase(reviews),
      RecordReviewUseCase(reviews),
      readings,
      { clock },
    )

  @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

  @AfterTest fun tearDown() = Dispatchers.resetMain()

  @Test
  fun ratingAWordRecordsAReviewAndShowsTheNext() = runTest {
    val reviews = FakeReviews(listOf(word("猫"), word("犬")))
    val viewModel = viewModel(reviews)
    assertEquals("猫", viewModel.state.value.current?.word?.id)
    assertEquals(2, viewModel.state.value.dueCount)

    viewModel.onIntent(ReviewIntent.Rate(ReviewRating.Good)) // Not revealed yet: ignored.
    assertEquals(0, reviews.logs.value.size)

    viewModel.onIntent(ReviewIntent.Reveal)
    clock += 4_000
    viewModel.onIntent(ReviewIntent.Rate(ReviewRating.Good))

    assertEquals(ReviewRating.Good, reviews.logs.value.single().rating)
    assertEquals(4_000L, reviews.logs.value.single().durationMs)
    val state = viewModel.state.value
    assertEquals("犬", state.current?.word?.id)
    assertFalse(state.isRevealed)
    assertFalse(state.isSaving)
    assertEquals(1, state.reviewedCount)
    assertEquals(0.5f, state.progress)

    viewModel.onIntent(ReviewIntent.Reveal)
    viewModel.onIntent(ReviewIntent.Rate(ReviewRating.Easy))
    assertNull(viewModel.state.value.current)
    assertEquals(1f, viewModel.state.value.progress)
  }

  @Test
  fun theCardShowsTheReadingTitleAndTheIntervalOfEachRating() = runTest {
    readings.summaries.value = listOf(summary("r", "こころ"))
    val viewModel = viewModel(FakeReviews(listOf(word("猫"))))

    val current = viewModel.state.value.current!!
    assertEquals("こころ", current.readingTitle)
    assertEquals(Fsrs.RELEARN_MS, current.intervals[ReviewRating.Again])
    assertEquals(3 * 86_400_000L, current.intervals[ReviewRating.Good])
  }

  @Test
  fun withoutTheReadingTitlesTheCardStillShows() = runTest {
    readings.failure = IllegalStateException("no titles")
    val viewModel = viewModel(FakeReviews(listOf(word("猫"))))

    assertEquals("猫", viewModel.state.value.current?.word?.id)
    assertNull(viewModel.state.value.current?.readingTitle)
  }

  @Test
  fun whileARatingIsSavedTheButtonsWait() = runTest {
    val reviews = FakeReviews(listOf(word("猫"), word("犬")))
    val gate = CompletableDeferred<Unit>()
    reviews.gate = gate
    val viewModel = viewModel(reviews)
    viewModel.onIntent(ReviewIntent.Reveal)

    viewModel.onIntent(ReviewIntent.Rate(ReviewRating.Good))
    assertTrue(viewModel.state.value.isSaving)
    // Counted at once, so the end screen is right even if the queue moves first.
    assertEquals(1, viewModel.state.value.reviewedCount)
    viewModel.onIntent(ReviewIntent.Rate(ReviewRating.Again)) // A second tap: ignored.

    gate.complete(Unit)
    assertEquals(listOf(ReviewRating.Good), reviews.logs.value.map { it.rating })
    assertFalse(viewModel.state.value.isSaving)
    assertEquals("犬", viewModel.state.value.current?.word?.id)
  }

  @Test
  fun aFailedSaveKeepsTheAnswerAndSaysSo() = runTest {
    val reviews = FakeReviews(listOf(word("猫")))
    reviews.failure = IllegalStateException("disk full")
    val viewModel = viewModel(reviews)
    viewModel.onIntent(ReviewIntent.Reveal)

    viewModel.onIntent(ReviewIntent.Rate(ReviewRating.Good))

    val state = viewModel.state.value
    assertEquals(ReviewError.SaveFailed, state.error)
    assertTrue(state.isRevealed)
    assertFalse(state.isSaving)
    assertEquals(0, state.reviewedCount)
    assertEquals("猫", state.current?.word?.id)

    reviews.words.value = listOf(word("犬")) // Another word comes first, e.g. after a sync.
    assertEquals("犬", viewModel.state.value.current?.word?.id)
    assertNull(viewModel.state.value.error)
  }

  @Test
  fun afterTheLastWordTheNextReviewTimeIsKnown() = runTest {
    val viewModel = viewModel(FakeReviews(listOf(word("猫"))))
    viewModel.onIntent(ReviewIntent.Reveal)

    viewModel.onIntent(ReviewIntent.Rate(ReviewRating.Again))

    assertNull(viewModel.state.value.current)
    assertEquals(Fsrs.RELEARN_MS, viewModel.state.value.nextReviewInMs)
  }

  @Test
  fun showInReadingOpensTheWordsSentence() = runTest {
    val viewModel = viewModel(FakeReviews(listOf(word("猫", readingId = "r7"))))

    viewModel.onIntent(ReviewIntent.ShowInReading)

    assertEquals(ReviewEffect.ShowInReading("r7", "猫"), viewModel.effects.first())
  }
}
