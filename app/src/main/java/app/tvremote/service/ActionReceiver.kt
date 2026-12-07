package app.tvremote.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import app.tvremote.TvRemoteApp
import app.tvremote.core.atv.AtvButton

/** Handles taps on the notification remote. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TvRemoteApp
        val hub = app.hub
        if (app.prefs.haptics) tick(context)
        when (intent.action) {
            VOL_UP -> hub.volume(+1)
            VOL_DOWN -> hub.volume(-1)
            MUTE -> hub.toggleMute()
            PLAY_PAUSE -> hub.playPause()
            UP -> hub.press(AtvButton.UP)
            DOWN -> hub.press(AtvButton.DOWN)
            LEFT -> hub.press(AtvButton.LEFT)
            RIGHT -> hub.press(AtvButton.RIGHT)
            SELECT -> hub.press(AtvButton.SELECT)
            BACK -> hub.press(AtvButton.MENU)
            HOME -> hub.press(AtvButton.HOME)
            POWER_TOGGLE -> hub.act {
                if (tv.refreshPower() == true) allOff() else allOn()
            }
        }
    }

    private fun tick(context: Context) {
        val v = context.getSystemService(Vibrator::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 29) v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
    }

    companion object {
        const val VOL_UP = "app.tvremote.VOL_UP"
        const val VOL_DOWN = "app.tvremote.VOL_DOWN"
        const val MUTE = "app.tvremote.MUTE"
        const val PLAY_PAUSE = "app.tvremote.PLAY_PAUSE"
        const val UP = "app.tvremote.UP"
        const val DOWN = "app.tvremote.DOWN"
        const val LEFT = "app.tvremote.LEFT"
        const val RIGHT = "app.tvremote.RIGHT"
        const val SELECT = "app.tvremote.SELECT"
        const val BACK = "app.tvremote.BACK"
        const val HOME = "app.tvremote.HOME"
        const val POWER_TOGGLE = "app.tvremote.POWER_TOGGLE"
    }
}
