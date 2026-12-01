package com.akrippner.mon.core.data.sync

/**
 * One record as sync moves it (ADR 10): its id, the server version ([version]: the version last
 * seen when pushing, the record's version when pulled), when it was last changed, and its data, or
 * null when [deleted].
 */
data class SyncRecord<T>(
  val id: String,
  val version: Long?,
  val updatedAt: Long,
  val deleted: Boolean,
  val data: T?,
)

/** A reading as text only: each device tokenizes it itself. */
data class ReadingPayload(
  val title: String,
  val text: String,
  val translation: String,
  val sourceLanguage: String,
  val translationLanguage: String,
  val createdAt: Long,
)

/** A saved word's snapshot. */
data class SavedWordPayload(
  val readingId: String,
  val dictionaryForm: String,
  val surface: String,
  val kana: String,
  val gloss: String,
  val jlpt: String?,
  val jmdictSeq: Long?,
  val sentenceText: String,
  val wordStart: Int,
  val wordEnd: Int,
  val textOffset: Int,
  val note: String?,
  val savedAt: Long,
)

data class ReviewLogPayload(
  val wordId: String,
  val rating: Int,
  val reviewedAt: Long,
  val durationMs: Long?,
)

/** Records of every synced collection, as one push or one answer. */
data class SyncBatch(
  val readings: List<SyncRecord<ReadingPayload>> = emptyList(),
  val savedWords: List<SyncRecord<SavedWordPayload>> = emptyList(),
  val reviewLogs: List<SyncRecord<ReviewLogPayload>> = emptyList(),
) {
  val size: Int
    get() = readings.size + savedWords.size + reviewLogs.size

  fun isEmpty(): Boolean = size == 0
}

enum class SyncCollection {
  Readings,
  SavedWords,
  ReviewLogs,
}

/** The server kept a pushed change and gave it [version]. */
data class SyncAck(val collection: SyncCollection, val id: String, val version: Long)

/** Where this device is in syncing. */
data class SyncState(
  val deviceId: String,
  /** The account the local data belongs to, or null before the first sign-in. */
  val accountId: String?,
  val cursor: Long,
  val lastSyncedAt: Long?,
  /** The name of the last failure, or null if the last sync worked. */
  val lastError: String?,
  /** Changes not on the server yet. */
  val pending: Int,
)

/** What applying an answer changed that others must react to. */
data class AppliedAnswer(
  /** New or changed readings arrived: they wait for their tokens. */
  val readingsArrived: Boolean
)
