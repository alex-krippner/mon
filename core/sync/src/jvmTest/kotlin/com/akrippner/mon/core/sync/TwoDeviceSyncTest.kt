package com.akrippner.mon.core.sync

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.akrippner.mon.core.account.AccountManager
import com.akrippner.mon.core.account.SessionStore
import com.akrippner.mon.core.account.StoredSession
import com.akrippner.mon.core.data.ReadingRepository
import com.akrippner.mon.core.data.VocabularyRepository
import com.akrippner.mon.core.data.di.newDataModule
import com.akrippner.mon.core.data.sync.LocalSyncStore
import com.akrippner.mon.core.database.MonDatabase
import com.akrippner.mon.core.database.MonDatabaseConstructor
import com.akrippner.mon.core.model.data.Language
import com.akrippner.mon.core.model.data.NewSavedWord
import com.akrippner.mon.core.model.data.SavedWord
import com.akrippner.mon.core.model.data.SentenceRef
import com.akrippner.mon.core.network.api.model.Collection
import com.akrippner.mon.core.network.createMonApi
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * Two devices with their own Room database sync through [FakeMonServer]: the "done when" scenarios
 * of M2 (words saved offline reach the other device; the same word edited on both; a delete racing
 * an edit).
 */
class TwoDeviceSyncTest {
  private val server = FakeMonServer(pageRecords = 2)
  private val phone = Device(server)
  private val laptop = Device(server)

  @AfterTest
  fun close() {
    phone.close()
    laptop.close()
  }

  private class MemorySessionStore : SessionStore {
    var session: StoredSession? = null

    override suspend fun load() = session

    override suspend fun save(session: StoredSession) {
      this.session = session
    }

    override suspend fun clear() {
      session = null
    }
  }

  private class Device(server: FakeMonServer) {
    val db: MonDatabase =
      Room.inMemoryDatabaseBuilder<MonDatabase>(factory = MonDatabaseConstructor::initialize)
        .setDriver(BundledSQLiteDriver())
        .build()
    private val koin =
      koinApplication {
          modules(
            newDataModule(),
            module {
              single { db.getUserDao() }
              single { db.getReadingDao() }
              single { db.getReadingUsageDao() }
              single { db.getSavedWordDao() }
              single { db.getReviewLogDao() }
              single { db.getSyncDao() }
            },
          )
        }
        .koin
    val readings: ReadingRepository = koin.get()
    val vocabulary: VocabularyRepository = koin.get()
    val store: LocalSyncStore = koin.get()
    private val api = createMonApi(server.engine, "https://mon.test")
    val accounts = AccountManager(api, MemorySessionStore())
    var readingsArrived = 0
    val engine = SyncEngine(api, accounts, store, { readingsArrived++ })

    suspend fun signIn() {
      store.bindAccount(accounts.signInWithGoogle("google-id-token"))
    }

    suspend fun sync(): SyncOutcome = engine.sync()

    suspend fun addReading(text: String = "私は先生と呼んだ。"): String =
      readings.addReading(
        "Kamakura",
        text,
        "",
        Language.JAPANESE,
        Language.ENGLISH,
        analysis = null,
      )

    suspend fun save(readingId: String, form: String = "先生"): SavedWord =
      vocabulary.save(
        NewSavedWord(
          readingId = readingId,
          dictionaryForm = form,
          surface = form,
          kana = "せんせい",
          gloss = "teacher",
          jlpt = null,
          jmdictSeq = 1L,
          sentence = SentenceRef("私は先生と呼んだ。", 2, 4, 0),
        )
      )

    suspend fun words(): List<SavedWord> = vocabulary.observeGroups().first().flatMap { it.words }

    fun close() {
      koin.close()
      db.close()
    }
  }

  @Test
  fun wordsSavedOfflineAppearOnTheOtherDeviceAfterReconnecting() = runTest {
    phone.signIn()
    laptop.signIn()
    server.online = false
    val readingId = phone.addReading()
    phone.save(readingId, "先生")
    phone.save(readingId, "呼ぶ")
    phone.save(readingId, "私")

    assertEquals(SyncOutcome.Failed(SyncError.Offline), phone.sync())
    assertEquals(4, phone.store.state().pending)

    server.online = true
    assertEquals(SyncOutcome.Done, phone.sync())
    assertEquals(0, phone.store.state().pending)
    assertEquals(SyncOutcome.Done, laptop.sync()) // Several pages: the server sends 2 per page.

    val reading = laptop.readings.getReading(readingId)!!
    assertEquals("私は先生と呼んだ。", reading.text)
    assertEquals(false, reading.isTokenized) // Text only; the laptop tokenizes it itself.
    assertEquals(1, laptop.readingsArrived)
    assertEquals(setOf("先生", "呼ぶ", "私"), laptop.words().map { it.dictionaryForm }.toSet())
    assertEquals(0, laptop.store.state().pending) // What it pulled is not pushed back.
  }

  @Test
  fun theSameWordSavedOnBothDevicesIsOneWord() = runTest {
    phone.signIn()
    laptop.signIn()
    val readingId = phone.addReading()
    phone.sync()
    laptop.sync()

    phone.save(readingId)
    laptop.save(readingId)
    phone.sync()
    laptop.sync()
    phone.sync()

    assertEquals(1, phone.words().size)
    assertEquals(1, laptop.words().size)
    assertEquals(phone.words().single().id, laptop.words().single().id)
  }

  @Test
  fun theSameWordEditedOnTwoDevices_theLaterEditWinsEverywhere() = runTest {
    phone.signIn()
    laptop.signIn()
    val readingId = phone.addReading()
    val word = phone.save(readingId)
    phone.sync()
    laptop.sync()

    // Both edit offline; the laptop's edit is later, but the phone syncs last.
    laptop.db.getSavedWordDao().setNote(word.id, "laptop", now = 2_000_000_000_000)
    phone.db.getSavedWordDao().setNote(word.id, "phone", now = 1_999_999_999_000)
    laptop.sync()
    phone.sync()
    laptop.sync()

    assertEquals("laptop", phone.vocabulary.observeWord(word.id).first()?.note)
    assertEquals("laptop", laptop.vocabulary.observeWord(word.id).first()?.note)
    assertEquals(0, phone.store.state().pending)
    assertEquals(0, laptop.store.state().pending)
  }

  @Test
  fun aDeleteRacingAnEarlierEdit_theDeleteWins() = runTest {
    phone.signIn()
    laptop.signIn()
    val readingId = phone.addReading()
    val word = phone.save(readingId)
    phone.sync()
    laptop.sync()

    phone.db.getSavedWordDao().setNote(word.id, "edited", now = 1_999_999_999_000)
    laptop.db.getSavedWordDao().remove(word.id, now = 2_000_000_000_000)
    phone.sync() // The edit reaches the server first...
    laptop.sync() // ...the later delete still wins...
    phone.sync() // ...and reaches the phone.

    assertNull(phone.vocabulary.observeWord(word.id).first())
    assertNull(laptop.vocabulary.observeWord(word.id).first())
    assertEquals(true, server.deleted(Collection.SAVED_WORDS, word.id))
  }

  @Test
  fun anEditRacingAnEarlierDelete_theEditWins() = runTest {
    phone.signIn()
    laptop.signIn()
    val readingId = phone.addReading()
    val word = phone.save(readingId)
    phone.sync()
    laptop.sync()

    laptop.db.getSavedWordDao().remove(word.id, now = 1_999_999_999_000)
    phone.db.getSavedWordDao().setNote(word.id, "keep it", now = 2_000_000_000_000)
    laptop.sync()
    phone.sync() // Its edit is later than the delete the server holds.
    laptop.sync()

    assertEquals("keep it", phone.vocabulary.observeWord(word.id).first()?.note)
    assertEquals("keep it", laptop.vocabulary.observeWord(word.id).first()?.note)
  }

  @Test
  fun deletingAReadingRemovesItAndItsWordsOnTheOtherDevice() = runTest {
    phone.signIn()
    laptop.signIn()
    val readingId = phone.addReading()
    phone.save(readingId)
    phone.sync()
    laptop.sync()
    assertEquals(1, laptop.words().size)

    phone.readings.deleteReading(readingId)
    phone.sync()
    laptop.sync()

    assertNull(laptop.readings.getReading(readingId))
    assertEquals(emptyList(), laptop.words())
  }

  @Test
  fun aSecondSyncWithNothingNewChangesNothing() = runTest {
    phone.signIn()
    phone.addReading()
    phone.sync()
    val cursor = phone.store.state().cursor

    assertEquals(SyncOutcome.Done, phone.sync())
    assertEquals(cursor, phone.store.state().cursor)
    assertTrue(phone.store.state().lastSyncedAt != null)
  }

  @Test
  fun withoutAnAccountSyncDoesNothing() = runTest {
    phone.addReading()

    assertEquals(SyncOutcome.Skipped, phone.sync())
    assertEquals(1, phone.store.state().pending)
  }
}
