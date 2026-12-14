package com.akrippner.mon.feature.account

import com.akrippner.mon.core.account.AccountException
import com.akrippner.mon.core.account.AccountFailure
import com.akrippner.mon.core.account.AccountState
import com.akrippner.mon.core.data.sync.SyncState
import com.akrippner.mon.core.sync.AccountActions
import com.akrippner.mon.core.sync.LocalDataOfAnotherAccountException
import com.akrippner.mon.core.sync.SyncError
import com.akrippner.mon.core.sync.SyncOutcome
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class AccountViewModelTest {
  private class FakeActions : AccountActions {
    override val account = MutableStateFlow<AccountState>(AccountState.SignedOut)
    val sync = MutableStateFlow(SyncState("device", null, 0, null, null, 0))

    /** Unsent changes of another account: a sign-in without `discard` is refused. */
    var unsentOfOtherAccount = 0
    var failure: AccountFailure? = null
    var syncOutcome: SyncOutcome = SyncOutcome.Done
    val signIns = mutableListOf<Pair<String, Boolean>>()

    override fun observeSyncState(): Flow<SyncState> = sync

    private fun signIn(how: String, discard: Boolean) {
      signIns += how to discard
      failure?.let { throw AccountException(it) }
      if (unsentOfOtherAccount > 0 && !discard) {
        throw LocalDataOfAnotherAccountException(unsentOfOtherAccount)
      }
      account.value = AccountState.SignedIn("account", null)
    }

    override suspend fun signInWithGoogle(idToken: String, discardOtherAccountData: Boolean) =
      signIn("google:$idToken", discardOtherAccountData)

    override suspend fun signInForDevelopment(name: String, discardOtherAccountData: Boolean) =
      signIn("dev:$name", discardOtherAccountData)

    override suspend fun syncNow() = syncOutcome

    override suspend fun signOut() {
      account.value = AccountState.SignedOut
    }

    override suspend fun deleteAccount() {
      account.value = AccountState.SignedOut
    }
  }

  private val actions = FakeActions()

  @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

  @AfterTest fun tearDown() = Dispatchers.resetMain()

  private fun viewModel(devSignIn: Boolean = false) = AccountViewModel(actions, devSignIn)

  private fun google(token: String = "t") =
    AccountIntent.GoogleSignInFinished(GoogleSignInResult.Token(token))

  @Test
  fun theDevSignInIsOfferedOnlyWhenEnabled() {
    assertFalse(viewModel().state.value.devSignIn)
    assertTrue(viewModel(devSignIn = true).state.value.devSignIn)
  }

  @Test
  fun aDevSignInSignsInTheTrimmedName() {
    val viewModel = viewModel(devSignIn = true)

    viewModel.onIntent(AccountIntent.DevSignIn("  alex "))

    assertEquals(listOf("dev:alex" to false), actions.signIns)
    assertTrue(viewModel.state.value.isSignedIn)
    assertNull(viewModel.state.value.error)
    assertFalse(viewModel.state.value.isBusy)
  }

  @Test
  fun aBlankDevNameDoesNothing() {
    viewModel(devSignIn = true).onIntent(AccountIntent.DevSignIn("   "))

    assertEquals(emptyList(), actions.signIns)
  }

  @Test
  fun aRefusedSignInShowsAnError() {
    actions.failure = AccountFailure.SignInRejected
    val viewModel = viewModel()

    viewModel.onIntent(google())

    assertEquals(AccountError.SignInRejected, viewModel.state.value.error)
    assertFalse(viewModel.state.value.isSignedIn)
  }

  @Test
  fun unsentChangesOfAnotherAccountAreNotDeletedUntilTheUserAgrees() {
    actions.unsentOfOtherAccount = 3
    val viewModel = viewModel()

    viewModel.onIntent(google())

    assertEquals(AccountConfirm.ReplaceLocalData(3), viewModel.state.value.confirm)
    assertFalse(viewModel.state.value.isSignedIn)
    assertFalse(viewModel.state.value.isBusy)
    assertNull(viewModel.state.value.error)

    viewModel.onIntent(AccountIntent.Confirm)

    assertEquals(listOf("google:t" to false, "google:t" to true), actions.signIns)
    assertTrue(viewModel.state.value.isSignedIn)
    assertNull(viewModel.state.value.confirm)
  }

  @Test
  fun decliningKeepsTheDataAndForgetsTheSignIn() {
    actions.unsentOfOtherAccount = 1
    val viewModel = viewModel(devSignIn = true)
    viewModel.onIntent(AccountIntent.DevSignIn("sam"))

    viewModel.onIntent(AccountIntent.DismissConfirm)
    viewModel.onIntent(AccountIntent.Confirm) // Nothing is waiting any more.

    assertEquals(listOf("dev:sam" to false), actions.signIns)
    assertNull(viewModel.state.value.confirm)
    assertFalse(viewModel.state.value.isSignedIn)
  }

  @Test
  fun aSyncOnAnotherAccountsDataSaysSo() {
    actions.syncOutcome = SyncOutcome.Failed(SyncError.OtherAccount)
    val viewModel = viewModel()

    viewModel.onIntent(AccountIntent.SyncNow)

    assertEquals(AccountError.OtherAccount, viewModel.state.value.error)
  }

  @Test
  fun aBackgroundSyncOnAnotherAccountsDataIsShownAsAProblem() {
    val viewModel = viewModel()

    actions.sync.value = actions.sync.value.copy(lastError = SyncError.OtherAccount.name)

    assertEquals(SyncProblem.OtherAccount, viewModel.state.value.lastSyncProblem)
  }
}
