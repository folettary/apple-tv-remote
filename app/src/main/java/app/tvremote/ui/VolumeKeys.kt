package app.tvremote.ui

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

/**
 * A small pill at the top while the volume changes. With a Sonos its level is a bar that fills
 * and settles like liquid, the number rolling beside it; without one, the speaker gives a small
 * push each time and the words say which way.
 */
@Composable
fun VolumeHud(hub: DeviceHub, modifier: Modifier = Modifier) {
    val pulse by hub.volumePulse.collectAsState()
    val links by hub.activeLinks.collectAsState()
    val level by links.sonos.volume.collectAsState()
    var visible by remember { mutableStateOf(false) }
    val push = remember { Animatable(1f) }
    LaunchedEffect(pulse) {
        if (pulse.first == 0L) return@LaunchedEffect
        visible = true
        launch { push.animateTo(1.22f, tween(70)); push.animateTo(1f, Motion.pop()) }
        delay(1300)
        visible = false
    }
    AnimatedVisibility(
        visible, modifier,
        enter = fadeIn(tween(120)) + slideInVertically(Motion.bouncy()) { -it } + scaleIn(Motion.bouncy(), initialScale = 0.86f),
        exit = fadeOut(tween(180)) + slideOutVertically(tween(260, easing = Motion.Glide)) { -it } + scaleOut(tween(260, easing = Motion.Glide), targetScale = 0.9f),
    ) {
        Row(
            Modifier.padding(top = 8.dp).clip(RoundedCornerShape(50)).background(Palette.SurfaceHighest)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (pulse.second >= 0) AppIcons.VolumeUp else AppIcons.VolumeDown,
                null, tint = Palette.Text, modifier = Modifier.size(18.dp).graphicsLayer { scaleX = push.value; scaleY = push.value },
            )
            Spacer(Modifier.width(10.dp))
            val known = level.takeIf { !hub.isSmart && hub.dp.sonosIp != null }
            if (known != null) {
                LevelBar(known / 100f)
                Spacer(Modifier.width(10.dp))
                RollingCount(known) {
                    Text("$it", Modifier.widthIn(min = 24.dp).semantics { contentDescription = "Volume $it" }, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
                }
            } else Text(if (pulse.second >= 0) "Volume up" else "Volume down", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** The level as liquid: it overshoots a touch as it moves, and its end swells while it does. */
@Composable
private fun LevelBar(level: Float) {
    val to = level.coerceIn(0f, 1f)
    val fill by animateFloatAsState(to, spring(dampingRatio = 0.55f, stiffness = 260f), label = "level")
    Canvas(Modifier.size(width = 120.dp, height = 14.dp)) {
        val h = 6.dp.toPx()
        val y = (size.height - h) / 2f
        val r = CornerRadius(h / 2f, h / 2f)
        drawRoundRect(Color.White.copy(alpha = 0.13f), Offset(0f, y), Size(size.width, h), r)
        val x = (size.width * fill).coerceIn(0f, size.width)
        if (x > 0f) drawRoundRect(Palette.Accent, Offset(0f, y), Size(maxOf(x, h), h), r)
        val moving = (abs(to - fill) * 14f).coerceAtMost(1f)
        if (x > 0f) drawCircle(Palette.Accent, h / 2f + 3.dp.toPx() * moving, Offset(x.coerceIn(h / 2f, size.width - h / 2f), size.height / 2f))
    }
}
