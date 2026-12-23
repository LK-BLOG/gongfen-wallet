package com.gongfen.wallet.relay

import android.content.Context
import com.gongfen.wallet.WalletApp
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

internal enum class SyncOutcome { SUCCESS, RETRY, FAILURE }

internal fun syncOutcome(result: SyncEngine.SyncResult): SyncOutcome {
    val error = result.error ?: return SyncOutcome.SUCCESS
    return if (result.configurationError || Regex("""HTTP (401|403):""").containsMatchIn(error))
        SyncOutcome.FAILURE else SyncOutcome.RETRY
}

class SyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            val result = SyncEngine(applicationContext).sync()
            val outcome = syncOutcome(result)
            if (outcome == SyncOutcome.FAILURE) return Result.failure()
            val app = applicationContext as WalletApp
            val next = app.container.database.outboxDao().nextDue()
            if (outcome == SyncOutcome.SUCCESS && result.received >= 100) {
                SyncScheduler.scheduleDue(app, 0L)
            } else if (next != null && (outcome == SyncOutcome.SUCCESS || next > System.currentTimeMillis())) {
                // Already-due failures use WorkManager backoff, never a one-second retry loop.
                SyncScheduler.scheduleDue(app, next)
            }
            if (outcome == SyncOutcome.RETRY) Result.retry() else Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
