package com.akrippner.mon.core.domain.review

import com.akrippner.mon.core.model.data.ReviewRating
import com.akrippner.mon.core.model.data.SavedWord
import com.akrippner.mon.core.model.data.SentenceRef
import kotlin.test.Test
import kotlin.test.assertEquals

class ReviewCardTest {
  private val day = 86_400_000L
  private val start = 1_700_000_000_000L

  private val word =
    SavedWord(
      id = "w",
      readingId = "r",
      dictionaryForm = "猫",
      surface = "猫",
      kana = "ねこ",
      gloss = "cat",
      jlpt = null,
      jmdictSeq = null,
      sentence = SentenceRef("猫", 0, 1, 0),
      note = null,
      savedAt = 0,
    )

  @Test
  fun dueAfter_isWhatTheNextReviewWouldSchedule_withoutRecordingIt() {
    val card = ReviewCard(word, state = null)

    assertEquals(start + Fsrs.RELEARN_MS, card.dueAfter(ReviewRating.Again, start))
    assertEquals(start + 3 * day, card.dueAfter(ReviewRating.Good, start))
    // A longer interval for an easier rating.
    val reviewed = ReviewCard(word, Fsrs.next(null, ReviewRating.Good, start))
    val later = start + 3 * day
    val intervals = ReviewRating.entries.map { reviewed.dueAfter(it, later) - later }
    assertEquals(intervals.sorted(), intervals)
  }
}
