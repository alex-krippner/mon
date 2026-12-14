package com.akrippner.mon.core.sync

import co.touchlab.kermit.Logger
import com.akrippner.mon.core.account.AccountManager
import com.akrippner.mon.core.account.AccountState
import com.akrippner.mon.core.data.sync.LocalSyncStore
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * When sync runs in the background: at start, periodically, and soon after a local change. Android
 * hands this to WorkManager, the desktop runs [CoroutineSyncScheduler].
 */
interface SyncScheduler {
  /** Starts background sync; called once, at app start. */
  fun start(scope: CoroutineScope)

  /** Asks for a sync soon, e.g. after a local change or a sign-in. */
  fun requestSync()
}

/** How often sync runs without a reason, and the longest wait after failures. */
val SYNC_INTERVAL: Duration = 15.minutes

/** How long after the last local change a sync starts, so a burst of edits goes in one request. */
val CHANGE_DEBOUNCE: Duration = 5.seconds

/**
 * The wait before retry number [attempt] (1 for the first): 30 seconds, doubling up to
 * [SYNC_INTERVAL], with up to a fifth less at random, so devices that failed together do not retry
 * together.
 */
fun retryDelay(attempt: Int, random: Random = Random.Default): Duration {
  val base = 30.seconds * (1 shl (attempt - 1).coerceIn(0, 10))
  val capped = minOf(base, SYNC_INTERVAL)
  return capped * (1.0 - random.nextDouble(0.0, 0.2))
}

/**
 * Asks [scheduler] for a sync whenever the signed-in user has changes the server has not got, a
 * moment after the last of them, and right after signing in.
 */
@OptIn(FlowPreview::class)
fun CoroutineScope.syncOnChanges(
  scheduler: SyncScheduler,
  accounts: AccountManager,
  store: LocalSyncStore,
) {
  launch {
    accounts.state
      .map { (it as? AccountState.SignedIn)?.accountId }
      .distinctUntilChanged()
      .filter { it != null }
      .collect { scheduler.requestSync() }
  }
  launch {
    // Every new change while signed in, not only the first.
    store
      .observeState()
      .map { it.pending }
      .distinctUntilChanged()
      .filter { it > 0 && accounts.state.value is AccountState.SignedIn }
      .debounce(CHANGE_DEBOUNCE)
      .collect { scheduler.requestSync() }
  }
}

/**
 * Background sync in a coroutine (desktop): at start, every [SYNC_INTERVAL], and on [requestSync];
 * after a failure that may pass, it retries with [retryDelay].
 */
class CoroutineSyncScheduler(
  private val engine: SyncEngine,
  private val accounts: AccountManager,
  private val store: LocalSyncStore,
  private val random: Random = Random.Default,
) : SyncScheduler {
  private val requests = Channel<Unit>(Channel.CONFLATED)
  private val log = Logger.withTag("Sync")

  override fun requestSync() {
    requests.trySend(Unit)
  }

  override fun start(scope: CoroutineScope) {
    scope.syncOnChanges(this, accounts, store)
    scope.launch {
      var failures = 0
      while (true) {
        // An error the engine does not know (the database, say) must not end the loop for good.
        val outcome =
          try {
            engine.sync()
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            log.w(e) { "Sync failed unexpectedly" }
            SyncOutcome.Failed(SyncError.Offline)
          }
        val wait =
          if (outcome is SyncOutcome.Failed && outcome.error.retryable) {
            failures++
            retryDelay(failures, random)
          } else {
            failures = 0
            SYNC_INTERVAL
          }
        withTimeoutOrNull(wait) { requests.receive() }
      }
    }
  }
}
