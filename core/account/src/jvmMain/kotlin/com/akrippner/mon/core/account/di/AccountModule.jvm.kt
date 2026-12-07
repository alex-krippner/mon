package com.akrippner.mon.core.account.di

import com.akrippner.mon.core.account.FileSessionStore
import com.akrippner.mon.core.account.SessionStore
import java.io.File
import org.koin.dsl.module

internal actual val accountPlatformModule = module {
  single<SessionStore> {
    FileSessionStore(File(System.getProperty("user.home"), ".mon/session.json"))
  }
}
