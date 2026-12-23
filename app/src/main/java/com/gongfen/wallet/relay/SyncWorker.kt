package com.gongfen.wallet.relay

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

object SyncScheduler {
    private const val PERIODIC = "gongfen-sync-periodic"
    private const val NOW = "gongfen-sync-now"

    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun scheduleDue(context: Context, at: Long) {
        val now = System.currentTimeMillis()
        val target = maxOf(now + 1000L, at)
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInitialDelay(target - now, TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "gongfen-due-${target / 1000L}", ExistingWorkPolicy.KEEP, request)
    }

    fun requestImmediate(context: Context) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, request)
    }
}

class SyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val result = try {
            SyncEngine(applicationContext).sync()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return Result.retry()
        }
        val app = applicationContext as com.gongfen.wallet.WalletApp
        val next = app.container.database.outboxDao().nextDue()
        if (result.error == null && (next != null || result.received >= 100)) {
            SyncScheduler.scheduleDue(app, if (result.received >= 100) 0L else next ?: 0L)
        }
        val error = result.error ?: return Result.success()
        return when {
            error.startsWith("HTTP 401:") || error.startsWith("HTTP 403:") -> Result.failure()
            else -> Result.retry()
        }
    }
}
