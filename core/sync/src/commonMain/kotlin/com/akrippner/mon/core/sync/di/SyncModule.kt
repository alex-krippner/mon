package com.akrippner.mon.core.sync.di

import com.akrippner.mon.core.network.MonApi
import com.akrippner.mon.core.sync.AccountActions
import com.akrippner.mon.core.sync.AccountSync
import com.akrippner.mon.core.sync.SyncEngine
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.module

/** Koin name of the `() -> Unit` that runs when pulled readings wait for tokens; set in :shared. */
val ReadingsArrived = named("readingsArrived")

val syncModule = module {
  includes(syncPlatformModule)
  single { SyncEngine(getOrNull<MonApi>(), get(), get(), get<() -> Unit>(ReadingsArrived)) }
  single { AccountSync(get(), get(), get(), get()) } bind AccountActions::class
}

/** The platform's [com.akrippner.mon.core.sync.SyncScheduler]. */
internal expect val syncPlatformModule: Module
