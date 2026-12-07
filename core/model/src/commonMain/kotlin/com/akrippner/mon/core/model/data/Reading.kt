package com.akrippner.mon.core.model.data

/** The most characters a reading's title can have; the server refuses a longer one. */
const val MAX_TITLE_LENGTH = 1000

data class Reading(
  val id: String,
  val title: String,
  val text: String,
  val translation: String,
  val sourceLanguage: Language,
  val translationLanguage: Language,
  val tokens: List<MonToken>,
  /** False while the reading waits for a tokenizer; [tokens] is empty then. */
  val isTokenized: Boolean,
  val createdAt: Long,
)
