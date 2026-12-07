package com.akrippner.mon.core.account

import com.akrippner.mon.core.network.ApiRequestException
import com.akrippner.mon.core.network.ApiUnavailableException
import com.akrippner.mon.core.network.MonApi
import com.akrippner.mon.core.network.api.model.SessionResponse
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Whether the user is signed in to Mon's server. */
sealed interface AccountState {
  /** The session has not been read yet. */
  data object Loading : AccountState

  /** This build has no server URL: accounts and sync are off. */
  data object Unavailable : AccountState

  data object SignedOut : AccountState

  data class SignedIn(val accountId: String, val email: String?) : AccountState
}

/** Why an account operation failed. */
enum class AccountFailure {
  /** No server is configured. */
  NotConfigured,
  /** The server can't be reached right now; try again later. */
  Offline,
  /** Google's token was refused. */
  SignInRejected,
  /** The session ended (signed out elsewhere, revoked, expired): sign in again. */
  SessionExpired,
  /** The server refused the request for another reason. */
  Failed,
}

class AccountException(val failure: AccountFailure, cause: Throwable? = null) :
  Exception(failure.name, cause)

/**
 * The account session (ADR 9): signs in with a Google ID token, keeps the server's access and
 * refresh tokens in [store], and refreshes the access token when it expires or the server refuses
 * it. Refreshing is serialized, because every refresh token can be used once.
 */
class AccountManager(
  private val api: MonApi?,
  private val store: SessionStore,
  private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
  private val _state = MutableStateFlow<AccountState>(AccountState.Loading)
  val state: StateFlow<AccountState> = _state.asStateFlow()

  private val lock = Mutex()
  private var session: StoredSession? = null
  private var loaded = false

  /** Reads the stored session; called once at start, and by every operation that needs it. */
  suspend fun load() {
    lock.withLock { ensureLoaded() }
  }

  private suspend fun ensureLoaded() {
    if (loaded) return
    session = if (api == null) null else store.load()
    loaded = true
    publish()
  }

  private fun publish() {
    _state.value =
      when {
        api == null -> AccountState.Unavailable
        else ->
          session?.let { AccountState.SignedIn(it.accountId, it.email) } ?: AccountState.SignedOut
      }
  }

  /** Signs in with an ID token from Google and returns the account's id. */
  suspend fun signInWithGoogle(idToken: String): String = signIn { it.signInWithGoogle(idToken) }

  /**
   * Signs in a named account without Google, for local development. A server that does not take it
   * answers 404, which is [AccountFailure.NotConfigured].
   */
  suspend fun signInForDevelopment(name: String): String = signIn { it.signInForDevelopment(name) }

  private suspend fun signIn(request: suspend (MonApi) -> SessionResponse): String {
    val api = api ?: throw AccountException(AccountFailure.NotConfigured)
    val response =
      try {
        request(api)
      } catch (e: ApiRequestException) {
        throw AccountException(
          when {
            e.isUnauthorized -> AccountFailure.SignInRejected
            e.status == 404 -> AccountFailure.NotConfigured
            else -> AccountFailure.Failed
          },
          e,
        )
      } catch (e: ApiUnavailableException) {
        throw AccountException(AccountFailure.Offline, e)
      }
    lock.withLock {
      loaded = true
      replace(response.toStored())
    }
    return response.account.id
  }

  /**
   * Runs [block] with a valid access token. If the server refuses the token, it is refreshed once
   * and [block] runs again. Throws [AccountException] when not signed in or the session is over.
   * Failures of [block] other than a refused token pass through.
   */
  suspend fun <T> authorized(block: suspend (accessToken: String) -> T): T {
    val token = accessToken(forceRefresh = false)
    return try {
      block(token)
    } catch (e: ApiRequestException) {
      if (!e.isUnauthorized) throw e
      block(accessToken(forceRefresh = true, refused = token))
    }
  }

  private suspend fun accessToken(forceRefresh: Boolean, refused: String? = null): String =
    lock.withLock {
      ensureLoaded()
      if (api == null) throw AccountException(AccountFailure.NotConfigured)
      val current = session ?: throw AccountException(AccountFailure.SessionExpired)
      // Another call may have refreshed while this one waited for the lock.
      val stillValid = current.accessTokenExpiresAt - EXPIRY_MARGIN_MS > now()
      val refreshedMeanwhile = refused != null && current.accessToken != refused
      if (refreshedMeanwhile || (!forceRefresh && stillValid)) return current.accessToken
      refresh(api, current).accessToken
    }

  private suspend fun refresh(api: MonApi, current: StoredSession): StoredSession {
    val response =
      try {
        api.refresh(current.refreshToken)
      } catch (e: ApiRequestException) {
        if (e.isUnauthorized) {
          replace(null)
          throw AccountException(AccountFailure.SessionExpired, e)
        }
        throw AccountException(AccountFailure.Failed, e)
      } catch (e: ApiUnavailableException) {
        throw AccountException(AccountFailure.Offline, e)
      }
    val next = response.toStored()
    replace(next)
    return next
  }

  /** Ends the session here and, if the server can be reached, there too. Never throws. */
  suspend fun signOut() {
    val ended =
      lock.withLock {
        ensureLoaded()
        session.also { replace(null) }
      } ?: return
    try {
      api?.signOut(ended.refreshToken)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // The refresh token expires on its own; the device has forgotten it already.
    }
  }

  /** Deletes the account and its synced data on the server, then ends the session. */
  suspend fun deleteAccount() {
    try {
      authorized { token -> api!!.deleteAccount(token) }
    } catch (e: ApiRequestException) {
      throw AccountException(AccountFailure.Failed, e)
    } catch (e: ApiUnavailableException) {
      throw AccountException(AccountFailure.Offline, e)
    }
    lock.withLock { replace(null) }
  }

  private suspend fun replace(next: StoredSession?) {
    session = next
    if (next == null) store.clear() else store.save(next)
    publish()
  }

  private fun SessionResponse.toStored() =
    StoredSession(
      accountId = account.id,
      email = account.email,
      accessToken = accessToken,
      accessTokenExpiresAt = now() + accessTokenExpiresIn * 1000L,
      refreshToken = refreshToken,
    )

  private companion object {
    /** Refresh a little early, so a token does not expire on the way. */
    const val EXPIRY_MARGIN_MS = 30_000L
  }
}
