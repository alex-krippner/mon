package com.akrippner.mon.core.sync

import com.akrippner.mon.core.data.sync.ReadingPayload
import com.akrippner.mon.core.data.sync.ReviewLogPayload
import com.akrippner.mon.core.data.sync.SavedWordPayload
import com.akrippner.mon.core.data.sync.SyncAck
import com.akrippner.mon.core.data.sync.SyncBatch
import com.akrippner.mon.core.data.sync.SyncCollection
import com.akrippner.mon.core.data.sync.SyncRecord
import com.akrippner.mon.core.network.api.model.AppliedDto
import com.akrippner.mon.core.network.api.model.Collection
import com.akrippner.mon.core.network.api.model.ReadingChange
import com.akrippner.mon.core.network.api.model.ReadingData
import com.akrippner.mon.core.network.api.model.ReadingRecord
import com.akrippner.mon.core.network.api.model.ReviewLogChange
import com.akrippner.mon.core.network.api.model.ReviewLogData
import com.akrippner.mon.core.network.api.model.ReviewLogRecord
import com.akrippner.mon.core.network.api.model.SavedWordChange
import com.akrippner.mon.core.network.api.model.SavedWordData
import com.akrippner.mon.core.network.api.model.SavedWordRecord
import com.akrippner.mon.core.network.api.model.SyncRequest
import com.akrippner.mon.core.network.api.model.SyncResponse

// Between the local records (:core:data) and the contract's DTOs. Tombstones carry no data.

internal fun syncRequest(deviceId: String, cursor: Long, batch: SyncBatch) =
  SyncRequest(
    deviceId = deviceId,
    cursor = cursor,
    readings =
      batch.readings.map {
        ReadingChange(
          id = it.id,
          baseVersion = it.version,
          updatedAt = it.updatedAt,
          deleted = it.deleted,
          data = it.data?.toDto(),
        )
      },
    savedWords =
      batch.savedWords.map {
        SavedWordChange(
          id = it.id,
          baseVersion = it.version,
          updatedAt = it.updatedAt,
          deleted = it.deleted,
          data = it.data?.toDto(),
        )
      },
    reviewLogs =
      batch.reviewLogs.map {
        ReviewLogChange(
          id = it.id,
          baseVersion = it.version,
          updatedAt = it.updatedAt,
          deleted = it.deleted,
          data = it.data?.toDto(),
        )
      },
  )

internal fun SyncResponse.remoteBatch() =
  SyncBatch(
    readings = readings.map { it.toRecord() },
    savedWords = savedWords.map { it.toRecord() },
    reviewLogs = reviewLogs.map { it.toRecord() },
  )

/** Acks of collections this version does not know are dropped. */
internal fun SyncResponse.acks(): List<SyncAck> = applied.mapNotNull { it.toAck() }

private fun AppliedDto.toAck(): SyncAck? {
  val collection =
    when (collection) {
      Collection.READINGS -> SyncCollection.Readings
      Collection.SAVED_WORDS -> SyncCollection.SavedWords
      Collection.REVIEW_LOGS -> SyncCollection.ReviewLogs
      else -> return null
    }
  return SyncAck(collection, id, version)
}

private fun ReadingPayload.toDto() =
  ReadingData(
    title = title,
    text = text,
    translation = translation,
    sourceLanguage = sourceLanguage,
    translationLanguage = translationLanguage,
    createdAt = createdAt,
  )

private fun SavedWordPayload.toDto() =
  SavedWordData(
    readingId = readingId,
    dictionaryForm = dictionaryForm,
    surface = surface,
    kana = kana,
    gloss = gloss,
    jlpt = jlpt,
    jmdictSeq = jmdictSeq,
    sentenceText = sentenceText,
    wordStart = wordStart,
    wordEnd = wordEnd,
    textOffset = textOffset,
    note = note,
    savedAt = savedAt,
  )

private fun ReviewLogPayload.toDto() =
  ReviewLogData(wordId = wordId, rating = rating, reviewedAt = reviewedAt, durationMs = durationMs)

private fun ReadingRecord.toRecord() =
  SyncRecord(
    id = id,
    version = version,
    updatedAt = updatedAt,
    deleted = deleted,
    data =
      data?.let {
        ReadingPayload(
          title = it.title,
          text = it.text,
          translation = it.translation,
          sourceLanguage = it.sourceLanguage,
          translationLanguage = it.translationLanguage,
          createdAt = it.createdAt,
        )
      },
  )

private fun SavedWordRecord.toRecord() =
  SyncRecord(
    id = id,
    version = version,
    updatedAt = updatedAt,
    deleted = deleted,
    data =
      data?.let {
        SavedWordPayload(
          readingId = it.readingId,
          dictionaryForm = it.dictionaryForm,
          surface = it.surface,
          kana = it.kana,
          gloss = it.gloss,
          jlpt = it.jlpt,
          jmdictSeq = it.jmdictSeq,
          sentenceText = it.sentenceText,
          wordStart = it.wordStart,
          wordEnd = it.wordEnd,
          textOffset = it.textOffset,
          note = it.note,
          savedAt = it.savedAt,
        )
      },
  )

private fun ReviewLogRecord.toRecord() =
  SyncRecord(
    id = id,
    version = version,
    updatedAt = updatedAt,
    deleted = deleted,
    data =
      data?.let {
        ReviewLogPayload(
          wordId = it.wordId,
          rating = it.rating,
          reviewedAt = it.reviewedAt,
          durationMs = it.durationMs,
        )
      },
  )
