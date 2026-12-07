package com.akrippner.mon.feature.account

import androidx.compose.runtime.Composable

/** Starts the platform's "Sign in with Google" and returns Google's ID token (ADR 9). */
fun interface GoogleSignInLauncher {
  suspend fun signIn(): GoogleSignInResult
}

/**
 * The platform's Google sign-in: Credential Manager on Android, the browser with a loopback
 * redirect on the desktop. Null when this build has no Google client id; the ids are configuration
 * and never in the repository (see `deploy/hetzner/README.md`).
 */
@Composable expect fun rememberGoogleSignIn(): GoogleSignInLauncher?
