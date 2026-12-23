package app.tvremote.ui

import android.view.KeyEvent
import app.tvremote.devices.DeviceHub

/**
 * Phone volume buttons control the TV's sound (a Sonos, the TV itself, or through the Apple TV) while the app
 * is on screen. Handled in dispatchKeyEvent so nothing on screen can swallow them first,
 * and both the press and the release are consumed so the phone's own volume never moves.
 */
object VolumeKeys {
    fun handle(hub: DeviceHub, event: KeyEvent): Boolean {
        val prefs = hub.prefs
        if (!prefs.volumeKeys || (!hub.isSmart && hub.dp.sonosIp == null && hub.dp.atvCredentials == null && !hub.hasTv)) return false
        val dir = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> +1
            KeyEvent.KEYCODE_VOLUME_DOWN -> -1
            KeyEvent.KEYCODE_VOLUME_MUTE -> 0
            else -> return false
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (dir == 0) { if (event.repeatCount == 0) hub.toggleMute() } else hub.volume(dir)
        }
        return true
    }
}
