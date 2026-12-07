package app.tvremote.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tvremote.core.atv.AtvButton
import app.tvremote.devices.DeviceHub
import kotlin.math.abs

/**
 * The Apple TV remote. [compact] is the smaller version used in the floating quick remote.
 */
@Composable
fun RemoteScreen(hub: DeviceHub, compact: Boolean = false, modifier: Modifier = Modifier) {
    val atv by hub.appleTv.status.collectAsState()
    val tv by hub.tv.status.collectAsState()
    val sonos by hub.sonos.status.collectAsState()

    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = if (compact) 12.dp else 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 20.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusDot("Apple TV", atv)
            StatusDot("TV", tv)
            StatusDot("Sonos", sonos)
        }

        PowerRow(hub)

        InputRow(hub)

        DirectionPad(hub, Modifier.fillMaxWidth(if (compact) 0.72f else 0.86f))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoteButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onLongClick = { hub.press(AtvButton.HOME) }) {
                hub.press(AtvButton.MENU)
            }
            RemoteButton(Icons.Filled.Home, "Home", onLongClick = { hub.longPress(AtvButton.HOME) }) {
                hub.press(AtvButton.HOME)
            }
            RemoteButton(Icons.Filled.PlayArrow, "Play/Pause") { hub.playPause() }
        }

        if (!compact) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                RemoteButton(Icons.Filled.FastRewind, "Previous", size = 52.dp) { hub.skip(-1) }
                RemoteButton(Icons.Filled.FastForward, "Next", size = 52.dp) { hub.skip(+1) }
            }
        }

        VolumeControls(hub)
    }
}

@Composable
private fun PowerRow(hub: DeviceHub) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilledTonalButton(onClick = { hub.allOn() }, modifier = Modifier.weight(1f)) {
            Icon(Icons.Filled.PowerSettingsNew, null, tint = Color(0xFF4CD964))
            Spacer(Modifier.width(8.dp))
            Text("All on")
        }
        FilledTonalButton(onClick = { hub.allOff() }, modifier = Modifier.weight(1f)) {
            Icon(Icons.Filled.PowerSettingsNew, null, tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(8.dp))
            Text("All off")
        }
    }
}

/** One tap switches the TV to an input, turning the TV on first if it's off. */
@Composable
private fun InputRow(hub: DeviceHub) {
    val changes by hub.prefs.changes.collectAsState()
    Column(Modifier.fillMaxWidth()) {
        Text("TV input", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (changes >= 0) INPUTS.forEach { input ->
                OutlinedButton(
                    onClick = { hub.tvOnTo(input) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                ) {
                    Text(
                        if (input == hub.prefs.appleTvInput) "Apple TV" else hub.prefs.inputLabel(input),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

/**
 * Circle with arrow buttons on its edges and OK in the middle. The whole circle is also a
 * touchpad: swiping moves the selection (repeating while you keep dragging) like the Siri remote.
 */
@Composable
private fun DirectionPad(hub: DeviceHub, modifier: Modifier) {
    val view = LocalView.current
    val haptics = hub.prefs.haptics
    fun tick() { if (haptics) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }

    Box(
        modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(Unit) {
                val step = 56.dp.toPx()
                var accX = 0f
                var accY = 0f
                detectDragGestures(
                    onDragStart = { accX = 0f; accY = 0f },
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
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.align(Alignment.TopCenter).padding(top = 8.dp)) {
            RemoteButton(Icons.Filled.KeyboardArrowUp, "Up", background = Color.Transparent) { hub.press(AtvButton.UP) }
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
            RemoteButton(Icons.Filled.KeyboardArrowDown, "Down", background = Color.Transparent) { hub.press(AtvButton.DOWN) }
        }
        Box(Modifier.align(Alignment.CenterStart).padding(start = 8.dp)) {
            RemoteButton(Icons.Filled.KeyboardArrowLeft, "Left", background = Color.Transparent) { hub.press(AtvButton.LEFT) }
        }
        Box(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp)) {
            RemoteButton(Icons.Filled.KeyboardArrowRight, "Right", background = Color.Transparent) { hub.press(AtvButton.RIGHT) }
        }
        Box(
            Modifier
                .size(96.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { tick(); hub.press(AtvButton.SELECT) },
                        onLongPress = { tick(); hub.longPress(AtvButton.SELECT) },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Text("OK", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
fun VolumeControls(hub: DeviceHub) {
    val volume by hub.sonos.volume.collectAsState()
    val muted by hub.sonos.muted.collectAsState()
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            RemoteButton(
                Icons.AutoMirrored.Filled.VolumeDown, "Volume down",
                shape = RoundedCornerShape(20.dp), size = 64.dp,
            ) { hub.volume(-1) }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                Text(
                    when {
                        muted -> "Muted"
                        volume != null -> "Sonos ${if (dragging) dragValue.toInt() else volume}"
                        hub.prefs.sonosIp == null -> "Volume"
                        else -> "Sonos"
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.height(4.dp))
                RemoteButton(
                    Icons.AutoMirrored.Filled.VolumeOff, "Mute", size = 40.dp,
                    tint = if (muted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                ) { hub.toggleMute() }
            }
            RemoteButton(
                Icons.AutoMirrored.Filled.VolumeUp, "Volume up",
                shape = RoundedCornerShape(20.dp), size = 64.dp,
            ) { hub.volume(+1) }
        }
        if (hub.prefs.sonosIp != null) Slider(
            value = if (dragging) dragValue else (volume ?: 0).toFloat(),
            onValueChange = {
                dragging = true
                dragValue = it
                hub.sonos.set(it.toInt())
            },
            onValueChangeFinished = { dragging = false },
            valueRange = 0f..100f,
            enabled = volume != null,
        )
    }
}
