package com.akrippner.mon.core.network.di

import org.koin.core.module.Module
import org.koin.dsl.module

/** Mon's server API ([com.akrippner.mon.core.network.MonApi]) as an app-wide singleton. */
val networkModule = module { includes(networkPlatformModule) }

/** Builds the API with the platform's HTTP engine. */
internal expect val networkPlatformModule: Module
