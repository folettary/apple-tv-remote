package app.tvremote.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.tvremote.core.atv.AtvButton
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.LinkStatus
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** The remote. [compact] is the version used in the floating quick remote. */
@Composable
fun RemoteScreen(hub: DeviceHub, compact: Boolean = false, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = if (compact) 16.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 20.dp),
    ) {
        Header(hub, compact)
        InputPills(hub)
        Touchpad(hub, Modifier.fillMaxWidth().aspectRatio(if (compact) 1.35f else 1.05f))
        ButtonRow(hub, compact)
        VolumeBar(hub)
    }
}

// ----------------------------------------------------------------------------- header

@Composable
private fun Header(hub: DeviceHub, compact: Boolean) {
    val atv by hub.appleTv.status.collectAsState()
    val tv by hub.tv.status.collectAsState()
    val isOn by hub.tv.isOn.collectAsState()

    val (dot, text) = when {
        atv == LinkStatus.NOT_SET_UP && tv == LinkStatus.NOT_SET_UP -> Palette.TextDim to "Set up in Settings"
        atv == LinkStatus.CONNECTED -> Palette.Green to "Connected"
        atv == LinkStatus.CONNECTING -> Palette.Amber to "Connecting…"
        atv == LinkStatus.NOT_SET_UP -> Palette.TextDim to "Apple TV not paired"
        else -> Palette.Amber to "Reconnecting…"
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                hub.prefs.atvName ?: "Living Room",
                style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                maxLines = 1,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(6.dp))
                Text(text, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
            }
        }
        PowerButton(on = isOn == true) { if (isOn == true) hub.allOff() else hub.allOn() }
    }
}

@Composable
private fun PowerButton(on: Boolean, onClick: () -> Unit) {
    val view = LocalView.current
    val bg by animateColorAsState(if (on) Palette.Green.copy(alpha = 0.16f) else Palette.SurfaceHigh, label = "power")
    val fg by animateColorAsState(if (on) Palette.Green else Palette.Red, label = "powerFg")
    Box(
        Modifier.size(56.dp).clip(CircleShape).background(bg)
            .border(1.dp, fg.copy(alpha = 0.35f), CircleShape)
            .clickable {
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.PowerSettingsNew, if (on) "Turn everything off" else "Turn everything on", tint = fg)
    }
}

// ------------------------------------------------------------------------------ inputs

@Composable
private fun InputPills(hub: DeviceHub) {
    val changes by hub.prefs.changes.collectAsState()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (changes >= 0) INPUTS.forEach { input ->
            val isAtv = input == hub.prefs.appleTvInput
            val active = selected == input
            val bg by animateColorAsState(if (active) Palette.Text else Palette.SurfaceHigh, label = "pill")
            val fg = if (active) Palette.Background else Palette.Text
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(bg)
                    .clickable { selected = input; hub.tvOnTo(input) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isAtv) {
                    Icon(Icons.Rounded.Tv, null, tint = fg, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    if (isAtv) "Apple TV" else hub.prefs.inputLabel(input),
                    color = fg,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------- touchpad

/**
 * Siri-remote-style touch surface. Swipe to move (keeps moving while you keep dragging),
 * tap the middle to select, tap near an edge to click that way, long-press to hold select.
 */
@Composable
private fun Touchpad(hub: DeviceHub, modifier: Modifier) {
    val view = LocalView.current
    val haptics = hub.prefs.haptics
    fun tick() { if (haptics) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    var touching by remember { mutableStateOf(false) }

    Box(
        modifier
            .clip(RoundedCornerShape(32.dp))
            .background(Brush.radialGradient(listOf(Color(0xFF26262C), Color(0xFF17171A)), radius = 900f))
            .border(1.dp, Palette.Outline, RoundedCornerShape(32.dp))
            .pointerInput(Unit) {
                val step = 48.dp.toPx()
                var accX = 0f
                var accY = 0f
                detectDragGestures(
                    onDragStart = { accX = 0f; accY = 0f; touching = true },
                    onDragEnd = { touching = false },
                    onDragCancel = { touching = false },
                    onDrag = { change, amount ->
                        change.consume()
                        accX += amount.x
                        accY += amount.y
                        if (abs(accX) > step && abs(accX) > abs(accY)) {
                            hub.press(if (accX > 0) AtvButton.RIGHT else AtvButton.LEFT); tick()
                            accX = 0f; accY = 0f
                        } else if (abs(accY) > step) {
                            hub.press(if (accY > 0) AtvButton.DOWN else AtvButton.UP); tick()
                            accX = 0f; accY = 0f
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = { touching = true; tryAwaitRelease(); touching = false },
                    onTap = { p ->
                        tick()
                        val dx = p.x - size.width / 2f
                        val dy = p.y - size.height / 2f
                        val inner = minOf(size.width, size.height) * 0.28f
                        if (hypot(dx, dy) < inner) {
                            hub.press(AtvButton.SELECT)
                        } else {
                            val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
                            hub.press(
                                when {
                                    angle in -45.0..45.0 -> AtvButton.RIGHT
                                    angle > 45 && angle < 135 -> AtvButton.DOWN
                                    angle < -45 && angle > -135 -> AtvButton.UP
                                    else -> AtvButton.LEFT
                                },
                            )
                        }
                    },
                    onLongPress = { tick(); hub.longPress(AtvButton.SELECT) },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        // Chevrons and the centre ring are only hints; the whole surface is touch-sensitive.
        val hint = Palette.TextDim.copy(alpha = 0.45f)
        val style = MaterialTheme.typography.headlineMedium
        Text("‹", color = hint, style = style, modifier = Modifier.align(Alignment.CenterStart).padding(start = 18.dp))
        Text("›", color = hint, style = style, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 18.dp))
        Text("˄", color = hint, style = style, modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp))
        Text("˅", color = hint, style = style, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp))
        Box(
            Modifier.fillMaxHeight(0.34f).aspectRatio(1f).clip(CircleShape)
                .background(Color.White.copy(alpha = if (touching) 0.10f else 0.04f))
                .border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape),
        )
    }
}

// ---------------------------------------------------------------------------- buttons

@Composable
private fun ButtonRow(hub: DeviceHub, compact: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        if (!compact) {
            RemoteButton(Icons.Rounded.FastRewind, "Previous", size = 44.dp, background = Color.Transparent, tint = Palette.TextDim) { hub.skip(-1) }
        }
        RemoteButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", size = 60.dp, onLongClick = { hub.press(AtvButton.HOME) }) {
            hub.press(AtvButton.MENU)
        }
        RemoteButton(Icons.Rounded.Tv, "Home", size = 60.dp, onLongClick = { hub.longPress(AtvButton.HOME) }) {
            hub.press(AtvButton.HOME)
        }
        RemoteButton(Icons.Rounded.PlayArrow, "Play/Pause", size = 60.dp) { hub.playPause() }
        if (!compact) {
            RemoteButton(Icons.Rounded.FastForward, "Next", size = 44.dp, background = Color.Transparent, tint = Palette.TextDim) { hub.skip(+1) }
        }
    }
}

// ----------------------------------------------------------------------------- volume

@Composable
fun VolumeBar(hub: DeviceHub) {
    val volume by hub.sonos.volume.collectAsState()
    val muted by hub.sonos.muted.collectAsState()
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val hasSonos = hub.prefs.sonosIp != null

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(30.dp)).background(Palette.SurfaceHigh),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoteButton(Icons.Rounded.Remove, "Volume down", size = 60.dp, background = Color.Transparent) { hub.volume(-1) }
            Row(
                Modifier.weight(1f).fillMaxHeight().clickable { hub.toggleMute() },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    "Mute",
                    tint = if (muted) Palette.Red else Palette.TextDim,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        muted -> "Muted"
                        hasSonos && volume != null -> "${if (dragging) dragValue.toInt() else volume}"
                        else -> "Volume"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            RemoteButton(Icons.Rounded.Add, "Volume up", size = 60.dp, background = Color.Transparent) { hub.volume(+1) }
        }
        if (hasSonos) {
            Slider(
                value = if (dragging) dragValue else (volume ?: 0).toFloat(),
                onValueChange = {
                    dragging = true
                    dragValue = it
                    hub.sonos.set(it.toInt())
                },
                onValueChangeFinished = { dragging = false },
                valueRange = 0f..100f,
                enabled = volume != null,
                colors = SliderDefaults.colors(
                    thumbColor = Palette.Text,
                    activeTrackColor = Palette.Text,
                    inactiveTrackColor = Palette.SurfaceHighest,
                ),
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}
