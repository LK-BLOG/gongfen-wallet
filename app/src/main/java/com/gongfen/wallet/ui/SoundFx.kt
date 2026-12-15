package com.gongfen.wallet.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.gongfen.wallet.R
import com.gongfen.wallet.data.TeamPrefs

enum class Sfx { START, PAUSE, RESUME, SUCCESS, COIN, ERROR }

object SoundFx {
    private var pool: SoundPool? = null
    private val ids = mutableMapOf<Sfx, Int>()

    private fun ensure(context: Context): SoundPool? {
        pool?.let { return it }
        val p = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
        ids[Sfx.START] = p.load(context, R.raw.sfx_start, 1)
        ids[Sfx.PAUSE] = p.load(context, R.raw.sfx_pause, 1)
        ids[Sfx.RESUME] = p.load(context, R.raw.sfx_resume, 1)
        ids[Sfx.SUCCESS] = p.load(context, R.raw.sfx_success, 1)
        ids[Sfx.COIN] = p.load(context, R.raw.sfx_coin, 1)
        ids[Sfx.ERROR] = p.load(context, R.raw.sfx_error, 1)
        pool = p
        return p
    }

    fun play(context: Context, sfx: Sfx) {
        val prefs = TeamPrefs(context)
        if (!prefs.soundEnabled) return
        runCatching {
            val p = ensure(context.applicationContext) ?: return
            val id = ids[sfx] ?: return
            p.play(id, prefs.soundVolume.coerceIn(0f, 1f), prefs.soundVolume.coerceIn(0f, 1f), 1, 0, 1f)
        }
    }
}
