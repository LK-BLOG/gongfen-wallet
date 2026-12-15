package com.gongfen.wallet.timer

import android.content.Context
import com.gongfen.wallet.data.JobEntity
import com.gongfen.wallet.data.JsonCodec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
data class TimerState(
    val running: Boolean = false,
    val paused: Boolean = false,
    val jobId: String = "",
    val jobName: String = "",
    val emoji: String = "🧰",
    val rateMilli: Long = 0,
    val rateMinutes: Int = 60,
    val payerIds: List<String> = emptyList(),
    val baseMs: Long = 0,
    val segmentStartWall: Long = 0,
    val sessionStartedAt: Long = 0
)

data class TimerSnapshot(
    val running: Boolean,
    val paused: Boolean,
    val jobId: String,
    val jobName: String,
    val emoji: String,
    val rateMilli: Long,
    val rateMinutes: Int,
    val payerIds: List<String>,
    val baseMs: Long,
    val segmentStartWall: Long,
    val sessionStartedAt: Long,
    val accumulatedMs: Long
) {
    val pointsMilli: Long get() = TimeMath.pointsFor(accumulatedMs, rateMilli, rateMinutes)
    val active: Boolean get() = running
}

object TimeMath {
    const val MAX_SESSION_MS = 24L * 60 * 60 * 1000

    fun pointsFor(elapsedMs: Long, rateMilli: Long, rateMinutes: Int): Long {
        if (elapsedMs <= 0 || rateMilli <= 0 || rateMinutes <= 0) return 0
        val periodMs = rateMinutes * 60_000L
        return (elapsedMs.coerceAtLeast(0) * rateMilli) / periodMs
    }

    fun elapsed(baseMs: Long, running: Boolean, paused: Boolean, segmentStartWall: Long, now: Long): Long {
        if (!running) return baseMs.coerceIn(0, MAX_SESSION_MS)
        if (paused) return baseMs.coerceIn(0, MAX_SESSION_MS)
        val segment = (now - segmentStartWall).coerceAtLeast(0)
        return (baseMs + segment).coerceAtMost(MAX_SESSION_MS)
    }

    fun formatDuration(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0) / 1000)
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return "%02d:%02d:%02d".format(h, m, s)
    }

    fun formatClock(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0) / 1000)
        val m = totalSeconds / 60
        val s = totalSeconds % 60
        return "%02d:%02d".format(m, s)
    }
}

class TimerStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("gongfen_timer", Context.MODE_PRIVATE)

    fun read(): TimerState = runCatching {
        prefs.getString("state", null)?.let { JsonCodec.json.decodeFromString<TimerState>(it) }
    }.getOrNull()?.takeIf { it.rateMilli > 0 && it.rateMinutes > 0 && it.payerIds.isNotEmpty() } ?: TimerState()

    private fun write(state: TimerState) {
        prefs.edit().putString("state", JsonCodec.json.encodeToString(state)).apply()
    }

    fun snapshot(now: Long = System.currentTimeMillis()): TimerSnapshot {
        val s = read()
        return TimerSnapshot(
            running = s.running,
            paused = s.paused,
            jobId = s.jobId,
            jobName = s.jobName,
            emoji = s.emoji,
            rateMilli = s.rateMilli,
            rateMinutes = s.rateMinutes,
            payerIds = s.payerIds,
            baseMs = s.baseMs,
            segmentStartWall = s.segmentStartWall,
            sessionStartedAt = s.sessionStartedAt,
            accumulatedMs = TimeMath.elapsed(s.baseMs, s.running, s.paused, s.segmentStartWall, now)
        )
    }

    fun start(job: JobEntity, payerIds: List<String>) {
        val now = System.currentTimeMillis()
        write(
            TimerState(
                running = true,
                paused = false,
                jobId = job.id,
                jobName = job.name,
                emoji = job.emoji,
                rateMilli = job.rateMilli,
                rateMinutes = job.rateMinutes,
                payerIds = payerIds,
                baseMs = 0,
                segmentStartWall = now,
                sessionStartedAt = now
            )
        )
    }

    fun pause(now: Long = System.currentTimeMillis()) {
        val s = read()
        if (!s.running || s.paused) return
        write(s.copy(baseMs = TimeMath.elapsed(s.baseMs, true, false, s.segmentStartWall, now), paused = true, segmentStartWall = 0))
    }

    fun resume(now: Long = System.currentTimeMillis()) {
        val s = read()
        if (!s.running || !s.paused) return
        write(s.copy(paused = false, segmentStartWall = now))
    }

    fun stop(now: Long = System.currentTimeMillis()): TimerSnapshot {
        val snap = snapshot(now)
        write(TimerState())
        return snap
    }

    fun clear() = write(TimerState())
}
