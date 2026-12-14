package com.akrippner.mon.core.domain.review

import com.akrippner.mon.core.model.data.ReviewLog
import com.akrippner.mon.core.model.data.ReviewRating
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToLong

/** A word's memory state after its reviews (FSRS). */
data class CardState(
  /** Days until recall probability falls to 90 %. */
  val stability: Double,
  /** 1 (easy) to 10 (hard). */
  val difficulty: Double,
  /** Milliseconds since epoch. */
  val lastReview: Long,
  /** When the word should be reviewed next, in milliseconds since epoch. */
  val due: Long,
  /** How many reviews were "Again". */
  val lapses: Int,
)

/**
 * The FSRS-5 scheduler with its default parameters (ADR 11). A word's state is never stored: it is
 * the result of replaying its review logs in order, so logs from several devices merge into one
 * schedule without conflicts. The same logs always give the same state.
 */
object Fsrs {
  /** FSRS-5's default parameters, w0 to w18. */
  val DEFAULT_WEIGHTS =
    doubleArrayOf(
      0.40255,
      1.18385,
      3.173,
      15.69105,
      7.1949,
      0.5345,
      1.4604,
      0.0046,
      1.54575,
      0.1192,
      1.01925,
      1.9395,
      0.11,
      0.29605,
      2.2698,
      0.2315,
      2.9898,
      0.51655,
      0.6621,
    )

  /** The recall probability at which a word is due. */
  const val DESIRED_RETENTION = 0.9
  private const val DECAY = -0.5
  private const val FACTOR = 19.0 / 81.0
  private const val DAY_MS = 86_400_000L

  /** A forgotten word comes back the same session. */
  const val RELEARN_MS = 10 * 60_000L
  private const val MAX_INTERVAL_DAYS = 36_500L

  private val w = DEFAULT_WEIGHTS

  /** The state after [logs], oldest first; null for a word never reviewed. */
  fun replay(logs: List<ReviewLog>): CardState? =
    logs.sortedWith(compareBy({ it.reviewedAt }, { it.id })).fold(null as CardState?) { state, log
      ->
      next(state, log.rating, log.reviewedAt)
    }

  /** The state after one more review. */
  fun next(state: CardState?, rating: ReviewRating, at: Long): CardState {
    val g = rating.value
    if (state == null) {
      val stability = initialStability(g)
      return CardState(
        stability = stability,
        difficulty = initialDifficulty(g),
        lastReview = at,
        due = due(at, rating, stability),
        lapses = if (rating == ReviewRating.Again) 1 else 0,
      )
    }
    val elapsedDays = (at - state.lastReview).coerceAtLeast(0) / DAY_MS.toDouble()
    val stability =
      if (elapsedDays < 1.0) {
        // Reviewed again the same day: the short-term formula.
        state.stability * exp(w[17] * (g - 3 + w[18]))
      } else {
        val r = retrievability(elapsedDays, state.stability)
        if (rating == ReviewRating.Again) forgetStability(state, r)
        else recallStability(state, r, rating)
      }
    return CardState(
      stability = stability.coerceAtLeast(0.01),
      difficulty = nextDifficulty(state.difficulty, g),
      lastReview = at,
      due = due(at, rating, stability),
      lapses = state.lapses + if (rating == ReviewRating.Again) 1 else 0,
    )
  }

  /** The probability of recalling a word [elapsedDays] after its last review. */
  fun retrievability(elapsedDays: Double, stability: Double): Double =
    (1 + FACTOR * elapsedDays / stability).pow(DECAY)

  /** Days until the recall probability falls to [DESIRED_RETENTION]; at least one. */
  fun intervalDays(stability: Double): Long =
    (stability / FACTOR * (DESIRED_RETENTION.pow(1 / DECAY) - 1))
      .roundToLong()
      .coerceIn(1, MAX_INTERVAL_DAYS)

  private fun due(at: Long, rating: ReviewRating, stability: Double): Long =
    if (rating == ReviewRating.Again) at + RELEARN_MS else at + intervalDays(stability) * DAY_MS

  private fun initialStability(g: Int) = w[g - 1].coerceAtLeast(0.1)

  private fun initialDifficulty(g: Int) = (w[4] - exp(w[5] * (g - 1)) + 1).coerceIn(1.0, 10.0)

  private fun nextDifficulty(d: Double, g: Int): Double {
    val delta = -w[6] * (g - 3)
    val damped = d + delta * (10 - d) / 9
    // Mean reversion towards the difficulty of an "Easy" first answer.
    return (w[7] * initialDifficulty(4) + (1 - w[7]) * damped).coerceIn(1.0, 10.0)
  }

  private fun recallStability(state: CardState, r: Double, rating: ReviewRating): Double {
    val hardPenalty = if (rating == ReviewRating.Hard) w[15] else 1.0
    val easyBonus = if (rating == ReviewRating.Easy) w[16] else 1.0
    return state.stability *
      (exp(w[8]) *
        (11 - state.difficulty) *
        state.stability.pow(-w[9]) *
        (exp(w[10] * (1 - r)) - 1) *
        hardPenalty *
        easyBonus + 1)
  }

  private fun forgetStability(state: CardState, r: Double): Double =
    minOf(
      w[11] *
        state.difficulty.pow(-w[12]) *
        ((state.stability + 1).pow(w[13]) - 1) *
        exp(w[14] * (1 - r)),
      state.stability,
    )
}
