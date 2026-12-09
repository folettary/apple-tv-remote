package app.tvremote.ui

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.delay

/**
 * Phone volume buttons control the TV's sound (Sonos, or through the Apple TV) while the app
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

/** A small pill at the top that shows the volume going up or down (and the Sonos level). */
@Composable
fun VolumeHud(hub: DeviceHub, modifier: Modifier = Modifier) {
    val pulse by hub.volumePulse.collectAsState()
    val links by hub.activeLinks.collectAsState()
    val level by links.sonos.volume.collectAsState()
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(pulse) {
        if (pulse.first == 0L) return@LaunchedEffect
        visible = true
        delay(1300)
        visible = false
    }
    AnimatedVisibility(
        visible, modifier,
        enter = fadeIn() + slideInVertically { -it },
        exit = fadeOut() + slideOutVertically { -it },
    ) {
        Row(
            Modifier.padding(top = 8.dp).clip(RoundedCornerShape(50)).background(Palette.SurfaceHighest)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (pulse.second >= 0) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeDown,
                null, tint = Palette.Text, modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (!hub.isSmart && hub.dp.sonosIp != null && level != null) "Volume $level" else if (pulse.second >= 0) "Volume up" else "Volume down",
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}
