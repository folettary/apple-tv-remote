package app.tvremote.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.automirrored.rounded.Input
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.launch

/**
 * The Remote tab: the Apple TV remote first, and a full TV remote one swipe to the side.
 * The switch at the top shows which one you're on and can be tapped too.
 */
@Composable
fun RemotePager(hub: DeviceHub) {
    val activeId by hub.activeTvId.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    // The remotes in this room: one page per device.
    val pages = remember(activeId, changes) { hub.remotePages() }
    val labels = pages.map { when (it) { "appletv" -> "Apple TV"; "smart" -> hub.smart?.homeLabel ?: "TV"; else -> if (hub.tvIsFire) "Fire TV" else "TV" } }
    // A fresh pager per room, so switching rooms starts on that room's first remote.
    key(activeId, pages) {
        val pager = rememberPagerState { pages.size.coerceAtLeast(1) } // saveable, so the tab comes back on the same page
        val pickerOpen = remember { androidx.compose.runtime.mutableStateOf(false) }
        Column(Modifier.fillMaxSize()) {
            // Same big sliding titles as Discover and My List; the room is a small picker on the right.
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                PageTabs(labels.ifEmpty { listOf(hub.activeName) }, pager, Modifier.weight(1f))
                RoomPicker(hub, pickerOpen)
            }
            // Which house you're connected to; tap for the same room list.
            HousePill(hub, Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp)) { pickerOpen.value = true }
            if (pages.isEmpty()) {
                EmptyRoom(hub)
                return@Column
            }
            // After Play: what's happening on the TV, above whichever remote is showing.
            StartingCard(hub, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp))
            HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), beyondViewportPageCount = 1) { page ->
                if (pages[page] == "tv") TvRemoteScreen(hub) else RemoteScreen(hub)
            }
        }
    }
}

/** A room with nothing set up yet: one clear way forward. */
@Composable
private fun EmptyRoom(hub: DeviceHub) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No devices in ${hub.activeName} yet", style = MaterialTheme.typography.titleMedium, color = Palette.Text)
        Text("Add an Apple TV, a TV or a Sonos to control them here.", style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
        AppButton(onClick = { AddTv.open(hub, hub.activeTvId.value) }) { Text("Add a device") }
    }
}

/** A full Samsung remote: power, inputs, d-pad, back/home/settings, volume, channels and playback. */
@Composable
fun TvRemoteScreen(hub: DeviceHub) {
    val isOn by hub.activeOn.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    Column(
        Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Status row: this TV's state and its own power (the TV only), sliding in with the page.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f)) {
                when (isOn) {
                    true -> DeviceChip("TV", Palette.Green, "On")
                    false -> DeviceChip("TV", Palette.TextDim, "Off")
                    null -> DeviceChip("TV", Palette.Amber, "Checking")
                }
            }
            PowerButton(on = isOn == true) { if (isOn == true) Guard.check(hub, "Turn the TV off") { hub.tvPower(false) } else hub.tvPower(true) }
        }

        // The same input bar as the Apple TV remote, with the TV's own Input menu pinned at the end.
        // (A Fire TV can't change the TV's input, so it has no bar.)
        if (!hub.tvIsFire) InputBar(
            hub,
            remember(changes) { hub.roomInputs() },
        ) { if (!hub.tvIsRoku) InputMenuButton { hub.tvKey("KEY_SOURCE") } }

        // D-pad, sized to the space that's left.
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth, maxHeight, 300.dp)
            DPad(side) { hub.tvKey(it) }
        }

        // Back / Home / Settings
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RemoteButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", size = 60.dp, onLongClick = { hub.tvKey("KEY_EXIT") }) { hub.tvKey("KEY_RETURN") }
            RemoteButton(Icons.Rounded.Home, "Home", size = 60.dp) { hub.tvKey("KEY_HOME") }
            RemoteButton(Icons.Rounded.Settings, "Settings", size = 60.dp) { hub.tvKey("KEY_MENU") }
        }

        // Volume rocker, mute + playback, channel rocker.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Rocker("VOL", { hub.tvVolume(+1) }, { hub.tvVolume(-1) })
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                RemoteButton(Icons.AutoMirrored.Rounded.VolumeOff, "Mute", size = 52.dp) { hub.toggleMute() }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteButton(Icons.Rounded.FastRewind, "Rewind", size = 44.dp) { hub.tvKey("KEY_REWIND") }
                    RemoteButtonContent("Play/Pause", 44.dp, onClick = { hub.tvKey("KEY_PLAY") }, onLongClick = { hub.tvKey("KEY_PAUSE") }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.PlayArrow, null, tint = Palette.Text, modifier = Modifier.size(16.dp))
                            Icon(Icons.Rounded.Pause, null, tint = Palette.Text, modifier = Modifier.size(14.dp))
                        }
                    }
                    RemoteButton(Icons.Rounded.FastForward, "Fast forward", size = 44.dp) { hub.tvKey("KEY_FF") }
                }
            }
            Rocker("CH", { hub.tvKey("KEY_CHUP") }, { hub.tvKey("KEY_CHDOWN") })
        }
    }
}

@Composable
private fun Rocker(label: String, up: () -> Unit, down: () -> Unit, width: Dp = 60.dp, height: Dp = 132.dp) {
    Column(
        Modifier.width(width).height(height).clip(RoundedCornerShape(50))
            .background(Brush.verticalGradient(listOf(Color(0xFF2A2A30), Color(0xFF202025))))
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(50)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RepeatButton(Icons.Rounded.Add, "$label up", Modifier.fillMaxWidth().weight(1f), up)
        Text(label, color = Palette.TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        RepeatButton(Icons.Rounded.Remove, "$label down", Modifier.fillMaxWidth().weight(1f), down)
    }
}

/** A round d-pad: four arrow zones on a ring with OK in the middle. Arrows repeat while held. */
@Composable
private fun DPad(side: Dp, key: (String) -> Unit) {
    val arrow = side * 0.30f
    Box(
        Modifier.size(side).clip(CircleShape)
            .background(Brush.verticalGradient(listOf(Color(0xFF222227), Color(0xFF151518))))
            .border(1.dp, Color.White.copy(alpha = 0.06f), CircleShape),
    ) {
        RepeatButton(Icons.Rounded.KeyboardArrowUp, "Up", Modifier.align(Alignment.TopCenter).size(arrow).clip(CircleShape)) { key("KEY_UP") }
        RepeatButton(Icons.Rounded.KeyboardArrowDown, "Down", Modifier.align(Alignment.BottomCenter).size(arrow).clip(CircleShape)) { key("KEY_DOWN") }
        RepeatButton(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Left", Modifier.align(Alignment.CenterStart).size(arrow).clip(CircleShape)) { key("KEY_LEFT") }
        RepeatButton(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Right", Modifier.align(Alignment.CenterEnd).size(arrow).clip(CircleShape)) { key("KEY_RIGHT") }
        RemoteButtonContent("OK", side * 0.36f, Modifier.align(Alignment.Center), background = Palette.SurfaceHighest, onClick = { key("KEY_ENTER") }) {
            Text("OK", color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
    }
}
