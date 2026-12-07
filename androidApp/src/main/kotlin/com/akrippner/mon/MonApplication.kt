package com.akrippner.mon

import android.app.Application
import com.akrippner.mon.app.BuildConfig
import org.koin.android.ext.koin.androidContext

class MonApplication : Application() {
  override fun onCreate() {
    super.onCreate()
    // Only a debug build can have a server URL (see androidApp/build.gradle.kts). `:core:network`
    // reads this property when `initKoin` builds its module, so it must be set before that call.
    if (BuildConfig.MON_API_URL.isNotEmpty()) {
      System.setProperty("mon.apiUrl", BuildConfig.MON_API_URL)
    }
    if (BuildConfig.MON_DEV_SIGN_IN) {
      System.setProperty("mon.devSignIn", "true")
    }
    initKoin { androidContext(this@MonApplication) }
  }
}
