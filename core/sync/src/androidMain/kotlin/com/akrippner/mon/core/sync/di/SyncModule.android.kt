package com.akrippner.mon.core.sync.di

import com.akrippner.mon.core.sync.SyncScheduler
import com.akrippner.mon.core.sync.WorkManagerSyncScheduler
import org.koin.dsl.module

internal actual val syncPlatformModule = module {
  single<SyncScheduler> { WorkManagerSyncScheduler(get(), get(), get()) }
}
