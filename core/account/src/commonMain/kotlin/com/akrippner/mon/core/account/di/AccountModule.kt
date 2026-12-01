package com.akrippner.mon.core.account.di

import com.akrippner.mon.core.account.AccountManager
import com.akrippner.mon.core.network.MonApi
import org.koin.core.module.Module
import org.koin.dsl.module

/** The account session. Without a server URL there is no [MonApi] and accounts are off. */
val accountModule = module {
  includes(accountPlatformModule)
  single { AccountManager(getOrNull<MonApi>(), get()) }
}

/** The platform's [com.akrippner.mon.core.account.SessionStore]. */
internal expect val accountPlatformModule: Module
