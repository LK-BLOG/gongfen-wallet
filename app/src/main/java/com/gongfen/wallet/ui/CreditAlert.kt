package com.gongfen.wallet.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import com.gongfen.wallet.R
import com.gongfen.wallet.data.TeamPrefs

/** 信用预警/拒绝用 Xiaoxiao EdgeTTS 预生成语音；同时按震动设置给一记提醒。 */
object CreditAlert {
    private var player: MediaPlayer? = null

    fun playWarning(context: Context) {
        play(context, R.raw.credit_warning)
        vibrate(context)
    }

    fun playDenied(context: Context) {
        play(context, R.raw.credit_denied)
        vibrate(context)
    }

    fun play(context: Context, resId: Int = R.raw.credit_denied) {
        release()
        runCatching {
            val afd = context.resources.openRawResourceFd(resId) ?: return
            val media = MediaPlayer()
            media.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            media.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            media.setVolume(1f, 1f)
            media.setOnCompletionListener { release() }
            media.setOnErrorListener { _, _, _ -> release(); true }
            media.prepare()
            media.start()
            player = media
        }.onFailure { release() }
    }

    private fun vibrate(context: Context) {
        if (!TeamPrefs(context).vibrationEnabled) return
        runCatching {
            val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 180, 90, 220), -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(longArrayOf(0, 180, 90, 220), -1)
            }
        }
    }

    private fun release() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }
}
