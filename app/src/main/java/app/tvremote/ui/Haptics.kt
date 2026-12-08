package app.tvremote.ui

import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import app.tvremote.TvRemoteApp

/**
 * Vibration for the remote, through the vibrator itself. View haptics follow the phone's
 * "touch feedback" setting (often off on Samsung), so they can do nothing at all.
 */
object Haptics {
    private val vibrator: Vibrator? by lazy { TvRemoteApp.instance.getSystemService(Vibrator::class.java) }
    private val on get() = TvRemoteApp.instance.prefs.haptics

    private fun play(predefined: Int, fallbackMs: Long, amplitude: Int) {
        if (!on) return
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= 29) v.vibrate(VibrationEffect.createPredefined(predefined))
        else v.vibrate(VibrationEffect.createOneShot(fallbackMs, amplitude))
    }

    /** Light tick: each step while swiping on the touchpad, volume repeats. */
    fun tick() = play(if (Build.VERSION.SDK_INT >= 29) VibrationEffect.EFFECT_TICK else 0, 8, 60)

    /** Crisp click: button presses and taps on the touchpad. */
    fun click() = play(if (Build.VERSION.SDK_INT >= 29) VibrationEffect.EFFECT_CLICK else 0, 14, 140)

    /** Heavier thud: long presses and power. */
    fun heavy() = play(if (Build.VERSION.SDK_INT >= 29) VibrationEffect.EFFECT_HEAVY_CLICK else 0, 24, 220)
}
