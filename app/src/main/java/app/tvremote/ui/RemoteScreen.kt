package app.tvremote.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.automirrored.rounded.Input
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.TvRemoteApp
import app.tvremote.core.atv.AtvButton
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.LinkStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * The remote, laid out like the Siri Remote: a big touch surface, then Back / TV,
 * Play-Pause / Mute, and a volume rocker on the right. [compact] is the floating quick remote.
 */
@Composable
fun RemoteScreen(hub: DeviceHub, compact: Boolean = false, modifier: Modifier = Modifier) {
    Column(
        (if (compact) modifier.fillMaxWidth() else modifier.fillMaxSize())
            .padding(horizontal = 20.dp, vertical = if (compact) 16.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 18.dp),
    ) {
        Header(hub, compact)
        SourceBar(hub)
        if (!compact) NowPlayingStrip(hub)
        Touchpad(
            hub,
            if (compact) Modifier.fillMaxWidth().aspectRatio(1.45f)
            else Modifier.fillMaxWidth().weight(1f).heightIn(min = 220.dp),
        )
        Controls(hub, if (compact) 60.dp else 68.dp)
    }
}

// ------------------------------------------------------------------------ now playing

/**
 * What's on right now, between the inputs and the touchpad; gone when nothing is playing.
 * Roku: the app, play or pause, a progress bar and skip buttons. Apple TV: playing or paused
 * (title, artwork and a seek bar come with the AirPlay connection). Shared with the notification.
 */
@Composable
private fun NowPlayingStrip(hub: DeviceHub) {
    // The same live answer the notification shows.
    val now by hub.nowPlaying.collectAsState()
    // While the Starting card follows a launch, it speaks for what's on.
    val launching by hub.launches.launch.collectAsState()
    // While playing, the position keeps moving between updates so the bar glides.
    var tick by remember { mutableStateOf(0L) }
    LaunchedEffect(now) { while (now?.paused == false && now?.positionMs != null) { kotlinx.coroutines.delay(500); tick = System.currentTimeMillis() } }
    androidx.compose.animation.AnimatedVisibility(
        visible = now != null && launching == null,
        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically(),
    ) {
        val n = now ?: return@AnimatedVisibility
        val pos = n.positionNow(maxOf(tick, System.currentTimeMillis()))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Palette.Surface).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val art: Any? = n.artwork ?: n.artworkUrl
                if (art != null) {
                    coil.compose.AsyncImage(
                        model = art, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(Palette.SurfaceHigh),
                    )
                    Spacer(Modifier.width(10.dp))
                } else {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (n.paused) Palette.Amber else Palette.Green))
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        n.title ?: if (n.paused) "Paused" else "Playing",
                        style = MaterialTheme.typography.titleSmall, color = Palette.Text, maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    n.subtitle?.let {
                        Text(
                            it, style = MaterialTheme.typography.bodySmall, color = Palette.Text, maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        listOfNotNull(
                            if (n.title != null && n.paused) "Paused" else null,
                            listOfNotNull(n.app?.takeIf { it != n.title }, "on ${n.device}").joinToString(" "),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                if (pos != null) RepeatButton(Icons.Rounded.Replay10, "Back", Modifier.size(40.dp)) { hub.skip(-10) }
                androidx.compose.material3.IconButton(onClick = { Haptics.click(); hub.playPause() }) {
                    Icon(if (n.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (n.paused) "Play" else "Pause", tint = Palette.Text)
                }
                if (pos != null) RepeatButton(Icons.Rounded.Forward10, "Forward", Modifier.size(40.dp)) { hub.skip(10) }
            }
            val dur = n.durationMs
            if (pos != null && dur != null && dur > 0) SeekBar(pos, dur, n.canSeek) { hub.seekTo(it) }
            val ap by hub.airplay.status.collectAsState()
            if (n.device == "Apple TV" && n.title == null && ap == app.tvremote.devices.AirPlayStatus.NEEDS_PAIRING) Text(
                "For the title and drag-to-seek, pair Now Playing once in Settings > Rooms > ${hub.activeName}.",
                style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
            )
        }
    }
}

/**
 * Progress, and on the Apple TV a bar you drag to jump: a time bubble follows your finger and
 * the jump happens only when you let go. A tap does nothing, so a brush can't move the show.
 */
@Composable
private fun SeekBar(pos: Long, dur: Long, canSeek: Boolean, onSeek: (Long) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val frac = drag ?: (pos.toFloat() / dur).coerceIn(0f, 1f)
    val shown = drag?.let { (it * dur).toLong() } ?: pos
    val thick by androidx.compose.animation.core.animateDpAsState(if (drag != null) 8.dp else 4.dp, label = "bar")
    Column {
        Box(
            Modifier.fillMaxWidth().height(22.dp).then(
                if (!canSeek) Modifier else Modifier.pointerInput(dur) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f); Haptics.tick() },
                        onDragEnd = { drag?.let { onSeek((it * dur).toLong()) }; Haptics.click(); drag = null },
                        onDragCancel = { drag = null },
                    ) { change, _ ->
                        change.consume()
                        drag = (change.position.x / size.width).coerceIn(0f, 1f)
                    }
                },
            ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(thick).clip(RoundedCornerShape(4.dp)).background(Palette.SurfaceHighest)) {
                Box(Modifier.fillMaxWidth(frac).height(thick).background(if (drag != null) Palette.Accent else Palette.Text))
            }
            if (canSeek) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                val x = maxWidth * frac - 7.dp
                Box(Modifier.padding(start = x.coerceAtLeast(0.dp)).size(14.dp).clip(CircleShape).background(if (drag != null) Palette.Accent else Palette.Text))
            }
        }
        Row {
            Text(
                clockText(shown),
                style = MaterialTheme.typography.labelSmall,
                color = if (drag != null) Palette.Accent else Palette.TextDim,
                fontWeight = if (drag != null) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.weight(1f),
            )
            Text("-" + clockText((dur - shown).coerceAtLeast(0)), style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
        }
    }
}

private fun clockText(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

// ----------------------------------------------------------------------------- header

@Composable
private fun Header(hub: DeviceHub, compact: Boolean) {
    val activeId by hub.activeTvId.collectAsState()
    val atv by hub.appleTv.status.collectAsState()
    val isOn by hub.activeOn.collectAsState()
    val awake by hub.appleTv.awake.collectAsState()
    val smartTv = hub.smart
    val rokuStatus by (smartTv?.status ?: hub.roku.status).collectAsState()
    val rokuControl by hub.roku.controlAllowed.collectAsState()
    val roku = activeId.isNotEmpty() && hub.isSmart
    val smartName = smartTv?.kindName ?: "TV"

    // Each device's on/off state, spelled out. Connection problems replace the state so
    // "off" never hides "can't reach it".
    val tvChip: Pair<Color, String>? = when {
        roku -> null
        !hub.hasTv -> null
        isOn == true -> Palette.Green to "On"
        isOn == false -> Palette.TextDim to "Off"
        hub.tvIsRoku && hub.roku.isPlayer -> Palette.TextDim to "Ready"
        else -> Palette.Amber to "Checking"
    }
    val atvChip: Pair<Color, String>? = if (roku) null else when (atv) {
        LinkStatus.NOT_SET_UP -> null
        LinkStatus.CONNECTING -> Palette.Amber to "Connecting"
        LinkStatus.OFFLINE -> Palette.Red to "Can't reach"
        LinkStatus.CONNECTED -> when (awake) {
            true -> Palette.Green to "On"
            false -> Palette.TextDim to "Asleep"
            null -> Palette.Green to "Connected"
        }
    }
    val rokuChip: Pair<Color, String>? = if (!roku) null else when {
        isOn == true -> Palette.Green to "On"
        isOn == false && rokuStatus == LinkStatus.OFFLINE -> Palette.TextDim to "Off or unreachable"
        isOn == false -> Palette.TextDim to "Off"
        // A Roku player can't tell whether the TV is on: it only knows once we turn it on or see playback.
        hub.tvIsRoku && hub.roku.isPlayer -> Palette.TextDim to "Ready"
        else -> Palette.Amber to "Checking"
    }

    // Full screen: one status row (device states, Apps, power). The room and which remote this is
    // live in the big titles above the pages. The compact quick remote keeps its own name row.
    if (!compact) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (tvChip == null && atvChip == null && rokuChip == null) DeviceChip("Not set up", Palette.TextDim, "")
                tvChip?.let { (c, t) -> DeviceChip("TV", c, t) }
                atvChip?.let { (c, t) -> DeviceChip("Apple TV", c, t) }
                rokuChip?.let { (c, t) -> DeviceChip(smartName, c, t) }
                if (roku && hub.isRoku && !rokuControl) DeviceChip("Buttons", Palette.Red, "Blocked on TV")
            }
            Spacer(Modifier.width(8.dp))
            AppsButton(hub); Spacer(Modifier.width(8.dp))
            PowerButton(on = isOn == true) { if (isOn == true) Guard.check(hub, "Turn off") { hub.allOff() } else hub.allOn() }
        }
        return
    }
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TvSwitcher(hub, compact, Modifier.weight(1f))
            if (!compact) { AppsButton(hub); Spacer(Modifier.width(8.dp)) }
            PowerButton(on = isOn == true) { if (isOn == true) Guard.check(hub, "Turn off") { hub.allOff() } else hub.allOn() }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (tvChip == null && atvChip == null && rokuChip == null) DeviceChip("Not set up", Palette.TextDim, "")
            tvChip?.let { (c, t) -> DeviceChip("TV", c, t) }
            atvChip?.let { (c, t) -> DeviceChip("Apple TV", c, t) }
            rokuChip?.let { (c, t) -> DeviceChip(smartName, c, t) }
            if (roku && hub.isRoku && !rokuControl) DeviceChip("Buttons", Palette.Red, "Blocked on TV")
        }
    }
}

/** The room, small, at the top right of the Remote tab: tap to pick another TV or add one. */
@Composable
internal fun RoomPicker(hub: DeviceHub, open: androidx.compose.runtime.MutableState<Boolean>? = null) = TvSwitcher(hub, compact = false, modifier = Modifier, small = true, openState = open)

/**
 * The house pill's look: the house whose Wi-Fi you're on (green), or grey "No house". It says
 * nothing about the TV: the check/cross on the TV button does that. Null while the first check runs.
 */
@Composable
private fun houseState(hub: DeviceHub): Pair<String, Color>? {
    val here by hub.hereHouse.collectAsState()
    val ready by hub.playReady.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    val name = remember(here, changes) { hub.houseName(here) }
    return when {
        name != null -> name to Palette.Green
        ready == false -> "No house" to Palette.TextDim
        else -> null
    }
}

/**
 * Which house you're connected to: "⌂ Dad's House" with a green house while you're on its
 * Wi-Fi, grey "No house" off every house's Wi-Fi. [short] keeps the first word ("Dad's").
 * With [fitIn], the pill never takes more than that width: the name goes, the house stays,
 * rather than anything being cut off or overlapping.
 */
@Composable
internal fun HousePill(hub: DeviceHub, modifier: Modifier = Modifier, short: Boolean = false, fitIn: Dp? = null, onClick: (() -> Unit)? = null) {
    val (label, color) = houseState(hub) ?: return
    val text = if (short && color == Palette.Green) label.substringBefore(' ') else label
    val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val showName = fitIn == null || remember(text, style, density) {
        with(density) { measurer.measure(text, style, maxLines = 1).size.width.toDp() }
    } + PillChrome <= fitIn
    if (fitIn != null && !showName && fitIn < PillIconOnly) return
    Row(
        modifier.clip(RoundedCornerShape(50)).then(if (onClick != null) Modifier.clickable { Haptics.click(); onClick() } else Modifier)
            .background(Palette.SurfaceHigh)
            .then(if (showName) Modifier.padding(start = 9.dp, end = 11.dp) else Modifier.size(PillIconOnly))
            .then(if (showName) Modifier.height(32.dp) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.Home, if (showName) null else label, tint = color, modifier = Modifier.size(16.dp))
        if (showName) {
            Spacer(Modifier.width(5.dp))
            Text(
                text, style = style,
                color = if (color == Palette.Green) Palette.Text else Palette.TextDim,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}

/** The pill around its text: start padding, icon, gap, end padding. */
private val PillChrome = 9.dp + 16.dp + 5.dp + 11.dp + 2.dp
private val PillIconOnly = 32.dp

/**
 * Where Play will go: "▶ Living Room · Apple TV", tap to play somewhere else. Shown on Discover,
 * My List and title pages. It's the same room switch as the Remote tab's.
 */
@Composable
internal fun PlayTarget(hub: DeviceHub, modifier: Modifier = Modifier, roomOnly: Boolean = false, bare: Boolean = false) =
    TvSwitcher(hub, compact = roomOnly, modifier = if (roomOnly) modifier.widthIn(max = 130.dp) else modifier, small = true, playTarget = true, bare = bare)

/**
 * Where Play goes, as a round TV button for the top bar of Discover and My List: a green dot
 * when that room's TV is on. Tap for the rooms, each with the device it plays on.
 */
@Composable
internal fun PlayTargetButton(hub: DeviceHub, modifier: Modifier = Modifier) =
    TvSwitcher(hub, compact = true, modifier = modifier, small = true, playTarget = true, iconOnly = true)

/** The device in the active room that Play goes to: the Apple TV if there is one, else the smart TV. */
internal fun playerName(hub: DeviceHub): String? = when {
    hub.hasAppleTv -> "Apple TV"
    hub.smart != null -> hub.smart?.kindName
    hub.hasTv -> "Samsung TV"
    else -> null
}

/** The same for any room, from what's set up in it (for the room list). */
internal fun roomPlayerName(hub: DeviceHub, roomId: String): String? {
    val d = hub.devicesIn(roomId)
    return when {
        "appletv" in d -> "Apple TV"
        "roku" in d -> "Roku"
        "googletv" in d -> "Google TV"
        "firetv" in d -> "Fire TV"
        "samsung" in d -> "Samsung TV"
        else -> null
    }
}

/**
 * The TV's name, which doubles as the switcher: tap it to pick another TV or add one.
 * Everything (remote, Apps, Play, notification) follows the TV picked here.
 */
@Composable
private fun TvSwitcher(hub: DeviceHub, compact: Boolean, modifier: Modifier, small: Boolean = false, playTarget: Boolean = false, bare: Boolean = false, iconOnly: Boolean = false, openState: androidx.compose.runtime.MutableState<Boolean>? = null) {
    val activeId by hub.activeTvId.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    val ownOpen = remember { mutableStateOf(false) }
    var open by (openState ?: ownOpen)
    val house = if (playTarget && !compact) houseState(hub) else null
    val tvs = remember(changes, activeId) { hub.allTvs() }
    val here by hub.hereHouse.collectAsState()
    // With more than one house: rooms grouped under their house, the house you're at first.
    // A room at a house you're not at says so.
    val groups = remember(changes, activeId, here) {
        if (!hub.hasHouses) listOf(null to tvs.map { it to false })
        else hub.housesWithRooms().filter { it.second.isNotEmpty() }
            .map { (h, rooms) -> h.name to rooms.map { it to (here != null && h.id != here) } }
    }
    val name = remember(changes, activeId) {
        if (!playTarget || compact) hub.activeName else listOfNotNull(hub.activeName, playerName(hub) ?: "not set up").joinToString(" · ")
    }
    val on by hub.activeOn.collectAsState()
    Box(modifier) {
        if (iconOnly) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            // Which house, next to the TV button (whose check/cross says whether devices answer).
            // It takes only the room the page titles leave, so it never runs into them.
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).padding(start = 8.dp, end = 8.dp), contentAlignment = Alignment.CenterEnd) {
                HousePill(hub, Modifier.widthIn(max = maxWidth), short = true, fitIn = maxWidth) { open = true }
            }
            Box(Modifier.size(40.dp)) {
            Box(
                Modifier.tactile(CircleShape) { open = true }.size(40.dp).background(Palette.SurfaceHigh),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Tv, "Play in $name", tint = Palette.Text, modifier = Modifier.size(20.dp)) }
            // At a glance: can the app reach any of your devices right now (on or off doesn't matter)?
            // Green check: yes. Red cross: nothing answers. Nothing while the first check runs.
            val ready by hub.playReady.collectAsState()
            ready?.let { ok ->
                Box(
                    Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp).size(18.dp).clip(CircleShape).background(Palette.Background).padding(2.dp)
                        .clip(CircleShape).background(if (ok) Palette.Green else Palette.Red),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (ok) Icons.Rounded.Check else Icons.Rounded.Close,
                        if (ok) "Connected to your devices" else "Can't reach any of your devices",
                        tint = Color.White, modifier = Modifier.size(10.dp),
                    )
                }
            }
            }
        } else Row(
            Modifier.clip(RoundedCornerShape(12.dp)).clickable { Haptics.click(); open = true }
                .then(if (playTarget && !bare) Modifier.background(Palette.SurfaceHigh).padding(start = 8.dp, end = 6.dp, top = 4.dp, bottom = 4.dp) else Modifier)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (house != null) {
                // Title pages: the house first, in its state's color, then the room and player.
                Icon(Icons.Rounded.Home, null, tint = house.second, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    house.first, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                    color = if (house.second == Palette.Green) Palette.Text else Palette.TextDim,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 120.dp),
                )
                Text(" · ", style = MaterialTheme.typography.labelLarge, color = Palette.TextDim, maxLines = 1)
            } else if (playTarget) {
                Icon(Icons.Rounded.PlayArrow, null, tint = Palette.Accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                name,
                style = when { small -> MaterialTheme.typography.labelLarge; compact -> MaterialTheme.typography.titleLarge; else -> MaterialTheme.typography.headlineSmall },
                fontWeight = if (small) FontWeight.Medium else FontWeight.Bold,
                color = if (small) Palette.TextDim else Palette.Text,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(androidx.compose.material.icons.Icons.Rounded.ExpandMore, if (playTarget) "Play on another TV" else "Switch TV", tint = Palette.TextDim, modifier = if (small) Modifier.size(18.dp) else Modifier)
        }
        androidx.compose.material3.DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Palette.SurfaceHigh, shape = RoundedCornerShape(18.dp)) {
            if (playTarget) Text("PLAY IN", style = SectionLabel, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            groups.forEach { (house, rooms) ->
            if (house != null) Text(house.uppercase(), style = SectionLabel, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp))
            rooms.forEach { (room, away) ->
                val (id, label) = room
                androidx.compose.material3.DropdownMenuItem(
                    text = {
                        Column {
                            Text(label, fontWeight = if (id == activeId) FontWeight.Bold else FontWeight.Normal, color = if (away) Palette.TextDim else Palette.Text)
                            if (playTarget) Text(roomPlayerName(hub, id) ?: "Nothing set up", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                            if (away) Text("Not on this Wi-Fi", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                        }
                    },
                    leadingIcon = {
                        Icon(
                            if (id == activeId) Icons.Rounded.CheckCircle else Icons.Rounded.Tv, null,
                            tint = if (id == activeId) Palette.Green else Palette.TextDim,
                        )
                    },
                    onClick = { open = false; if (id != activeId) { Haptics.click(); hub.switchTo(id) } },
                )
            }
            }
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("Add a room") },
                leadingIcon = { Icon(Icons.Rounded.Add, null, tint = Palette.Accent) },
                onClick = { open = false; AddTv.open(hub) },
            )
        }
    }
}

/** "● TV  On" with the dot and state in the state's color. */
@Composable
internal fun DeviceChip(device: String, color: Color, state: String) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Palette.Surface).padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(device, style = MaterialTheme.typography.labelMedium, color = Palette.Text)
        if (state.isNotEmpty()) {
            Spacer(Modifier.width(5.dp))
            Text(state, style = MaterialTheme.typography.labelMedium, color = color)
        }
    }
}

@Composable
/**
 * The power button says what it will do ("Turn on" / "Turn off"); whether things are on is
 * shown by the status chips beside it, never by this button.
 */
internal fun PowerButton(on: Boolean, onClick: () -> Unit) {
    val bg = Palette.SurfaceHigh
    val fg = Palette.Text
    Row(
        Modifier.height(40.dp).clip(RoundedCornerShape(50)).background(bg)
            .clickable {
                Haptics.heavy()
                onClick()
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.PowerSettingsNew, null, tint = fg, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (on) "Turn off" else "Turn on", color = fg, style = MaterialTheme.typography.labelLarge)
    }
}

// ------------------------------------------------------------------------------ inputs

/** One segmented strip of inputs. Tapping one turns the TV on to it if it's off. */
/** The Samsung TV's inputs. Their names belong to the room (Settings > Rooms). */
val INPUTS = listOf("HDMI1", "HDMI2", "HDMI3", "HDMI4")

@Composable
private fun SourceBar(hub: DeviceHub) {
    val changes by hub.prefs.changes.collectAsState()
    val inputs = remember(changes, hub.activeTvId.collectAsState().value) { hub.roomInputs() }
    if (inputs.isNotEmpty()) InputBar(hub, inputs)
}

/**
 * The input bar, identical on every remote: a pill of inputs that scrolls sideways, the last one
 * picked lit up. [pinned] sits at the right edge outside the scroll, so it's never cut off.
 */
@Composable
internal fun InputBar(hub: DeviceHub, inputs: List<Pair<String, String>>, pinned: (@Composable () -> Unit)? = null) {
    val activeId by hub.activeTvId.collectAsState()
    val roomInput by hub.roomInput.collectAsState()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Surface).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            inputs.forEach { (input, label) ->
                val active = roomInput[activeId] == input
                val bg by animateColorAsState(if (active) Palette.SurfaceHighest else Color.Transparent, label = "src")
                Text(
                    label,
                    color = if (active) Palette.Text else Palette.TextDim,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(bg)
                        .clickable {
                            Haptics.tick()
                            if (roomInput[activeId] == input) hub.tvOnTo(input) else Guard.check(hub, "Switch to $label") { hub.tvOnTo(input) }
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
        if (pinned != null) {
            Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(22.dp).background(Palette.Outline))
            pinned()
        }
    }
}

/** The TV's own input menu, as a solid button so it reads as a button, not another input. */
@Composable
internal fun InputMenuButton(onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(Palette.SurfaceHighest).clickable { Haptics.click(); onClick() }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Rounded.Input, null, tint = Palette.Text, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Input", color = Palette.Text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

// ---------------------------------------------------------------------------- touchpad

/**
 * Siri-remote-style touch surface. Swipe to move (keeps moving while you keep dragging),
 * tap the middle to select, tap near an edge to click that way, long-press to hold select.
 * A soft light follows your finger so you can see where you are.
 */
@Composable
private fun Touchpad(hub: DeviceHub, modifier: Modifier) {
    val view = LocalView.current
    val haptics = hub.prefs.haptics
    fun tick() { if (haptics) Haptics.tick() }
    var touch by remember { mutableStateOf<Offset?>(null) }
    val glow by animateFloatAsState(if (touch != null) 1f else 0f, label = "glow")
    var lastTouch by remember { mutableStateOf(Offset.Zero) }
    val shape = RoundedCornerShape(36.dp)

    Box(
        modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFF222227), Color(0xFF151518))))
            .border(1.dp, Color.White.copy(alpha = 0.06f), shape)
            .drawBehind {
                if (glow > 0f) {
                    drawCircle(
                        Brush.radialGradient(
                            listOf(Color.White.copy(alpha = 0.10f * glow), Color.Transparent),
                            center = lastTouch, radius = 150.dp.toPx(),
                        ),
                        radius = 150.dp.toPx(), center = lastTouch,
                    )
                }
            }
            // Watches the finger without consuming anything, just to place the light.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val c = e.changes.firstOrNull() ?: continue
                        if (c.pressed) { touch = c.position; lastTouch = c.position } else touch = null
                    }
                }
            }
            .pointerInput(Unit) {
                val step = 44.dp.toPx()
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
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { p ->
                        Haptics.click()
                        val dx = p.x - size.width / 2f
                        val dy = p.y - size.height / 2f
                        val inner = minOf(size.width, size.height) * 0.30f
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
                    onLongPress = { Haptics.heavy(); hub.longPress(AtvButton.SELECT) },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        // Quiet hints only: four edge dots and a center ring. The whole surface is live.
        val hint = Color.White.copy(alpha = 0.18f)
        listOf(Alignment.TopCenter, Alignment.BottomCenter, Alignment.CenterStart, Alignment.CenterEnd).forEach { a ->
            Box(Modifier.align(a).padding(18.dp).size(5.dp).clip(CircleShape).background(hint))
        }
        Box(
            Modifier.size(76.dp).clip(CircleShape)
                .border(1.5.dp, Color.White.copy(alpha = 0.08f + 0.10f * glow), CircleShape),
        )
        Text(
            "Swipe to move · tap to select",
            color = Color.White.copy(alpha = 0.22f),
            fontSize = 11.sp,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp),
        )
    }
}

// ---------------------------------------------------------------------------- buttons

@Composable
private fun Controls(hub: DeviceHub, size: Dp) {
    val sonosMuted by hub.sonos.muted.collectAsState()
    val activeId by hub.activeTvId.collectAsState()
    val muted = sonosMuted && activeId == app.tvremote.data.LIVING_ROOM
    val gap = 14.dp
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            RemoteButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", size = size, onLongClick = { hub.press(AtvButton.HOME) }) {
                hub.press(AtvButton.MENU)
            }
            PlayPauseButton(size) { hub.playPause() }
        }
        Spacer(Modifier.width(gap + 6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            RemoteButton(Icons.Rounded.Tv, "Home", size = size, onLongClick = { hub.longPress(AtvButton.HOME) }) {
                hub.press(AtvButton.HOME)
            }
            RemoteButton(
                if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                if (muted) "Unmute" else "Mute",
                size = size,
                tint = if (muted) Palette.Red else Palette.Text,
            ) { hub.toggleMute() }
        }
        Spacer(Modifier.width(gap + 6.dp))
        VolumeRocker(hub, width = size, height = size * 2 + gap)
    }
}

@Composable
private fun PlayPauseButton(size: Dp, onClick: () -> Unit) {
    // The Apple TV doesn't report play state over this protocol, so show both glyphs, like the remote.
    RemoteButtonContent("Play/Pause", size, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.PlayArrow, null, tint = Palette.Text, modifier = Modifier.size(20.dp))
            Icon(Icons.Rounded.Pause, null, tint = Palette.Text, modifier = Modifier.size(18.dp))
        }
    }
}

// ----------------------------------------------------------------------------- volume

/** Tall +/− pill like the Siri Remote's. Hold to keep changing; shows the Sonos level if there is one. */
@Composable
private fun VolumeRocker(hub: DeviceHub, width: Dp, height: Dp) {
    val volume by hub.sonos.volume.collectAsState()
    val activeId by hub.activeTvId.collectAsState()
    val hasSonos = hub.dp.sonosIp != null && activeId.isNotEmpty()
    Column(
        Modifier.width(width).height(height).clip(RoundedCornerShape(50))
            .background(Brush.verticalGradient(listOf(Color(0xFF2A2A30), Color(0xFF202025))))
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(50)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RepeatButton(Icons.Rounded.Add, "Volume up", Modifier.fillMaxWidth().weight(1f)) { hub.volume(+1) }
        Text(
            if (hasSonos && volume != null) "$volume" else "VOL",
            color = Palette.TextDim,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
        RepeatButton(Icons.Rounded.Remove, "Volume down", Modifier.fillMaxWidth().weight(1f)) { hub.volume(-1) }
    }
}

@Composable
internal fun RepeatButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, action: () -> Unit) {
    val view = LocalView.current
    val haptics = TvRemoteApp.instance.prefs.haptics
    val scope = rememberCoroutineScope()
    var pressed by remember { mutableStateOf(false) }
    val bg by animateColorAsState(if (pressed) Color.White.copy(alpha = 0.08f) else Color.Transparent, label = "rep")
    Box(
        modifier.background(bg).pointerInput(Unit) {
            detectTapGestures(onPress = {
                pressed = true
                if (haptics) Haptics.click()
                action()
                val repeater = scope.launch {
                    delay(420)
                    while (true) { action(); if (haptics) Haptics.tick(); delay(130) }
                }
                tryAwaitRelease()
                repeater.cancel()
                pressed = false
            })
        },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = Palette.Text)
    }
}




// ------------------------------------------------------------------------------- apps

/** "Apps" pill beside power: opens your streaming apps as a big icon grid, plus every Apple TV app. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AppsButton(hub: DeviceHub) {
    var open by remember { mutableStateOf(false) }
    // Just the icon: the status chips beside it need the room.
    Box(
        Modifier.tactile(CircleShape) { open = true }.size(40.dp).background(Palette.SurfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Apps, "Apps", tint = Palette.Text, modifier = Modifier.size(20.dp))
    }
    if (open) AppsSheet(hub) { open = false }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AppsSheet(hub: DeviceHub, onClose: () -> Unit) {
    val mine = app.tvremote.core.search.Services.all.filter { it.apiId in hub.prefs.myServices }
    var showAll by remember { mutableStateOf(false) }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onClose, containerColor = Palette.Surface) {
        androidx.compose.foundation.lazy.LazyColumn(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item { Text("Open on ${hub.activeName}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            val rows = mine.chunked(4)
            items(rows.size) { i ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    rows[i].forEach { svc ->
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable { Haptics.click(); onClose(); Guard.check(hub, "Open ${svc.displayName}") { hub.launchService(svc) } },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            AppIconImage(svc, RoundedCornerShape(18.dp), Modifier.fillMaxWidth().aspectRatio(1f))
                            Spacer(Modifier.height(6.dp))
                            Text(svc.displayName, style = MaterialTheme.typography.labelSmall, color = Palette.TextDim, maxLines = 1)
                        }
                    }
                    repeat(4 - rows[i].size) { Spacer(Modifier.weight(1f)) }
                }
            }
            item {
                AppButton(
                    if (showAll) "Hide other apps" else if (hub.isRoku) "All Roku apps" else if (hub.isGoogleTv) "All Google TV apps" else if (hub.isFireTv) "All Fire TV apps" else "All Apple TV apps",
                    style = ButtonStyle.Secondary, small = true,
                ) { showAll = !showAll }
            }
            if (showAll) item {
                val apps by androidx.compose.runtime.produceState<Map<String, String>?>(null) {
                    value = runCatching { hub.installedApps(refresh = true) }.getOrDefault(emptyMap())
                }
                val list = apps
                if (list == null) androidx.compose.material3.CircularProgressIndicator(color = Palette.TextDim, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                else Column {
                    list.entries.sortedBy { it.value.lowercase() }.forEach { (bundle, name) ->
                        Text(
                            name, color = Palette.Text, style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .clickable { onClose(); Guard.check(hub, "Open $name") { hub.launchBundle(bundle) } }.padding(vertical = 12.dp),
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
