package com.akrippner.mon.feature.account

import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.akrippner.mon.core.account.AccountException
import com.akrippner.mon.core.account.AccountFailure
import com.akrippner.mon.core.account.AccountState
import com.akrippner.mon.core.arch.mvi.BaseViewModel
import com.akrippner.mon.core.sync.AccountActions
import com.akrippner.mon.core.sync.LocalDataOfAnotherAccountException
import com.akrippner.mon.core.sync.SyncError
import com.akrippner.mon.core.sync.SyncOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class AccountViewModel(private val accountSync: AccountActions, devSignIn: Boolean = false) :
  BaseViewModel<AccountUiState, AccountIntent, AccountEffect>(
    AccountUiState(devSignIn = devSignIn)
  ) {

  private val log = Logger.withTag("Account")

  /** The sign-in that waits for the user to agree to delete another account's unsent changes. */
  private var replacing: (suspend () -> Unit)? = null

  init {
    viewModelScope.launch {
      combine(accountSync.account, accountSync.observeSyncState()) { account, sync ->
          account to sync
        }
        .collect { (account, sync) ->
          updateState {
            copy(
              isLoading = account == AccountState.Loading,
              isAvailable = account != AccountState.Unavailable,
              isSignedIn = account is AccountState.SignedIn,
              email = (account as? AccountState.SignedIn)?.email,
              pending = sync.pending,
              lastSyncedAt = sync.lastSyncedAt,
              lastSyncProblem =
                when (sync.lastError) {
                  SyncError.Offline.name -> SyncProblem.Offline
                  SyncError.Rejected.name -> SyncProblem.Rejected
                  SyncError.OtherAccount.name -> SyncProblem.OtherAccount
                  else -> null
                },
            )
          }
        }
    }
  }

  override fun onIntent(intent: AccountIntent) {
    when (intent) {
      AccountIntent.Back -> sendEffect(AccountEffect.Close)
      is AccountIntent.GoogleSignInFinished ->
        when (val result = intent.result) {
          is GoogleSignInResult.Token ->
            signIn { discard -> accountSync.signInWithGoogle(result.idToken, discard) }
          GoogleSignInResult.Cancelled -> Unit
          GoogleSignInResult.Failed -> updateState { copy(error = AccountError.SignInFailed) }
        }
      is AccountIntent.DevSignIn -> {
        val name = intent.name.trim()
        if (name.isNotEmpty()) signIn { discard -> accountSync.signInForDevelopment(name, discard) }
      }
      AccountIntent.SyncNow ->
        run {
          when ((accountSync.syncNow() as? SyncOutcome.Failed)?.error) {
            SyncError.Offline -> AccountError.Offline
            SyncError.SignedOut -> AccountError.SessionExpired
            SyncError.OtherAccount -> AccountError.OtherAccount
            SyncError.Rejected -> AccountError.Failed
            null -> null
          }
        }
      AccountIntent.SignOut -> updateState { copy(confirm = AccountConfirm.SignOut) }
      AccountIntent.DeleteAccount -> updateState { copy(confirm = AccountConfirm.DeleteAccount) }
      AccountIntent.DismissConfirm -> {
        replacing = null
        updateState { copy(confirm = null) }
      }
      AccountIntent.Confirm -> {
        val confirm = state.value.confirm ?: return
        updateState { copy(confirm = null) }
        when (confirm) {
          AccountConfirm.SignOut ->
            run {
              accountSync.signOut()
              null
            }
          AccountConfirm.DeleteAccount ->
            run {
              accountSync.deleteAccount()
              null
            }
          is AccountConfirm.ReplaceLocalData -> {
            val signInAgain = replacing
            replacing = null
            if (signInAgain != null) {
              run {
                signInAgain()
                null
              }
            }
          }
        }
      }
    }
  }

  /**
   * Signs in, first without deleting anything: when the device holds unsent changes of another
   * account, the user is asked, and agreeing signs in again with [discard] true.
   */
  private fun signIn(block: suspend (discard: Boolean) -> Unit) {
    run {
      try {
        block(false)
      } catch (e: LocalDataOfAnotherAccountException) {
        replacing = { block(true) }
        updateState { copy(confirm = AccountConfirm.ReplaceLocalData(e.unsentChanges)) }
      }
      null
    }
  }

  /** Runs [block] with the buttons disabled, and shows the error it returns or throws. */
  private fun run(block: suspend () -> AccountError?) {
    if (state.value.isBusy) return
    updateState { copy(isBusy = true, error = null) }
    viewModelScope.launch {
      val error =
        try {
          block()
        } catch (e: CancellationException) {
          throw e
        } catch (e: AccountException) {
          e.failure.toError()
        } catch (e: Exception) {
          log.e(e) { "Account operation failed" }
          AccountError.Failed
        }
      updateState { copy(isBusy = false, error = error) }
    }
  }

  private fun AccountFailure.toError(): AccountError =
    when (this) {
      AccountFailure.Offline -> AccountError.Offline
      AccountFailure.SignInRejected -> AccountError.SignInRejected
      AccountFailure.SessionExpired -> AccountError.SessionExpired
      AccountFailure.NotConfigured,
      AccountFailure.Failed -> AccountError.Failed
    }
}
