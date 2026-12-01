package com.akrippner.mon.core.sync

import com.akrippner.mon.core.account.AccountManager
import com.akrippner.mon.core.account.AccountState
import com.akrippner.mon.core.data.sync.LocalSyncStore
import com.akrippner.mon.core.data.sync.SyncState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the account screen does: signing in and out together with what that means for the local
 * data. Signing in binds the local data to the account (data of another account is deleted) and
 * syncs; signing out and deleting the account delete the synced data from this device.
 */
class AccountSync(
  private val accounts: AccountManager,
  private val store: LocalSyncStore,
  private val engine: SyncEngine,
  private val scheduler: SyncScheduler,
) {
  val account: StateFlow<AccountState>
    get() = accounts.state

  fun observeSyncState(): Flow<SyncState> = store.observeState()

  /** Signs in with a Google ID token; throws [com.akrippner.mon.core.account.AccountException]. */
  suspend fun signInWithGoogle(idToken: String) {
    val accountId = accounts.signInWithGoogle(idToken)
    store.bindAccount(accountId)
    scheduler.requestSync()
  }

  suspend fun syncNow(): SyncOutcome = engine.sync()

  /**
   * Tries to push what is left, then signs out and deletes the synced data from this device.
   * Changes the server has not got by then are lost; the screen warns about them first.
   */
  suspend fun signOut() {
    engine.sync()
    accounts.signOut()
    store.clearAccountData()
  }

  /** Deletes the account on the server, then the data on this device. */
  suspend fun deleteAccount() {
    accounts.deleteAccount()
    store.clearAccountData()
  }
}
