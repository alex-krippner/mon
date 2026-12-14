package com.akrippner.mon.core.sync.di

import com.akrippner.mon.core.sync.CoroutineSyncScheduler
import com.akrippner.mon.core.sync.SyncScheduler
import org.koin.dsl.module

internal actual val syncPlatformModule = module {
  single<SyncScheduler> { CoroutineSyncScheduler(get(), get(), get()) }
}
