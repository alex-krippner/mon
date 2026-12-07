package com.akrippner.mon.core.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.akrippner.mon.core.account.AccountManager
import com.akrippner.mon.core.data.sync.LocalSyncStore
import java.util.concurrent.TimeUnit
import kotlin.time.toJavaDuration
import kotlinx.coroutines.CoroutineScope
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Android's background sync: WorkManager runs it when the device is online, every [SYNC_INTERVAL]
 * and soon after [requestSync], also when the app is not open, and retries failed runs with
 * exponential backoff.
 */
internal class WorkManagerSyncScheduler(
  private val context: Context,
  private val accounts: AccountManager,
  private val store: LocalSyncStore,
) : SyncScheduler {
  private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

  override fun start(scope: CoroutineScope) {
    scope.syncOnChanges(this, accounts, store)
    WorkManager.getInstance(context)
      .enqueueUniquePeriodicWork(
        PERIODIC,
        ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<SyncWorker>(SYNC_INTERVAL.toJavaDuration())
          .setConstraints(online)
          .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
          .build(),
      )
    requestSync()
  }

  override fun requestSync() {
    WorkManager.getInstance(context)
      .enqueueUniqueWork(
        ONE_OFF,
        // A run already waiting covers this request; a running one may have missed the change.
        // Not expedited: that needs a foreground notification below Android 12, and a sync a few
        // seconds later costs the user nothing.
        ExistingWorkPolicy.APPEND_OR_REPLACE,
        OneTimeWorkRequestBuilder<SyncWorker>()
          .setConstraints(online)
          .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
          .build(),
      )
  }

  private companion object {
    const val PERIODIC = "mon-sync-periodic"
    const val ONE_OFF = "mon-sync-now"
  }
}

/** One sync run. WorkManager retries it with backoff when the failure may pass. */
internal class SyncWorker(context: Context, params: WorkerParameters) :
  CoroutineWorker(context, params), KoinComponent {
  private val engine: SyncEngine by inject()

  override suspend fun doWork(): Result =
    when (val outcome = engine.sync()) {
      is SyncOutcome.Failed ->
        if (!outcome.error.retryable || runAttemptCount >= MAX_ATTEMPTS) Result.failure()
        else Result.retry()
      else -> Result.success()
    }

  private companion object {
    const val MAX_ATTEMPTS = 8
  }
}
