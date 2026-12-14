package com.akrippner.mon.feature.account

internal actual fun devSignInEnabled(): Boolean =
  System.getProperty("mon.devSignIn") == "true" ||
    System.getenv("MON_DEV_SIGN_IN") in setOf("1", "true")
