package dev.nanovoice

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log

/**
 * What tells the person, without looking, that the microphone opened (they can speak now) and that it closed (the
 * pause ended the sentence): the assistant is called by voice or with the home button, often with the screen out of
 * sight.
 */
interface ListeningCues {
    fun started()
    fun ended()

    object None : ListeningCues {
        override fun started() {}
        override fun ended() {}
    }
}

/**
 * A short tick of vibration and a short beep when listening starts, a lower beep when it ends. The beeps play on the
 * system sounds stream: silent mode or that volume at zero mutes them, the vibration stays.
 */
class ToneCues(context: Context, private val enabled: () -> Boolean) : ListeningCues {
    private val context = context.applicationContext
    private val tones by lazy { runCatching { ToneGenerator(AudioManager.STREAM_SYSTEM, 70) }.getOrNull() }

    override fun started() {
        if (!enabled()) return
        vibrate()
        beep(ToneGenerator.TONE_PROP_BEEP, 90)
    }

    override fun ended() {
        if (!enabled()) return
        beep(ToneGenerator.TONE_CDMA_PIP, 80)
    }

    private fun beep(tone: Int, ms: Int) {
        runCatching { tones?.startTone(tone, ms) }.onFailure { Log.w(TAG, "listening beep failed", it) }
    }

    private fun vibrate() = runCatching {
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return@runCatching
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        else VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE)
        vibrator.vibrate(effect)
    }.onFailure { Log.w(TAG, "listening vibration failed", it) }

    private companion object {
        const val TAG = "ListeningCues"
    }
}
