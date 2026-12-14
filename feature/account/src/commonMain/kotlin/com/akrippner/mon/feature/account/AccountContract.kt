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
  /** Offer the sign-in without Google, for a local development server (ADR 9). */
  val devSignIn: Boolean = false,
)

/** Why the last background sync failed. */
enum class SyncProblem {
  Offline,
  Rejected,
  /** This device holds the data of another account than the one signed in. */
  OtherAccount,
}

enum class AccountError {
  Offline,
  SignInRejected,
  SignInFailed,
  SessionExpired,
  OtherAccount,
  Failed,
}

/** A dialog that asks before something that deletes data. */
sealed interface AccountConfirm {
  data object SignOut : AccountConfirm

  data object DeleteAccount : AccountConfirm

  /**
   * Signing in as another account would delete the changes of the previous one that were never
   * synced. Confirming signs in again and deletes them.
   */
  data class ReplaceLocalData(val unsentChanges: Int) : AccountConfirm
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

  /** Sign in as a named dev account, without Google. */
  data class DevSignIn(val name: String) : AccountIntent

  data object SyncNow : AccountIntent

  data object SignOut : AccountIntent

  data object DeleteAccount : AccountIntent

  data object Confirm : AccountIntent

  data object DismissConfirm : AccountIntent
}

sealed interface AccountEffect {
  data object Close : AccountEffect
}
