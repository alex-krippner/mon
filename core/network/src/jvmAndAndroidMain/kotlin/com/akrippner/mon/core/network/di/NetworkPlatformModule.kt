package com.akrippner.mon.core.network.di

import com.akrippner.mon.core.network.MON_API_URL
import com.akrippner.mon.core.network.createMonApi
import io.ktor.client.engine.okhttp.OkHttp
import org.koin.dsl.module

internal actual val networkPlatformModule = module {
  single { createMonApi(OkHttp.create(), apiUrl()) }
}

/** [MON_API_URL], unless a developer points the desktop app at a local server. */
private fun apiUrl(): String =
  System.getProperty("mon.apiUrl") ?: System.getenv("MON_API_URL") ?: MON_API_URL
