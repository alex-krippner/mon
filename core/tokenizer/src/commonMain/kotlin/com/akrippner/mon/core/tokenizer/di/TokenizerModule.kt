package com.akrippner.mon.core.tokenizer.di

import com.akrippner.mon.core.network.MonApi
import com.akrippner.mon.core.tokenizer.CompositeTokenizerProvider
import com.akrippner.mon.core.tokenizer.PackTokenizerProvider
import com.akrippner.mon.core.tokenizer.TokenizerProvider
import com.akrippner.mon.core.tokenizer.remote.RemoteTokenizerProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * The tokenizer file formats and the provider: installed packs first, Mon's server otherwise. Needs
 * the network module for the server's API.
 */
val tokenizerModule = module {
  includes(tokenizerFormatModule)
  single<TokenizerProvider> {
    val local = PackTokenizerProvider(get())
    // No MonApi when no server URL is set (see MON_API_URL): installed packs only.
    val api = getOrNull<MonApi>() ?: return@single local
    CompositeTokenizerProvider(
      local = local,
      // The provider is an app-wide singleton, so the scope of its reachability check is never
      // cancelled, like the pack manager's.
      remote = RemoteTokenizerProvider(api, CoroutineScope(SupervisorJob() + Dispatchers.Default)),
    )
  }
}

/** Registers the tokenizer formats with the pack manager. */
internal expect val tokenizerFormatModule: Module
