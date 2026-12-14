package com.akrippner.mon.feature.account

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/**
 * Credential Manager's "Sign in with Google". The server's (web) OAuth client id comes from the
 * string resource `mon_google_server_client_id`, which the app's build sets from the Gradle
 * property `mon.googleServerClientId`; without it there is no sign-in.
 */
@Composable
actual fun rememberGoogleSignIn(): GoogleSignInLauncher? {
  val context = LocalContext.current
  val clientId = remember(context) { serverClientId(context) } ?: return null
  return remember(context, clientId) {
    GoogleSignInLauncher {
      val request =
        GetCredentialRequest.Builder()
          .addCredentialOption(GetSignInWithGoogleOption.Builder(clientId).build())
          .build()
      try {
        val credential =
          CredentialManager.create(context).getCredential(context, request).credential
        if (
          credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
          GoogleSignInResult.Token(GoogleIdTokenCredential.createFrom(credential.data).idToken)
        } else {
          GoogleSignInResult.Failed
        }
      } catch (e: GetCredentialCancellationException) {
        GoogleSignInResult.Cancelled
      } catch (e: GetCredentialException) {
        GoogleSignInResult.Failed
      }
    }
  }
}

private fun serverClientId(context: Context): String? {
  val id =
    context.resources.getIdentifier("mon_google_server_client_id", "string", context.packageName)
  return if (id == 0) null else context.getString(id).takeIf { it.isNotBlank() }
}
