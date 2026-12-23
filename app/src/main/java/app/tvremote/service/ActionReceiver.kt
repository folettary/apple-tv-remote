package app.tvremote.service

import app.tvremote.devices.DeviceHub
import app.tvremote.devices.MOVIE_KEY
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
            SKIP_BACK -> hub.skip(-10)
            SKIP_FWD -> hub.skip(10)
            NEXT_RANDOM -> hub.shuffle.next()
            UP -> hub.press(AtvButton.UP)
            DOWN -> hub.press(AtvButton.DOWN)
            LEFT -> hub.press(AtvButton.LEFT)
            RIGHT -> hub.press(AtvButton.RIGHT)
            SELECT -> hub.press(AtvButton.SELECT)
            BACK -> hub.press(AtvButton.MENU)
            HOME -> hub.press(AtvButton.HOME)
            PLAY_EPISODE -> {
                val showId = intent.getStringExtra(EXTRA_SHOW) ?: return
                val key = intent.getStringExtra(EXTRA_EPISODE) ?: return
                context.getSystemService(android.app.NotificationManager::class.java).cancel(showId.hashCode())
                val pending = goAsync()
                hub.act {
                    try {
                        val t = library.byId(showId) ?: return@act
                        if (key == MOVIE_KEY) {
                            // A movie that just arrived: play it on the app the shared availability names.
                            val a = hub.availability(t.id, t.imdbId) as? DeviceHub.Availability.Streaming
                            a?.options?.firstOrNull { it.included }?.let { hub.watch(it, t.title) }
                            return@act
                        }
                        val data = library.episodes(t.id, t.imdbId, t.title)
                        val ep = data.episodes.firstOrNull { it.key == key } ?: return@act
                        library.play(t.id, t.title, ep)
                    } finally {
                        pending.finish()
                    }
                }
            }
            POWER_TOGGLE -> hub.act {
                if (refreshActivePower() == true) allOff() else allOn()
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
        const val SKIP_BACK = "app.tvremote.SKIP_BACK"
        const val SKIP_FWD = "app.tvremote.SKIP_FWD"
        const val NEXT_RANDOM = "app.tvremote.NEXT_RANDOM"
        const val UP = "app.tvremote.UP"
        const val DOWN = "app.tvremote.DOWN"
        const val LEFT = "app.tvremote.LEFT"
        const val RIGHT = "app.tvremote.RIGHT"
        const val SELECT = "app.tvremote.SELECT"
        const val BACK = "app.tvremote.BACK"
        const val HOME = "app.tvremote.HOME"
        const val POWER_TOGGLE = "app.tvremote.POWER_TOGGLE"
        const val PLAY_EPISODE = "app.tvremote.PLAY_EPISODE"
        const val EXTRA_SHOW = "show"
        const val EXTRA_EPISODE = "episode"
    }
}
