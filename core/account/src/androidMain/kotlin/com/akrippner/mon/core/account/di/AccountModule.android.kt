package com.akrippner.mon.core.account.di

import android.content.Context
import com.akrippner.mon.core.account.KeystoreSessionStore
import com.akrippner.mon.core.account.SessionStore
import java.io.File
import org.koin.dsl.module

internal actual val accountPlatformModule = module {
  single<SessionStore> {
    KeystoreSessionStore(File(get<Context>().noBackupFilesDir, "session.bin"))
  }
}
