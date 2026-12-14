package com.akrippner.mon.core.sync

import co.touchlab.kermit.Logger
import com.akrippner.mon.core.account.AccountException
import com.akrippner.mon.core.account.AccountFailure
import com.akrippner.mon.core.account.AccountManager
import com.akrippner.mon.core.account.AccountState
import com.akrippner.mon.core.data.sync.LocalSyncStore
import com.akrippner.mon.core.network.ApiRequestException
import com.akrippner.mon.core.network.ApiUnavailableException
import com.akrippner.mon.core.network.MonApi
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How a sync ended. */
sealed interface SyncOutcome {
  data object Done : SyncOutcome

  /** Nothing to do: not signed in, or no server configured. */
  data object Skipped : SyncOutcome

  data class Failed(val error: SyncError) : SyncOutcome
}

/**
 * Why a sync failed. The name is stored as the last error. [retryable] says whether trying again
 * later can help, without the user doing something first.
 */
enum class SyncError(val retryable: Boolean) {
  /** The server can't be reached; retry later. */
  Offline(retryable = true),
  /** The session ended: the user must sign in again. */
  SignedOut(retryable = false),
  /** The server refused a request; retrying later may help after an update. */
  Rejected(retryable = true),
  /** The data here belongs to another account than the one signed in: sign in again. */
  OtherAccount(retryable = false),
}

/**
 * Runs one sync (ADR 10): pushes the changes the server has not got, in batches, and pulls every
 * page of changes from other devices, until there is nothing left either way. One sync runs at a
 * time; a second call waits and then finds little to do.
 *
 * [onReadingsArrived] runs when pulled readings wait for their tokens.
 */
class SyncEngine(
  private val api: MonApi?,
  private val accounts: AccountManager,
  private val store: LocalSyncStore,
  private val onReadingsArrived: () -> Unit,
  private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
  private val lock = Mutex()
  private val log = Logger.withTag("Sync")

  suspend fun sync(): SyncOutcome =
    lock.withLock {
      accounts.load()
      val signedIn = accounts.state.value as? AccountState.SignedIn
      if (api == null || signedIn == null) return@withLock SyncOutcome.Skipped
      val outcome =
        try {
          if (store.bindAccount(signedIn.accountId)) {
            run(api)
            SyncOutcome.Done
          } else {
            SyncOutcome.Failed(SyncError.OtherAccount)
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: AccountException) {
          SyncOutcome.Failed(
            if (e.failure == AccountFailure.Offline) SyncError.Offline else SyncError.SignedOut
          )
        } catch (e: ApiUnavailableException) {
          SyncOutcome.Failed(SyncError.Offline)
        } catch (e: ApiRequestException) {
          // Never the request body: it holds the user's texts (AGENTS.md).
          log.w { "The server refused a sync: ${e.status} ${e.type}" }
          // A 401 that is left after the token was refreshed once means the account is gone.
          SyncOutcome.Failed(if (e.isUnauthorized) SyncError.SignedOut else SyncError.Rejected)
        }
      store.recordResult(now(), (outcome as? SyncOutcome.Failed)?.error?.name)
      outcome
    }

  private suspend fun run(api: MonApi) {
    var arrived = false
    try {
      repeat(MAX_ROUNDS) {
        val state = store.state()
        val pushed = store.pendingChanges(MAX_RECORDS, MAX_CHARS)
        val request = syncRequest(state.deviceId, state.cursor, pushed)
        val response = accounts.authorized { token -> api.sync(token, request) }
        val applied =
          store.applyAnswer(pushed, response.acks(), response.remoteBatch(), response.cursor)
        if (applied.readingsArrived) arrived = true
        if (pushed.isEmpty() && !response.hasMore) return
      }
      log.w { "Sync stopped after $MAX_ROUNDS rounds" }
    } finally {
      if (arrived) onReadingsArrived()
    }
  }

  private companion object {
    /** The server takes at most 500 changes per request. */
    const val MAX_RECORDS = 500

    /**
     * Characters of reading text per request. A character takes at most 3 bytes in UTF-8 (6 when
     * JSON escapes it), so this stays below the server's 16 MB limit for sync requests; a single
     * larger reading (at most 2 Mi characters) goes alone.
     */
    const val MAX_CHARS = 2_000_000L

    /** A guard against a server that always says there is more. */
    const val MAX_ROUNDS = 1000
  }
}
