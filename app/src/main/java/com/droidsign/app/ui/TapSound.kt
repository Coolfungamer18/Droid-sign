package com.droidsign.app.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.droidsign.app.R

/** Short UI tap sound (played as a UI "sonification" sound, so it follows silent mode). */
object TapSound {
    @Volatile
    var enabled: Boolean = true

    private var pool: SoundPool? = null
    private var soundId: Int = 0

    @Volatile
    private var loaded: Boolean = false

    fun init(context: Context) {
        if (pool != null) return
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val sp = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(attributes)
            .build()
        sp.setOnLoadCompleteListener { _, _, status -> loaded = (status == 0) }
        soundId = sp.load(context.applicationContext, R.raw.tap, 1)
        pool = sp
    }

    fun play() {
        if (!enabled || !loaded) return
        pool?.play(soundId, 0.7f, 0.7f, 1, 0, 1f)
    }

    fun release() {
        pool?.release()
        pool = null
        loaded = false
    }
}
