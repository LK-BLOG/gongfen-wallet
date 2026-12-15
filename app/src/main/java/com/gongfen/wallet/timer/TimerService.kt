package com.gongfen.wallet.timer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.gongfen.wallet.R
import com.gongfen.wallet.WalletApp
import com.gongfen.wallet.data.Amounts
import com.gongfen.wallet.data.WalletRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class TimerController(
    private val context: Context,
    val store: TimerStore,
    private val repository: WalletRepository,
    private val identityStore: com.gongfen.wallet.data.IdentityStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start(job: com.gongfen.wallet.data.JobEntity, payerIds: List<String>) {
        store.start(job, payerIds)
        startService()
    }

    fun pause() {
        store.pause()
        startService()
    }

    fun resume() {
        store.resume()
        startService()
    }

    /** 只清状态；真正结算由 ViewModel 先做信用校验。 */
    fun stop() {
        store.stop()
        stopService()
    }

    fun startService() {
        val intent = Intent(context, TimerService::class.java).setAction(TimerService.ACTION_TICK)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
    }

    fun stopService() {
        context.stopService(Intent(context, TimerService::class.java))
    }

    fun cancel() {
        scope.cancel()
    }
}

class TimerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var ticker: Job? = null
    private val container get() = (application as WalletApp).container

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                container.timer.pause()
                updateNotification()
            }
            ACTION_RESUME -> {
                container.timer.resume()
                updateNotification()
            }
            else -> {
                startForegroundNow()
                startTicker()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundNow() {
        val notification = buildNotification(container.timer.store.snapshot())
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        )
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                val snap = container.timer.store.snapshot()
                updateNotification(snap)
                if (!snap.running) {
                    stopSelf()
                    break
                }
                // 暂停时秒数不动，没必要每秒重建一次通知去耗电。
                delay(if (snap.paused) 10_000L else 1_000L)
            }
        }
    }

    private fun updateNotification(snap: TimerSnapshot = container.timer.store.snapshot()) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(snap))
    }

    private fun buildNotification(snap: TimerSnapshot): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, com.gongfen.wallet.MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pauseIntent = PendingIntent.getService(
            this, 1,
            Intent(this, TimerService::class.java).setAction(if (snap.paused) ACTION_RESUME else ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val earned = Amounts.format(snap.pointsMilli)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_timer)
            .setContentTitle("${snap.emoji} ${snap.jobName} · 已赚 $earned")
            .setContentText("${TimeMath.formatDuration(snap.accumulatedMs)} ${if (snap.paused) "已暂停" else "计时中"} · 打开 App 结算")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, if (snap.paused) "继续" else "暂停", pauseIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, "工时计时", NotificationManager.IMPORTANCE_LOW).apply {
            description = "计时器运行时常驻通知，可暂停；结束结算请打开 App"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "gongfen_timer"
        const val NOTIFICATION_ID = 4101
        const val ACTION_TICK = "com.gongfen.wallet.TIMER_TICK"
        const val ACTION_PAUSE = "com.gongfen.wallet.TIMER_PAUSE"
        const val ACTION_RESUME = "com.gongfen.wallet.TIMER_RESUME"
    }
}
