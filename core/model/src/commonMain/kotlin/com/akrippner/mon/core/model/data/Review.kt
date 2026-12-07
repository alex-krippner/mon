package com.akrippner.mon.core.model.data

/**
 * How well the user remembered a word, FSRS's four grades. [value] is what is stored and synced.
 */
enum class ReviewRating(val value: Int) {
  Again(1),
  Hard(2),
  Good(3),
  Easy(4);

  companion object {
    fun of(value: Int): ReviewRating? = entries.firstOrNull { it.value == value }
  }
}

/** One review of a saved word. Logs are never changed; a word's schedule is computed from them. */
data class ReviewLog(
  val id: String,
  val wordId: String,
  val rating: ReviewRating,
  /** Milliseconds since epoch. */
  val reviewedAt: Long,
  val durationMs: Long?,
)

/** A saved word with its review history, oldest first. */
data class ReviewItem(val word: SavedWord, val logs: List<ReviewLog>)
