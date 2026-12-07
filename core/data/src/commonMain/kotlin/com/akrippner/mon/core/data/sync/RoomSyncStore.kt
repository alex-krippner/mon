package com.akrippner.mon.core.data.sync

import com.akrippner.mon.core.data.UserRepository
import com.akrippner.mon.core.data.internal.newId
import com.akrippner.mon.core.database.dao.SyncDao
import com.akrippner.mon.core.database.entity.ReadingEntity
import com.akrippner.mon.core.database.entity.ReviewLogEntity
import com.akrippner.mon.core.database.entity.SavedWordEntity
import com.akrippner.mon.core.database.entity.SyncStateEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

internal class RoomSyncStore(
  private val syncDao: SyncDao,
  private val userRepository: UserRepository,
) : LocalSyncStore {

  private suspend fun stateRow(): SyncStateEntity = syncDao.getOrCreateState(newId())

  override suspend fun state(): SyncState =
    stateRow().toState(syncDao.observePendingCount().first())

  override fun observeState(): Flow<SyncState> = flow {
    stateRow()
    emitAll(
      combine(syncDao.observeState().filterNotNull(), syncDao.observePendingCount()) { row, pending
        ->
        row.toState(pending)
      }
    )
  }

  override suspend fun pendingChanges(maxRecords: Int, maxChars: Long): SyncBatch {
    val chosen = mutableListOf<String>()
    var chars = 0L
    for (row in syncDao.dirtyReadings(maxRecords)) {
      if (chosen.isNotEmpty() && chars + row.chars > maxChars) break
      chosen += row.id
      chars += row.chars
    }
    val order = chosen.withIndex().associate { it.value to it.index }
    val readings =
      if (chosen.isEmpty()) emptyList()
      else syncDao.readings(chosen).sortedBy { order[it.id] }.map { it.toSyncRecord() }
    var left = maxRecords - readings.size
    val words =
      if (left > 0) syncDao.dirtySavedWords(left).map { it.toSyncRecord() } else emptyList()
    left -= words.size
    val logs =
      if (left > 0) syncDao.dirtyReviewLogs(left).map { it.toSyncRecord() } else emptyList()
    return SyncBatch(readings, words, logs)
  }

  override suspend fun applyAnswer(
    pushed: SyncBatch,
    acks: List<SyncAck>,
    remote: SyncBatch,
    cursor: Long,
  ): AppliedAnswer {
    val userId = userRepository.currentUserId()
    var readingsArrived = false
    syncDao.inTransaction {
      acknowledge(pushed, acks)
      for (record in remote.readings) if (applyReading(record, userId)) readingsArrived = true
      remote.savedWords.forEach { applySavedWord(it) }
      remote.reviewLogs.forEach { applyReviewLog(it) }
      syncDao.putState(stateRow().copy(cursor = cursor))
    }
    return AppliedAnswer(readingsArrived)
  }

  private suspend fun acknowledge(pushed: SyncBatch, acks: List<SyncAck>) {
    val readings = pushed.readings.associate { it.id to it.updatedAt }
    val words = pushed.savedWords.associate { it.id to it.updatedAt }
    val logs = pushed.reviewLogs.associate { it.id to it.updatedAt }
    for (ack in acks) {
      when (ack.collection) {
        SyncCollection.Readings ->
          readings[ack.id]?.let { syncDao.ackReading(ack.id, it, ack.version) }
        SyncCollection.SavedWords ->
          words[ack.id]?.let { syncDao.ackSavedWord(ack.id, it, ack.version) }
        SyncCollection.ReviewLogs ->
          logs[ack.id]?.let { syncDao.ackReviewLog(ack.id, it, ack.version) }
      }
    }
  }

  /** Returns true when the reading now waits for tokens. */
  private suspend fun applyReading(record: SyncRecord<ReadingPayload>, userId: String): Boolean {
    val version = record.version ?: return false
    val local = syncDao.reading(record.id)
    if (local != null && local.keepsLocal(record)) {
      syncDao.upsertReading(local.copy(syncVersion = version))
      return false
    }
    val data = record.data
    if (record.deleted || data == null) {
      if (local == null) return false
      syncDao.deleteTokens(record.id)
      syncDao.upsertReading(
        local.copy(
          text = "",
          translation = "",
          tokenizedWith = null,
          updatedAt = record.updatedAt,
          deletedAt = local.deletedAt ?: record.updatedAt,
          syncVersion = version,
          dirty = false,
        )
      )
      return false
    }
    // Tokens belong to the text and the language; anything else keeps them.
    val keepsTokens =
      local != null &&
        local.deletedAt == null &&
        local.text == data.text &&
        local.sourceLanguage == data.sourceLanguage
    if (local != null && !keepsTokens) syncDao.deleteTokens(record.id)
    syncDao.upsertReading(
      ReadingEntity(
        id = record.id,
        userId = local?.userId ?: userId,
        title = data.title,
        text = data.text,
        translation = data.translation,
        sourceLanguage = data.sourceLanguage,
        translationLanguage = data.translationLanguage,
        createdAt = data.createdAt,
        updatedAt = record.updatedAt,
        tokenizedWith = if (keepsTokens) local.tokenizedWith else null,
        deletedAt = null,
        syncVersion = version,
        dirty = false,
      )
    )
    return !keepsTokens
  }

  private suspend fun applySavedWord(record: SyncRecord<SavedWordPayload>) {
    val version = record.version ?: return
    val local = syncDao.savedWord(record.id)
    if (local != null && local.keepsLocal(record)) {
      syncDao.upsertSavedWord(local.copy(syncVersion = version))
      return
    }
    val data = record.data
    if (record.deleted || data == null) {
      if (local == null) return
      syncDao.upsertSavedWord(
        local.copy(
          updatedAt = record.updatedAt,
          deletedAt = local.deletedAt ?: record.updatedAt,
          syncVersion = version,
          dirty = false,
        )
      )
      return
    }
    syncDao.deleteOtherWithForm(data.readingId, data.dictionaryForm, record.id)
    syncDao.upsertSavedWord(
      SavedWordEntity(
        id = record.id,
        readingId = data.readingId,
        dictionaryForm = data.dictionaryForm,
        surface = data.surface,
        kana = data.kana,
        gloss = data.gloss,
        jlpt = data.jlpt,
        jmdictSeq = data.jmdictSeq,
        sentenceText = data.sentenceText,
        wordStart = data.wordStart,
        wordEnd = data.wordEnd,
        textOffset = data.textOffset,
        note = data.note,
        savedAt = data.savedAt,
        updatedAt = record.updatedAt,
        deletedAt = null,
        syncVersion = version,
        dirty = false,
      )
    )
  }

  private suspend fun applyReviewLog(record: SyncRecord<ReviewLogPayload>) {
    val version = record.version ?: return
    val local = syncDao.reviewLog(record.id)
    if (local != null && local.keepsLocal(record)) {
      syncDao.upsertReviewLog(local.copy(syncVersion = version))
      return
    }
    val data = record.data
    if (record.deleted || data == null) {
      if (local == null) return
      syncDao.upsertReviewLog(
        local.copy(
          updatedAt = record.updatedAt,
          deletedAt = local.deletedAt ?: record.updatedAt,
          syncVersion = version,
          dirty = false,
        )
      )
      return
    }
    syncDao.upsertReviewLog(
      ReviewLogEntity(
        id = record.id,
        wordId = data.wordId,
        rating = data.rating,
        reviewedAt = data.reviewedAt,
        durationMs = data.durationMs,
        updatedAt = record.updatedAt,
        deletedAt = null,
        syncVersion = version,
        dirty = false,
      )
    )
  }

  override suspend fun recordResult(at: Long, error: String?) {
    val state = stateRow()
    syncDao.putState(
      state.copy(lastSyncedAt = if (error == null) at else state.lastSyncedAt, lastError = error)
    )
  }

  override suspend fun bindAccount(accountId: String): Boolean {
    val state = stateRow()
    return when (state.accountId) {
      accountId -> true
      null -> {
        syncDao.putState(state.copy(accountId = accountId, cursor = 0, lastError = null))
        true
      }
      else -> false
    }
  }

  override suspend fun switchAccount(accountId: String) {
    stateRow()
    syncDao.clearAccountData()
    syncDao.putState(stateRow().copy(accountId = accountId, cursor = 0, lastError = null))
  }

  override suspend fun renewDeviceId() {
    syncDao.putState(stateRow().copy(deviceId = newId()))
  }

  override suspend fun clearAccountData() {
    stateRow()
    syncDao.clearAccountData()
  }
}

/** An unsent local change that is later than the server's record stays (ADR 10). */
private fun ReadingEntity.keepsLocal(remote: SyncRecord<*>): Boolean =
  dirty && !remoteWins(remote.updatedAt, remote.deleted, updatedAt, deletedAt != null)

private fun SavedWordEntity.keepsLocal(remote: SyncRecord<*>): Boolean =
  dirty && !remoteWins(remote.updatedAt, remote.deleted, updatedAt, deletedAt != null)

private fun ReviewLogEntity.keepsLocal(remote: SyncRecord<*>): Boolean =
  dirty && !remoteWins(remote.updatedAt, remote.deleted, updatedAt, deletedAt != null)

private fun SyncStateEntity.toState(pending: Int) =
  SyncState(deviceId, accountId, cursor, lastSyncedAt, lastError, pending)

private fun ReadingEntity.toSyncRecord(): SyncRecord<ReadingPayload> =
  SyncRecord(
    id = id,
    version = syncVersion,
    updatedAt = updatedAt,
    deleted = deletedAt != null,
    data =
      if (deletedAt != null) null
      else
        ReadingPayload(
          title = title,
          text = text,
          translation = translation,
          sourceLanguage = sourceLanguage,
          translationLanguage = translationLanguage,
          createdAt = createdAt,
        ),
  )

private fun SavedWordEntity.toSyncRecord(): SyncRecord<SavedWordPayload> =
  SyncRecord(
    id = id,
    version = syncVersion,
    updatedAt = updatedAt,
    deleted = deletedAt != null,
    data =
      if (deletedAt != null) null
      else
        SavedWordPayload(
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
        ),
  )

private fun ReviewLogEntity.toSyncRecord(): SyncRecord<ReviewLogPayload> =
  SyncRecord(
    id = id,
    version = syncVersion,
    updatedAt = updatedAt,
    deleted = deletedAt != null,
    data =
      if (deletedAt != null) null
      else
        ReviewLogPayload(
          wordId = wordId,
          rating = rating,
          reviewedAt = reviewedAt,
          durationMs = durationMs,
        ),
  )
