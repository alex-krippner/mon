package com.akrippner.mon.core.data.sync

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.akrippner.mon.core.data.RoomReadingRepository
import com.akrippner.mon.core.data.RoomVocabularyRepository
import com.akrippner.mon.core.data.UserRepository
import com.akrippner.mon.core.database.MonDatabase
import com.akrippner.mon.core.database.MonDatabaseConstructor
import com.akrippner.mon.core.model.data.Language
import com.akrippner.mon.core.model.data.MAX_TITLE_LENGTH
import com.akrippner.mon.core.model.data.MonToken
import com.akrippner.mon.core.model.data.NewSavedWord
import com.akrippner.mon.core.model.data.SentenceRef
import com.akrippner.mon.core.model.data.TokenAnalysis
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class RoomSyncStoreTest {
  private val db: MonDatabase =
    Room.inMemoryDatabaseBuilder<MonDatabase>(factory = MonDatabaseConstructor::initialize)
      .setDriver(BundledSQLiteDriver())
      .build()
  private val users = UserRepository(db.getUserDao())
  private val readings = RoomReadingRepository(db.getReadingDao(), db.getReadingUsageDao(), users)
  private val vocabulary = RoomVocabularyRepository(db.getSavedWordDao(), users)
  private val store = RoomSyncStore(db.getSyncDao(), users)

  @AfterTest fun close() = db.close()

  private suspend fun addReading(text: String = "猫が好き。", tokens: Boolean = true): String =
    readings.addReading(
      title = "T",
      text = text,
      translation = "",
      sourceLanguage = Language.JAPANESE,
      translationLanguage = Language.ENGLISH,
      analysis =
        if (tokens) TokenAnalysis(listOf(MonToken(text, text, "", emptyList())), "test@1") else null,
    )

  private suspend fun saveWord(readingId: String, form: String = "猫") =
    vocabulary.save(
      NewSavedWord(readingId, form, form, "ねこ", "cat", null, null, SentenceRef(form, 0, 1, 0))
    )

  private fun remoteReading(
    id: String,
    version: Long,
    at: Long,
    text: String = "犬",
    deleted: Boolean = false,
  ) =
    SyncRecord(
      id,
      version,
      at,
      deleted,
      if (deleted) null else ReadingPayload("Remote", text, "", "ja", "en", 1),
    )

  @Test
  fun newDataIsPending_andAnAckMakesItClean() = runTest {
    val readingId = addReading()
    saveWord(readingId)

    val pushed = store.pendingChanges(maxRecords = 100, maxChars = 1_000_000)
    assertEquals(listOf(readingId), pushed.readings.map { it.id })
    assertEquals(1, pushed.savedWords.size)
    assertEquals(2, store.state().pending)

    store.applyAnswer(
      pushed,
      listOf(
        SyncAck(SyncCollection.Readings, readingId, 1),
        SyncAck(SyncCollection.SavedWords, pushed.savedWords.single().id, 2),
      ),
      SyncBatch(),
      cursor = 2,
    )

    assertEquals(0, store.state().pending)
    assertEquals(2, store.state().cursor)
    assertEquals(1L, db.getSyncDao().reading(readingId)?.syncVersion)
  }

  @Test
  fun aChangeMadeWhileThePushWasUnderwayStaysPending() = runTest {
    val readingId = addReading()
    val word = saveWord(readingId)
    val pushed = store.pendingChanges(100, 1_000_000)

    vocabulary.setNote(word.id, "changed meanwhile")
    store.applyAnswer(
      pushed,
      listOf(SyncAck(SyncCollection.SavedWords, word.id, 7)),
      SyncBatch(),
      cursor = 7,
    )

    val row = db.getSyncDao().savedWord(word.id)!!
    assertTrue(row.dirty)
    assertEquals(7L, row.syncVersion)
  }

  @Test
  fun largeReadingsGoOneAtATime() = runTest {
    addReading("あ".repeat(600))
    addReading("い".repeat(600))

    val batch = store.pendingChanges(maxRecords = 100, maxChars = 1000)

    assertEquals(1, batch.readings.size)
  }

  @Test
  fun aPulledReadingArrivesWithoutTokens() = runTest {
    val applied =
      store.applyAnswer(SyncBatch(), emptyList(), SyncBatch(listOf(remoteReading("r9", 3, 10))), 3)

    assertTrue(applied.readingsArrived)
    assertEquals(listOf("r9"), readings.getPendingReadings().map { it.id })
    assertEquals(0, store.state().pending) // Nothing to push back.
  }

  @Test
  fun aPulledEditOfTheTitleKeepsTheTokens() = runTest {
    val readingId = addReading("犬")
    store.applyAnswer(
      store.pendingChanges(100, 1_000_000),
      listOf(SyncAck(SyncCollection.Readings, readingId, 1)),
      SyncBatch(),
      1,
    )

    val applied =
      store.applyAnswer(
        SyncBatch(),
        emptyList(),
        SyncBatch(listOf(remoteReading(readingId, 2, Long.MAX_VALUE / 2))),
        2,
      )

    assertFalse(applied.readingsArrived)
    assertTrue(readings.getReading(readingId)!!.isTokenized)
    assertEquals("Remote", readings.getReading(readingId)!!.title)
  }

  @Test
  fun aLaterLocalChangeWinsOverAnOlderRemoteOne() = runTest {
    val readingId = addReading()
    val word = saveWord(readingId)
    vocabulary.setNote(word.id, "mine")
    val local = db.getSyncDao().savedWord(word.id)!!
    val older =
      SyncRecord(
        word.id,
        5L,
        local.updatedAt - 1000,
        false,
        SavedWordPayload(readingId, "猫", "猫", "ねこ", "cat", null, null, "猫", 0, 1, 0, "theirs", 1),
      )

    store.applyAnswer(SyncBatch(), emptyList(), SyncBatch(savedWords = listOf(older)), 5)

    val row = db.getSyncDao().savedWord(word.id)!!
    assertEquals("mine", row.note)
    assertTrue(row.dirty)
    assertEquals(5L, row.syncVersion) // Seen, so the next push is not a conflict.
  }

  @Test
  fun aRemoteDeleteOfAReadingDropsItsText() = runTest {
    val readingId = addReading()
    store.applyAnswer(
      store.pendingChanges(100, 1_000_000),
      listOf(SyncAck(SyncCollection.Readings, readingId, 1)),
      SyncBatch(),
      1,
    )

    store.applyAnswer(
      SyncBatch(),
      emptyList(),
      SyncBatch(listOf(remoteReading(readingId, 2, Long.MAX_VALUE / 2, deleted = true))),
      2,
    )

    assertNull(readings.getReading(readingId))
    assertEquals("", db.getSyncDao().reading(readingId)?.text)
    assertEquals(emptyList(), db.getReadingDao().getTokens(readingId))
  }

  @Test
  fun switchingAccountsClearsTheOldData() = runTest {
    addReading()
    assertTrue(store.bindAccount("a"))
    assertEquals(1, readings.observeReadingSummaries().first().size) // Joins the first account.

    store.switchAccount("b")

    assertEquals(0, readings.observeReadingSummaries().first().size)
    assertEquals("b", store.state().accountId)
  }

  @Test
  fun bindingToAnotherAccountChangesNothing() = runTest {
    addReading()
    store.bindAccount("a")
    val device = store.state().deviceId

    assertFalse(store.bindAccount("b"))

    assertEquals("a", store.state().accountId)
    assertEquals(device, store.state().deviceId)
    assertEquals(1, readings.observeReadingSummaries().first().size)
  }

  @Test
  fun aTitleThatTheServerWouldRefuseIsCut() = runTest {
    val id =
      readings.addReading(
        title = "あ".repeat(MAX_TITLE_LENGTH + 50),
        text = "猫。",
        translation = "",
        sourceLanguage = Language.JAPANESE,
        translationLanguage = Language.ENGLISH,
        analysis = null,
      )

    assertEquals(MAX_TITLE_LENGTH, readings.observeReadingSummaries().first().single().title.length)
    assertEquals(id, readings.observeReadingSummaries().first().single().id)
  }

  @Test
  fun renewingTheDeviceIdKeepsTheAccountAndTheData() = runTest {
    addReading()
    store.bindAccount("a")
    val before = store.state()

    store.renewDeviceId()

    val after = store.state()
    assertNotEquals(before.deviceId, after.deviceId)
    assertEquals(before.accountId, after.accountId)
    assertEquals(before.cursor, after.cursor)
    assertEquals(before.pending, after.pending)
    assertEquals(1, readings.observeReadingSummaries().first().size)
  }

  @Test
  fun theSameWordSavedTwiceGetsTheSameId() = runTest {
    val readingId = addReading()
    val first = saveWord(readingId)
    vocabulary.remove(first.id)

    val again = saveWord(readingId)

    assertEquals(first.id, again.id)
  }

  private fun remoteWord(
    id: String,
    readingId: String,
    at: Long,
    note: String? = "theirs",
    deleted: Boolean = false,
  ) =
    SyncRecord(
      id,
      5L,
      at,
      deleted,
      if (deleted) null
      else SavedWordPayload(readingId, "猫", "猫", "ねこ", "cat", null, null, "猫", 0, 1, 0, note, 1),
    )

  @Test
  fun aLaterRemoteChangeReplacesAnUnsentLocalOne() = runTest {
    val readingId = addReading()
    val word = saveWord(readingId)
    vocabulary.setNote(word.id, "mine")
    val local = db.getSyncDao().savedWord(word.id)!!

    store.applyAnswer(
      SyncBatch(),
      emptyList(),
      SyncBatch(savedWords = listOf(remoteWord(word.id, readingId, local.updatedAt + 1000))),
      5,
    )

    val row = db.getSyncDao().savedWord(word.id)!!
    assertEquals("theirs", row.note)
    assertFalse(row.dirty)
  }

  @Test
  fun aRemoteDeleteBeatsALocalEditMadeAtTheSameTime() = runTest {
    val readingId = addReading()
    val word = saveWord(readingId)
    vocabulary.setNote(word.id, "mine")
    val local = db.getSyncDao().savedWord(word.id)!!

    store.applyAnswer(
      SyncBatch(),
      emptyList(),
      SyncBatch(
        savedWords = listOf(remoteWord(word.id, readingId, local.updatedAt, deleted = true))
      ),
      5,
    )

    val row = db.getSyncDao().savedWord(word.id)!!
    assertTrue(row.deletedAt != null)
    assertFalse(row.dirty)
    assertEquals(0, db.getSavedWordDao().observeCount(readingId).first())
  }

  @Test
  fun aRemoteEditMadeAfterALocalDeleteBringsTheWordBack() = runTest {
    val readingId = addReading()
    val word = saveWord(readingId)
    vocabulary.remove(word.id)
    val local = db.getSyncDao().savedWord(word.id)!!

    store.applyAnswer(
      SyncBatch(),
      emptyList(),
      SyncBatch(savedWords = listOf(remoteWord(word.id, readingId, local.updatedAt + 1000))),
      5,
    )

    assertNull(db.getSyncDao().savedWord(word.id)!!.deletedAt)
    assertEquals(1, db.getSavedWordDao().observeCount(readingId).first())
  }

  @Test
  fun aSavedWordThatArrivesBeforeItsReadingStaysHiddenUntilTheReadingComes() = runTest {
    val remote = remoteWord("w-late", "r-late", 10)
    store.applyAnswer(SyncBatch(), emptyList(), SyncBatch(savedWords = listOf(remote)), 5)
    assertEquals(0, db.getSavedWordDao().observeCount("r-late").first())

    store.applyAnswer(
      SyncBatch(),
      emptyList(),
      SyncBatch(listOf(remoteReading("r-late", 6, 10))),
      6,
    )

    assertEquals(1, db.getSavedWordDao().observeCount("r-late").first())
  }
}
