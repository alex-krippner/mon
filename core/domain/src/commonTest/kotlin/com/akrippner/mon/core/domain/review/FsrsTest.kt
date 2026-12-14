package com.akrippner.mon.core.domain.review

import com.akrippner.mon.core.model.data.ReviewLog
import com.akrippner.mon.core.model.data.ReviewRating
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FsrsTest {
  private val day = 86_400_000L
  private val start = 1_700_000_000_000L

  private fun log(id: String, rating: ReviewRating, at: Long) =
    ReviewLog(id, "w", rating, at, durationMs = null)

  @Test
  fun aNewWordTakesTheInitialStabilityOfItsFirstRating() {
    val good = Fsrs.next(null, ReviewRating.Good, start)

    assertEquals(3.173, good.stability)
    assertEquals(start + 3 * day, good.due)
    // D0(3) = w4 - e^(w5 * 2) + 1
    assertTrue(abs(good.difficulty - 5.282) < 0.01, "${good.difficulty}")
  }

  @Test
  fun againBringsTheWordBackInTenMinutes() {
    val again = Fsrs.next(null, ReviewRating.Again, start)

    assertEquals(start + Fsrs.RELEARN_MS, again.due)
    assertEquals(1, again.lapses)
  }

  @Test
  fun atTheDesiredRetentionTheIntervalIsTheStability() {
    assertEquals(10, Fsrs.intervalDays(10.0))
    assertTrue(abs(Fsrs.retrievability(10.0, 10.0) - 0.9) < 1e-9)
  }

  @Test
  fun recallingOnTimeGrowsTheStability_forgettingShrinksIt() {
    val first = Fsrs.next(null, ReviewRating.Good, start)

    val good = Fsrs.next(first, ReviewRating.Good, first.due)
    val again = Fsrs.next(first, ReviewRating.Again, first.due)
    val easy = Fsrs.next(first, ReviewRating.Easy, first.due)
    val hard = Fsrs.next(first, ReviewRating.Hard, first.due)

    assertTrue(good.stability > first.stability)
    assertTrue(again.stability < first.stability)
    assertTrue(easy.stability > good.stability && good.stability > hard.stability)
    assertTrue(again.difficulty > good.difficulty && good.difficulty > easy.difficulty)
  }

  @Test
  fun replayingIgnoresTheOrderTheLogsArriveIn() {
    val logs =
      listOf(
        log("a", ReviewRating.Good, start),
        log("b", ReviewRating.Again, start + 3 * day),
        log("c", ReviewRating.Good, start + 3 * day + 600_000),
        log("d", ReviewRating.Easy, start + 10 * day),
      )

    assertEquals(Fsrs.replay(logs), Fsrs.replay(logs.reversed()))
    assertEquals(1, Fsrs.replay(logs)?.lapses)
    assertNull(Fsrs.replay(emptyList()))
  }
}
