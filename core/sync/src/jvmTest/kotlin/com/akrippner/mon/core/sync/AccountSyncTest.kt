package com.akrippner.mon.core.sync

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.akrippner.mon.core.account.AccountManager
import com.akrippner.mon.core.account.AccountState
import com.akrippner.mon.core.account.SessionStore
import com.akrippner.mon.core.account.StoredSession
import com.akrippner.mon.core.data.ReadingRepository
import com.akrippner.mon.core.data.di.newDataModule
import com.akrippner.mon.core.data.sync.LocalSyncStore
import com.akrippner.mon.core.database.MonDatabase
import com.akrippner.mon.core.database.MonDatabaseConstructor
import com.akrippner.mon.core.model.data.Language
import com.akrippner.mon.core.network.createMonApi
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** Signing in and out on one device, and what it means for the data on it (ADR 9, ADR 10). */
class AccountSyncTest {
  private val server = FakeMonServer()
  private val db: MonDatabase =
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
  private val readings: ReadingRepository = koin.get()
  private val store: LocalSyncStore = koin.get()
  private val api = createMonApi(server.engine, "https://mon.test")
  private val accounts = AccountManager(api, MemorySessions())
  private val scheduler = CountingScheduler()
  private val accountSync =
    AccountSync(accounts, store, SyncEngine(api, accounts, store, {}), scheduler)

  @AfterTest
  fun close() {
    koin.close()
    db.close()
  }

  private class MemorySessions : SessionStore {
    private var session: StoredSession? = null

    override suspend fun load() = session

    override suspend fun save(session: StoredSession) {
      this.session = session
    }

    override suspend fun clear() {
      session = null
    }
  }

  private class CountingScheduler : SyncScheduler {
    var requests = 0

    override fun start(scope: CoroutineScope) = Unit

    override fun requestSync() {
      requests++
    }
  }

  private suspend fun addReading() =
    readings.addReading("T", "私は先生。", "", Language.JAPANESE, Language.ENGLISH, analysis = null)

  private suspend fun readingCount() = readings.observeReadingSummaries().first().size

  @Test
  fun theDevSignInBindsTheLocalDataToTheAccountAndAsksForASync() = runTest {
    addReading() // Made before any sign-in: it joins the first account.

    accountSync.signInForDevelopment("alex")

    assertEquals("dev-alex", store.state().accountId)
    assertEquals(AccountState.SignedIn("dev-alex", null), accounts.state.value)
    assertEquals(1, scheduler.requests)
    assertEquals(1, readingCount())
  }

  // The server leaves a device's own records out of what it sends back. A device that signs out and
  // in again has lost them locally, so it must not look like the device that wrote them.
  @Test
  fun aDeviceThatSignsInAgainGetsItsOwnEarlierRecordsBack() = runTest {
    accountSync.signInForDevelopment("alex")
    addReading()
    assertEquals(SyncOutcome.Done, accountSync.syncNow())
    val before = store.state().deviceId
    accountSync.signOut()
    assertEquals(0, readingCount())

    accountSync.signInForDevelopment("alex")
    assertEquals(SyncOutcome.Done, accountSync.syncNow())

    assertNotEquals(before, store.state().deviceId)
    assertEquals(1, readingCount())
  }

  @Test
  fun anotherAccountIsRefusedWhileChangesWouldBeLost() = runTest {
    accountSync.signInForDevelopment("alex")
    addReading()
    accounts.signOut() // The session ends (say it expired); the data stays, unsent.

    val refused =
      assertFailsWith<LocalDataOfAnotherAccountException> {
        accountSync.signInForDevelopment("sam")
      }

    assertEquals(1, refused.unsentChanges)
    assertEquals(AccountState.SignedOut, accounts.state.value) // The new session was dropped.
    assertEquals("dev-alex", store.state().accountId)
    assertEquals(1, readingCount())
  }

  @Test
  fun theUserCanChooseToDiscardTheOtherAccountsUnsentChanges() = runTest {
    accountSync.signInForDevelopment("alex")
    addReading()
    accounts.signOut()

    accountSync.signInForDevelopment("sam", discardOtherAccountData = true)

    assertEquals("dev-sam", store.state().accountId)
    assertEquals(0, readingCount())
    assertIs<AccountState.SignedIn>(accounts.state.value)
  }

  @Test
  fun anotherAccountReplacesDataThatIsAllOnTheServerWithoutAsking() = runTest {
    accountSync.signInForDevelopment("alex")
    addReading()
    assertEquals(SyncOutcome.Done, accountSync.syncNow())
    accounts.signOut()

    accountSync.signInForDevelopment("sam")

    assertEquals("dev-sam", store.state().accountId)
    assertEquals(0, readingCount())
  }

  @Test
  fun aSyncNeverRunsOverAnotherAccountsData() = runTest {
    accountSync.signInForDevelopment("alex")
    addReading()
    accounts.signOut()
    accounts.signInForDevelopment("sam") // Around AccountSync, as a bug or a race could.

    val outcome = accountSync.syncNow()

    assertEquals(SyncOutcome.Failed(SyncError.OtherAccount), outcome)
    assertEquals("dev-alex", store.state().accountId)
    assertEquals(1, readingCount())
  }
}
