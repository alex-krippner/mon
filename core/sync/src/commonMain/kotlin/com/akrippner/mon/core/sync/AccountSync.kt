package com.akrippner.mon.core.sync

import com.akrippner.mon.core.account.AccountManager
import com.akrippner.mon.core.account.AccountState
import com.akrippner.mon.core.data.sync.LocalSyncStore
import com.akrippner.mon.core.data.sync.SyncState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The device still holds changes of another account that the server has not got, and signing in
 * would delete them. Ask the user, then sign in again with `discardOtherAccountData = true`.
 */
class LocalDataOfAnotherAccountException(val unsentChanges: Int) :
  Exception("$unsentChanges changes of another account are not synced yet")

/** What the account screen needs; [AccountSync] is the implementation, a fake serves tests. */
interface AccountActions {
  val account: StateFlow<AccountState>

  fun observeSyncState(): Flow<SyncState>

  /**
   * Signs in with a Google ID token. Throws [com.akrippner.mon.core.account.AccountException], or
   * [LocalDataOfAnotherAccountException]: ask the user, then call again with
   * `discardOtherAccountData = true`.
   */
  suspend fun signInWithGoogle(idToken: String, discardOtherAccountData: Boolean = false)

  /** The same for a named dev account, which only a local development server takes (ADR 9). */
  suspend fun signInForDevelopment(name: String, discardOtherAccountData: Boolean = false)

  suspend fun syncNow(): SyncOutcome

  suspend fun signOut()

  suspend fun deleteAccount()
}

/**
 * What the account screen does: signing in and out together with what that means for the local
 * data. Signing in binds the local data to the account and syncs. Data of another account is
 * replaced only when nothing in it would be lost, or the user agreed. Signing out and deleting the
 * account delete the synced data from this device.
 */
class AccountSync(
  private val accounts: AccountManager,
  private val store: LocalSyncStore,
  private val engine: SyncEngine,
  private val scheduler: SyncScheduler,
) : AccountActions {
  override val account: StateFlow<AccountState>
    get() = accounts.state

  override fun observeSyncState(): Flow<SyncState> = store.observeState()

  override suspend fun signInWithGoogle(idToken: String, discardOtherAccountData: Boolean) =
    signIn(discardOtherAccountData) { accounts.signInWithGoogle(idToken) }

  override suspend fun signInForDevelopment(name: String, discardOtherAccountData: Boolean) =
    signIn(discardOtherAccountData) { accounts.signInForDevelopment(name) }

  /**
   * Signs in, then binds the local data to the account. If this device holds the data of another
   * account, it is deleted: silently when the server has all of it, otherwise only with
   * [discardOtherAccountData]. Without it the new session is dropped again and the data stays.
   */
  private suspend fun signIn(discardOtherAccountData: Boolean, session: suspend () -> String) {
    val accountId = session()
    if (!store.bindAccount(accountId)) {
      val unsent = store.state().pending
      if (unsent > 0 && !discardOtherAccountData) {
        accounts.signOut()
        throw LocalDataOfAnotherAccountException(unsent)
      }
      store.switchAccount(accountId)
    }
    store.renewDeviceId()
    scheduler.requestSync()
  }

  override suspend fun syncNow(): SyncOutcome = engine.sync()

  /**
   * Tries to push what is left, then signs out and deletes the synced data from this device.
   * Changes the server has not got by then are lost; the screen warns about them first.
   */
  override suspend fun signOut() {
    engine.sync()
    accounts.signOut()
    store.clearAccountData()
  }

  /** Deletes the account on the server, then the data on this device. */
  override suspend fun deleteAccount() {
    accounts.deleteAccount()
    store.clearAccountData()
  }
}
