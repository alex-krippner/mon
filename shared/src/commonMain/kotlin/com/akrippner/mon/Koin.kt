package com.akrippner.mon

import co.touchlab.kermit.Logger
import com.akrippner.mon.core.account.di.accountModule
import com.akrippner.mon.core.data.di.dataModule
import com.akrippner.mon.core.database.di.databaseModule
import com.akrippner.mon.core.dictionary.di.dictionaryModule
import com.akrippner.mon.core.domain.di.domainModule
import com.akrippner.mon.core.domain.usecase.PendingTokenization
import com.akrippner.mon.core.network.di.networkModule
import com.akrippner.mon.core.packs.di.packsModule
import com.akrippner.mon.core.sync.SyncScheduler
import com.akrippner.mon.core.sync.di.ReadingsArrived
import com.akrippner.mon.core.sync.di.syncModule
import com.akrippner.mon.core.tokenizer.di.tokenizerModule
import com.akrippner.mon.feature.account.di.accountFeatureModule
import com.akrippner.mon.feature.addreading.di.addReadingModule
import com.akrippner.mon.feature.dictionaries.di.dictionariesModule
import com.akrippner.mon.feature.library.di.libraryModule
import com.akrippner.mon.feature.reader.di.readerModule
import com.akrippner.mon.feature.review.di.reviewModule
import com.akrippner.mon.feature.vocabulary.di.vocabularyModule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.KoinApplication
import org.koin.core.context.startKoin
import org.koin.dsl.module

fun initKoin(appDeclaration: KoinApplication.() -> Unit = {}) {
  val koin =
    startKoin {
        appDeclaration()
        modules(
          databaseModule,
          domainModule,
          dataModule,
          libraryModule,
          addReadingModule,
          dictionariesModule,
          readerModule,
          vocabularyModule,
          tokenizerModule,
          dictionaryModule,
          packsModule,
          networkModule,
          accountModule,
          syncModule,
          accountFeatureModule,
          reviewModule,
          // Readings pulled by sync arrive without tokens (ADR 10).
          module {
            single<() -> Unit>(ReadingsArrived) { { get<PendingTokenization>().request() } }
          },
        )
      }
      .koin

  // Readings stored without tokens get them once a tokenizer is available. The app-wide scope is
  // never cancelled, like the pack manager's.
  // Resolving it builds the pack manager (HTTP client, files) and the database: not on the main
  // thread.
  val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  scope.launch {
    try {
      koin.get<PendingTokenization>().start(scope)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // The app works without background tokenization: readings stay pending until the next start.
      Logger.withTag("Koin").e(e) { "Could not start the pending tokenization" }
    }
  }
  // Background sync (ADR 10): does nothing until the user signs in.
  scope.launch {
    try {
      koin.get<SyncScheduler>().start(scope)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.withTag("Koin").e(e) { "Could not start background sync" }
    }
  }
}
