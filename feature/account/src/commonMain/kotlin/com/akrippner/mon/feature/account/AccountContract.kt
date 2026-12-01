package com.akrippner.mon.feature.account

import androidx.compose.runtime.Immutable

@Immutable
data class AccountUiState(
  val isLoading: Boolean = true,
  /** False when this build has no server: there is nothing to sign in to. */
  val isAvailable: Boolean = true,
  val isSignedIn: Boolean = false,
  val email: String? = null,
  /** Changes the server has not got yet. */
  val pending: Int = 0,
  /** Milliseconds since epoch, or null if this device never synced. */
  val lastSyncedAt: Long? = null,
  val lastSyncProblem: SyncProblem? = null,
  /** An operation runs; the buttons wait. */
  val isBusy: Boolean = false,
  val error: AccountError? = null,
  val confirm: AccountConfirm? = null,
)

/** Why the last background sync failed. */
enum class SyncProblem {
  Offline,
  Rejected,
}

enum class AccountError {
  Offline,
  SignInRejected,
  SignInFailed,
  SessionExpired,
  Failed,
}

/** A dialog that asks before something that deletes data. */
enum class AccountConfirm {
  SignOut,
  DeleteAccount,
}

/** What Google's sign-in gave the screen. */
sealed interface GoogleSignInResult {
  data class Token(val idToken: String) : GoogleSignInResult

  data object Cancelled : GoogleSignInResult

  data object Failed : GoogleSignInResult
}

sealed interface AccountIntent {
  data object Back : AccountIntent

  /** The platform's Google sign-in finished. */
  data class GoogleSignInFinished(val result: GoogleSignInResult) : AccountIntent

  data object SyncNow : AccountIntent

  data object SignOut : AccountIntent

  data object DeleteAccount : AccountIntent

  data object Confirm : AccountIntent

  data object DismissConfirm : AccountIntent
}

sealed interface AccountEffect {
  data object Close : AccountEffect
}
