package com.akrippner.mon.feature.account

/**
 * Whether to offer the sign-in without Google, which only a local development server takes (ADR 9).
 * Set by the system property `mon.devSignIn=true` or the environment variable `MON_DEV_SIGN_IN=1`;
 * the Android app sets the property in a debug build only (`-Pmon.devSignIn=true`).
 */
internal expect fun devSignInEnabled(): Boolean
