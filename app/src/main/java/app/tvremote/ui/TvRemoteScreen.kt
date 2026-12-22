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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.platform.testTag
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
fun RemotePager(hub: DeviceHub, port: PadPort? = null, house: HouseView? = null) {
    val activeId by hub.activeTvId.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    // The remotes in this room: one page per device.
    val pages = remember(activeId, changes) { hub.remotePages() }
    val labels = pages.map { when (it) { "appletv" -> "Apple TV"; "smart" -> hub.smart?.homeLabel ?: "TV"; else -> if (hub.tvIsFire) "Fire TV" else "TV" } }
    // Out here, so the room sheet can slide away while the room under it changes.
    val pickRoom = remember { androidx.compose.runtime.mutableStateOf(false) }
    RoomPickerSheet(hub, pickRoom)
    val order = remember(changes) { hub.allTvs().map { it.first } }
    // Rooms sit side by side: the new one slides in from its side.
    RoomSlide(activeId, order, house) {
    // A fresh pager per room, so switching rooms starts on that room's first remote.
    key(activeId, pages) {
        val pager = rememberPagerState { pages.size.coerceAtLeast(1) } // saveable, so the tab comes back on the same page
        Column(Modifier.fillMaxSize()) {
            // Which room these remotes control, in small grey caps over the titles. Tap it to pick
            // another room (the same picker as the TV button).
            // Pulling down anywhere up here steps back to the house (RoomHouse.kt).
            Column(Modifier.testTag("remote-top").pullsBack(house)) {
            if (pages.isNotEmpty()) Row(
                Modifier.padding(start = 16.dp, top = 6.dp, end = 80.dp)
                    .clip(Corners.Small).clickable { if (house != null) house.stepBack() else { Haptics.tick(); pickRoom.value = true } }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    hub.activeName.uppercase(), style = SectionLabel, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.mayShorten().weight(1f, fill = false),
                )
                if (house != null) Icon(AppIcons.ExpandMore, "All rooms", tint = Palette.TextDim, modifier = Modifier.padding(start = 2.dp).size(14.dp))
            }
            // Same big sliding titles as Discover and My List, and the same TV button (house under it) on the right.
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = if (pages.isNotEmpty()) 0.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
                PageTabs(labels.ifEmpty { listOf(hub.activeName) }, pager, Modifier.weight(1f))
                if (house != null) Porthole(house) else RoomPicker(hub, pickRoom)
            }
            }
            androidx.compose.runtime.SideEffect { port?.none = pages.isEmpty() }
            if (pages.isEmpty()) {
                EmptyRoom(hub)
                return@Column
            }
            // After Play, what's happening on the TV shows inside each remote's pad, so no remote shrinks for it.
            HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), beyondViewportPageCount = 1) { page ->
                // A mostly up/down drag never slides to the other remote (see SwipeRows.kt).
                // Only the remote in front lends its pad to the bar.
                androidx.compose.runtime.CompositionLocalProvider(LocalPadPort provides port.takeIf { page == pager.currentPage }, LocalHouse provides house) {
                    DirectionLockedPage { if (pages[page] == "tv") TvRemoteScreen(hub) else RemoteScreen(hub) }
                }
            }
        }
    }
    }
}

/** A room with nothing set up yet: one clear way forward. */
@Composable
private fun EmptyRoom(hub: DeviceHub) {
    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
        EmptyState(
            "No devices in ${hub.activeName} yet",
            "Add an Apple TV, Roku, Fire TV, Google TV, Samsung TV or Sonos to control it here.",
            icon = AppIcons.SettingsRemote, action = "Add a device",
        ) { AddTv.open(hub, hub.activeTvId.value) }
    }
}

/**
 * The room's TV remote (Samsung, or the TV beside an Apple TV): the same layout as every other
 * remote. Status row, inputs, then the same pad (working as a big d-pad here: each side is that
 * arrow and the middle is OK), a small key row, and the same controls with a CH rocker beside VOL.
 */
@Composable
fun TvRemoteScreen(hub: DeviceHub) {
    val isOn by hub.activeOn.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    val pad = padState(hub, PadKind.TV)
    // While the TV is off its inputs and buttons step away and the pad takes their room; they
    // rise back into view as it turns on (the same as every remote).
    val away = controlsAway(hub, pad, PadKind.TV)
    val animate = powerMotion(hub, PadKind.TV)
    val gap = 18.dp
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
        // Status row: this TV's state and its own power (the TV only), sliding in with the page.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f)) {
                // The same words as everywhere else: "On · HDMI 2", "Standby", "Off", "Turning on…".
                val st = hub.smart
                val state = if (st != null) smartState(hub) else samsungState(hub)
                if (state != null) DeviceStatusChip(hub, st?.kindName ?: "TV", state)
                else DeviceChip("TV", Palette.TextDim, "Not set up")
            }
            AwayPower(away, animate) {
                PowerButton(on = isOn == true) { if (isOn == true) Guard.check(hub, "Turn the TV off") { hub.tvPower(false) } else hub.tvPower(true) }
            }
        }

        // The same input bar as the Apple TV remote, with the TV's own Input menu pinned at the end.
        // (A Fire TV can't change the TV's input, so it has no bar.)
        if (!hub.tvIsFire) AwayBar(away, animate) {
            Column {
                Spacer(Modifier.height(gap))
                InputBar(
                    hub,
                    remember(changes) { hub.roomInputs() },
                ) { if (!hub.tvIsRoku) InputMenuButton { hub.tvKey("KEY_SOURCE") } }
            }
        }
        Spacer(Modifier.height(gap))

        // The pad, as on every remote; here its sides are the arrow keys and the middle is OK.
        Touchpad(hub, PadKind.TV, Modifier.fillMaxWidth().weight(1f).heightIn(min = 220.dp), state = pad)

        ArriveBlock(away, animate) {
            val a = List(7) { arrival(it, 7, animate) }
            Column(Modifier.padding(top = gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                // The TV's own extra keys, where the Roku keeps ✱ and replay.
                Row(a[0].fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
                    RemoteButton(AppIcons.Settings, "Settings", size = 46.dp) { hub.tvKey("KEY_MENU") }
                    RemoteButton(AppIcons.FastRewind, "Rewind", size = 46.dp) { hub.tvKey("KEY_REWIND") }
                    RemoteButton(AppIcons.FastForward, "Fast forward", size = 46.dp) { hub.tvKey("KEY_FF") }
                }

                // The same controls as the other remotes: Back / Play-Pause, Home / Mute, VOL, and CH.
                val size = 64.dp
                val keyGap = 14.dp
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                    Column(verticalArrangement = Arrangement.spacedBy(keyGap)) {
                        Box(a[1]) { RemoteButton(AppIcons.ArrowBackIos, "Back", size = size, onLongClick = { hub.tvKey("KEY_EXIT") }) { hub.tvKey("KEY_RETURN") } }
                        Box(a[3]) {
                            RemoteButtonContent("Play/Pause", size, onClick = { hub.tvKey("KEY_PLAY") }, onLongClick = { hub.tvKey("KEY_PAUSE") }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(AppIcons.PlayArrow, null, tint = Palette.Text, modifier = Modifier.size(22.dp))
                                    Icon(AppIcons.Pause, null, tint = Palette.Text, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(keyGap)) {
                        Box(a[2]) { RemoteButton(AppIcons.Home, "Home", size = size) { hub.tvKey("KEY_HOME") } }
                        Box(a[4]) { RemoteButton(AppIcons.VolumeOff, "Mute", size = size) { hub.toggleMute() } }
                    }
                    Box(a[5]) { Rocker("VOL", { hub.tvVolume(+1) }, { hub.tvVolume(-1) }, width = size, height = size * 2 + keyGap) }
                    // A Fire TV has no channels (the keys do nothing there), so no channel rocker.
                    if (!hub.tvIsFire) Box(a[6]) { Rocker("CH", { hub.tvKey("KEY_CHUP") }, { hub.tvKey("KEY_CHDOWN") }, width = size, height = size * 2 + keyGap) }
                }
            }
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
        RepeatButton(AppIcons.Add, "$label up", Modifier.fillMaxWidth().weight(1f), action = up)
        Text(label, color = Palette.TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        RepeatButton(AppIcons.Remove, "$label down", Modifier.fillMaxWidth().weight(1f), action = down)
    }
}
