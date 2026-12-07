package com.akrippner.mon.feature.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.akrippner.mon.core.designsystem.FieldVariant
import com.akrippner.mon.core.designsystem.NoticeTone
import com.akrippner.mon.core.designsystem.component.Button
import com.akrippner.mon.core.designsystem.component.ButtonVariant
import com.akrippner.mon.core.designsystem.component.MonConfirmDialog
import com.akrippner.mon.core.designsystem.component.MonNotice
import com.akrippner.mon.core.designsystem.component.Scaffold
import com.akrippner.mon.core.designsystem.component.YomuTextField
import com.akrippner.mon.core.designsystem.icon.Icon
import com.akrippner.mon.core.designsystem.theme.MonTheme
import com.akrippner.mon.feature.account.generated.resources.Res
import com.akrippner.mon.feature.account.generated.resources.account_all_synced
import com.akrippner.mon.feature.account.generated.resources.account_back
import com.akrippner.mon.feature.account.generated.resources.account_cancel
import com.akrippner.mon.feature.account.generated.resources.account_delete
import com.akrippner.mon.feature.account.generated.resources.account_delete_confirm_body
import com.akrippner.mon.feature.account.generated.resources.account_delete_confirm_title
import com.akrippner.mon.feature.account.generated.resources.account_dev_name
import com.akrippner.mon.feature.account.generated.resources.account_dev_sign_in
import com.akrippner.mon.feature.account.generated.resources.account_dev_sign_in_hint
import com.akrippner.mon.feature.account.generated.resources.account_error_failed
import com.akrippner.mon.feature.account.generated.resources.account_error_offline
import com.akrippner.mon.feature.account.generated.resources.account_error_other_account
import com.akrippner.mon.feature.account.generated.resources.account_error_rejected
import com.akrippner.mon.feature.account.generated.resources.account_error_session_expired
import com.akrippner.mon.feature.account.generated.resources.account_error_sign_in_failed
import com.akrippner.mon.feature.account.generated.resources.account_never_synced
import com.akrippner.mon.feature.account.generated.resources.account_pending
import com.akrippner.mon.feature.account.generated.resources.account_replace_confirm_action
import com.akrippner.mon.feature.account.generated.resources.account_replace_confirm_body
import com.akrippner.mon.feature.account.generated.resources.account_replace_confirm_title
import com.akrippner.mon.feature.account.generated.resources.account_sign_in_google
import com.akrippner.mon.feature.account.generated.resources.account_sign_in_not_configured
import com.akrippner.mon.feature.account.generated.resources.account_sign_out
import com.akrippner.mon.feature.account.generated.resources.account_sign_out_confirm_body
import com.akrippner.mon.feature.account.generated.resources.account_sign_out_confirm_pending
import com.akrippner.mon.feature.account.generated.resources.account_sign_out_confirm_title
import com.akrippner.mon.feature.account.generated.resources.account_signed_in
import com.akrippner.mon.feature.account.generated.resources.account_signed_in_as
import com.akrippner.mon.feature.account.generated.resources.account_signed_out_body
import com.akrippner.mon.feature.account.generated.resources.account_signed_out_title
import com.akrippner.mon.feature.account.generated.resources.account_sync_error_offline
import com.akrippner.mon.feature.account.generated.resources.account_sync_error_other_account
import com.akrippner.mon.feature.account.generated.resources.account_sync_error_rejected
import com.akrippner.mon.feature.account.generated.resources.account_sync_now
import com.akrippner.mon.feature.account.generated.resources.account_synced_days_ago
import com.akrippner.mon.feature.account.generated.resources.account_synced_hours_ago
import com.akrippner.mon.feature.account.generated.resources.account_synced_just_now
import com.akrippner.mon.feature.account.generated.resources.account_synced_minutes_ago
import com.akrippner.mon.feature.account.generated.resources.account_title
import com.akrippner.mon.feature.account.generated.resources.account_unavailable
import kotlin.time.Clock
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Signing in, the sync status, and signing out or deleting the account. */
@Composable
fun AccountScreen(
  state: AccountUiState,
  onIntent: (AccountIntent) -> Unit,
  googleSignIn: GoogleSignInLauncher? = rememberGoogleSignIn(),
) {
  val scope = rememberCoroutineScope()
  Scaffold(
    title = stringResource(Res.string.account_title),
    navigationIcon = Icon.Core.ChevronLeft,
    navigationDescription = stringResource(Res.string.account_back),
    onNavigationClick = { onIntent(AccountIntent.Back) },
  ) {
    Box(Modifier.fillMaxSize()) {
      if (state.isLoading) {
        CircularProgressIndicator(
          modifier = Modifier.align(Alignment.Center),
          color = MonTheme.colors.secondary,
        )
        return@Box
      }
      Column(
        modifier =
          Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(MonTheme.space.spacing10),
        verticalArrangement = Arrangement.spacedBy(MonTheme.space.spacing5),
      ) {
        when {
          !state.isAvailable -> Body(stringResource(Res.string.account_unavailable))
          !state.isSignedIn -> {
            Title(stringResource(Res.string.account_signed_out_title))
            Body(stringResource(Res.string.account_signed_out_body))
            if (googleSignIn == null) {
              Body(stringResource(Res.string.account_sign_in_not_configured))
            } else {
              Button(
                label = stringResource(Res.string.account_sign_in_google),
                onClick = {
                  scope.launch {
                    onIntent(AccountIntent.GoogleSignInFinished(googleSignIn.signIn()))
                  }
                },
                loading = state.isBusy,
                enabled = !state.isBusy,
                modifier = Modifier.fillMaxWidth(),
              )
            }
            if (state.devSignIn) DevSignIn(state, onIntent)
          }
          else -> SignedIn(state, onIntent)
        }
        state.error?.let { MonNotice(title = it.message(), tone = NoticeTone.Error) }
      }
    }
  }

  when (state.confirm) {
    AccountConfirm.SignOut ->
      MonConfirmDialog(
        title = stringResource(Res.string.account_sign_out_confirm_title),
        text =
          if (state.pending > 0) {
            pluralStringResource(
              Res.plurals.account_sign_out_confirm_pending,
              state.pending,
              state.pending,
            )
          } else {
            stringResource(Res.string.account_sign_out_confirm_body)
          },
        confirmLabel = stringResource(Res.string.account_sign_out),
        dismissLabel = stringResource(Res.string.account_cancel),
        onConfirm = { onIntent(AccountIntent.Confirm) },
        onDismiss = { onIntent(AccountIntent.DismissConfirm) },
      )
    AccountConfirm.DeleteAccount ->
      MonConfirmDialog(
        title = stringResource(Res.string.account_delete_confirm_title),
        text = stringResource(Res.string.account_delete_confirm_body),
        confirmLabel = stringResource(Res.string.account_delete),
        dismissLabel = stringResource(Res.string.account_cancel),
        onConfirm = { onIntent(AccountIntent.Confirm) },
        onDismiss = { onIntent(AccountIntent.DismissConfirm) },
      )
    is AccountConfirm.ReplaceLocalData ->
      MonConfirmDialog(
        title = stringResource(Res.string.account_replace_confirm_title),
        text =
          pluralStringResource(
            Res.plurals.account_replace_confirm_body,
            state.confirm.unsentChanges,
            state.confirm.unsentChanges,
          ),
        confirmLabel = stringResource(Res.string.account_replace_confirm_action),
        dismissLabel = stringResource(Res.string.account_cancel),
        onConfirm = { onIntent(AccountIntent.Confirm) },
        onDismiss = { onIntent(AccountIntent.DismissConfirm) },
      )
    null -> Unit
  }
}

/** Local development only: a name is an account, no Google needed (ADR 9). */
@Composable
private fun DevSignIn(state: AccountUiState, onIntent: (AccountIntent) -> Unit) {
  var name by remember { mutableStateOf("dev") }
  Body(stringResource(Res.string.account_dev_sign_in_hint))
  YomuTextField(
    value = name,
    onValueChange = { name = it },
    label = stringResource(Res.string.account_dev_name),
    variant = FieldVariant.Light,
    enabled = !state.isBusy,
    modifier = Modifier.fillMaxWidth(),
  )
  Button(
    label = stringResource(Res.string.account_dev_sign_in),
    onClick = { onIntent(AccountIntent.DevSignIn(name)) },
    variant = ButtonVariant.Secondary,
    loading = state.isBusy,
    enabled = !state.isBusy && name.isNotBlank(),
    modifier = Modifier.fillMaxWidth(),
  )
}

@Composable
private fun SignedIn(state: AccountUiState, onIntent: (AccountIntent) -> Unit) {
  Title(
    state.email?.let { stringResource(Res.string.account_signed_in_as, it) }
      ?: stringResource(Res.string.account_signed_in)
  )
  Body(lastSynced(state.lastSyncedAt))
  Body(
    if (state.pending > 0) {
      pluralStringResource(Res.plurals.account_pending, state.pending, state.pending)
    } else {
      stringResource(Res.string.account_all_synced)
    }
  )
  state.lastSyncProblem?.let {
    MonNotice(
      title =
        stringResource(
          when (it) {
            SyncProblem.Offline -> Res.string.account_sync_error_offline
            SyncProblem.Rejected -> Res.string.account_sync_error_rejected
            SyncProblem.OtherAccount -> Res.string.account_sync_error_other_account
          }
        ),
      tone = NoticeTone.Info,
    )
  }
  Button(
    label = stringResource(Res.string.account_sync_now),
    onClick = { onIntent(AccountIntent.SyncNow) },
    loading = state.isBusy,
    enabled = !state.isBusy,
    modifier = Modifier.fillMaxWidth(),
  )
  Button(
    label = stringResource(Res.string.account_sign_out),
    onClick = { onIntent(AccountIntent.SignOut) },
    variant = ButtonVariant.Secondary,
    enabled = !state.isBusy,
    modifier = Modifier.fillMaxWidth(),
  )
  Button(
    label = stringResource(Res.string.account_delete),
    onClick = { onIntent(AccountIntent.DeleteAccount) },
    variant = ButtonVariant.Secondary,
    enabled = !state.isBusy,
    modifier = Modifier.fillMaxWidth(),
  )
}

@Composable
private fun lastSynced(at: Long?): String {
  if (at == null) return stringResource(Res.string.account_never_synced)
  val minutes = ((Clock.System.now().toEpochMilliseconds() - at) / 60_000).coerceAtLeast(0).toInt()
  return when {
    minutes < 1 -> stringResource(Res.string.account_synced_just_now)
    minutes < 60 -> pluralStringResource(Res.plurals.account_synced_minutes_ago, minutes, minutes)
    minutes < 24 * 60 ->
      pluralStringResource(Res.plurals.account_synced_hours_ago, minutes / 60, minutes / 60)
    else ->
      pluralStringResource(Res.plurals.account_synced_days_ago, minutes / 1440, minutes / 1440)
  }
}

@Composable
private fun Title(text: String) {
  Text(text = text, style = MonTheme.typography.titleMedium, color = MonTheme.colors.textPrimary)
}

@Composable
private fun Body(text: String) {
  Text(text = text, style = MonTheme.typography.bodyMedium, color = MonTheme.colors.textPrimary)
}

@Composable
private fun AccountError.message(): String =
  stringResource(
    when (this) {
      AccountError.Offline -> Res.string.account_error_offline
      AccountError.SignInRejected -> Res.string.account_error_rejected
      AccountError.SignInFailed -> Res.string.account_error_sign_in_failed
      AccountError.SessionExpired -> Res.string.account_error_session_expired
      AccountError.OtherAccount -> Res.string.account_error_other_account
      AccountError.Failed -> Res.string.account_error_failed
    }
  )
