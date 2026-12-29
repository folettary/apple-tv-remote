package app.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.launch

/**
 * Which remote a pad belongs to. [REMOTE]: the Apple TV, Roku, Fire TV or Google TV remote, a
 * swipe pad for that device. [TV]: the room's TV remote (Samsung, or the TV beside an Apple TV),
 * the same pad but its taps and swipes are arrow keys and OK, like a big d-pad.
 */
internal enum class PadKind { REMOTE, TV }

/**
 * What the pad shows, one thing at a time, every state in the same layout: a background that
 * says what's going on, a small label, a big title, one sentence, and at most two buttons.
 */
internal sealed interface PadState {
    /** After Play (PR 112). */
    data class Start(val s: Starting) : PadState
    /** The shuffle is opening an episode: the pad flips channels (StaticDeal.kt). */
    data class Deal(val run: app.tvremote.devices.Shuffle.Run, val status: String) : PadState
    /** Something to fix: [tint] amber when it may come back by itself, red when you must act. */
    data class Problem(val name: String, val title: String, val line: String?, val tint: Color, val blocked: Boolean, /** It just isn't answering, so turning it on is worth a try. */ val quiet: Boolean = false) : PadState
    /**
     * Off, asleep or in standby ([busy] while it turns on). A tap anywhere turns it on. [room] is
     * set when the whole room is off, not just this device: then the remote's inputs and buttons
     * step away and the pad speaks for the room.
     */
    data class Off(val name: String, val state: DeviceState, val busy: Boolean, val room: RoomOff? = null, /** Told to turn off, and it hasn't said it's off yet. */ val leaving: Boolean = false) : PadState
    /** A search box is up on the Apple TV: type on the phone. */
    data class Keyboard(val app: String?) : PadState
    data class Playing(val n: DeviceHub.NowPlaying) : PadState
    /**
     * An app is open but nothing says what's in it (a Google TV never does; a Roku or Fire TV
     * between shows): the pad takes the app's color and logo.
     */
    data class InApp(val app: String, /** You just opened it and the device hasn't said so yet. */ val opening: Boolean = false) : PadState
    /** Music on the room's Sonos while the TV is off: the pad is the record player, and its buttons the player's. */
    data class Music(val m: app.tvremote.core.sonos.SonosMusic) : PadState
    data object Empty : PadState
    /** The device's state isn't in yet (just opened, connecting): the pad waits, blank, then fades the state in. */
    data object Pending : PadState
}

/**
 * The whole room is off: its name, each device with its state (the chips' words, for the ticks
 * while it turns on), and what last played here, for Turn on & resume.
 */
internal data class RoomOff(
    val name: String,
    val devices: List<Pair<String, DeviceState?>>,
    val last: app.tvremote.devices.NowPlayingName? = null,
)

/** A small number per kind of state, so the pad crossfades between kinds but not on every update. */
internal val PadState.slot: Int get() = when (this) {
    is PadState.Start -> 1; is PadState.Problem -> 2; is PadState.Off -> 3
    is PadState.Keyboard -> 4; is PadState.Playing -> 5; is PadState.InApp -> 6; is PadState.Music -> 7; is PadState.Deal -> 8; PadState.Empty -> 0; PadState.Pending -> -1
}

/** How long a problem must last before the pad shows it, and how long the pad waits, blank, for a first answer. */
private const val PROBLEM_HOLD_MS = 2500L
private const val FIRST_ANSWER_CAP_MS = 2500L

/** "the Roku", "the Apple TV", "the TV". */
private fun the(name: String) = "the $name"

@Composable
internal fun padState(hub: DeviceHub, kind: PadKind): PadState {
    val starting = startingNow(hub)
    val deal = if (kind == PadKind.REMOTE && starting != null) dealing(hub, starting) else null
    val now = shownNowPlaying(hub)
    val rokuControl by hub.roku.controlAllowed.collectAsState()
    val keyboard by hub.appleTv.keyboardOpen.collectAsState()
    // The device this pad drives, and what it says about itself (the same words as its chip).
    val smart = hub.smart
    val (name, st) = when {
        kind == PadKind.REMOTE && hub.isSmart -> (smart?.kindName ?: "TV") to smartState(hub)
        kind == PadKind.REMOTE -> "Apple TV" to appleTvState(hub)
        smart != null -> smart.kindName to smartState(hub)
        else -> "TV" to samsungState(hub)
    }
    val fromSmart = smart != null && (kind == PadKind.TV || hub.isSmart)
    val blocked = hub.tvIsRoku && !rokuControl && (kind == PadKind.TV || hub.isSmart)
    val raw = when {
        starting != null -> deal ?: PadState.Start(starting)
        blocked -> PadState.Problem(
            "Roku", "The Roku is blocking buttons",
            "On the Roku, open Settings > System > Advanced system settings > Control by mobile apps > Network access, and choose Enabled.",
            Palette.Red, blocked = true,
        )
        st?.tone == Tone.PROBLEM -> PadState.Problem(
            name,
            when (st.word) {
                NOT_ANSWERING -> "${the(name).replaceFirstChar { it.uppercase() }} isn't answering"
                "Can't turn on" -> "Can't turn ${the(name)} on"
                else -> st.word
            },
            st.why,
            if (st.word.startsWith("Can't") || st.word == NOT_ANSWERING) Palette.Amber else Palette.Red,
            blocked = false, quiet = st.word == NOT_ANSWERING,
        )
        st?.tone == Tone.OFF || st?.tone == Tone.ASLEEP -> PadState.Off(name, st, busy = false)
        st?.tone == Tone.BUSY && (st.word == "Waking…" || st.word == "Turning on…") -> PadState.Off(name, st, busy = true)
        st?.tone == Tone.BUSY && st.word == "Turning off…" -> PadState.Off(name, st, busy = false, leaving = true)
        kind == PadKind.REMOTE && !hub.isSmart && keyboard -> PadState.Keyboard(now?.app)
        now != null -> PadState.Playing(now)
        // Still connecting or checking: not known yet, so nothing to show (see below).
        st?.tone == Tone.BUSY -> PadState.Pending
        // The Roku, Google TV or Fire TV says which app is in front (the chip's "On · YouTube TV").
        fromSmart && st?.tone == Tone.ON -> padAppName(st.detail)?.let { PadState.InApp(it) } ?: PadState.Empty
        else -> PadState.Empty
    }
    val shown = opening(hub, kind, settled(hub, kind, withRoom(hub, kind, steady(hub, kind, raw, name))))
    // The TV is off and the Sonos has music on: that's what's on in this room.
    val music by hub.frontMusic.collectAsState()
    val m = music ?: return shown
    return when (shown) {
        is PadState.Start, is PadState.Problem, is PadState.Keyboard -> shown
        // On its way on: the TV is what you asked for.
        is PadState.Off -> if (shown.busy) shown else PadState.Music(m)
        is PadState.InApp -> if (shown.opening) shown else PadState.Music(m)
        else -> PadState.Music(m)
    }
}

/**
 * An app you just picked from the neon signs shows at once, until the device names it itself, the
 * app says something went wrong, or [NeonApps.OPENING_MS] pass. Off, problems and Starting still win.
 */
@Composable
private fun opening(hub: DeviceHub, kind: PadKind, state: PadState): PadState {
    val o = NeonApps.opening.value
    val room by hub.activeTvId.collectAsState()
    if (o == null || kind != PadKind.REMOTE) return state
    val arrived = o.isIn((state as? PadState.InApp)?.app ?: (state as? PadState.Playing)?.n?.app)
    androidx.compose.runtime.LaunchedEffect(o) {
        launch { hub.messages.collect { NeonApps.done(o) } }
        kotlinx.coroutines.delay(NeonApps.OPENING_MS)
        NeonApps.done(o)
    }
    androidx.compose.runtime.LaunchedEffect(o, arrived, room) { if (arrived || o.room != room) NeonApps.done(o) }
    if (arrived || o.room != room) return state
    return when (state) {
        is PadState.Playing, is PadState.InApp, PadState.Empty, PadState.Pending -> PadState.InApp(o.name, opening = true)
        else -> state
    }
}

/** How long after you turn things on (or off) the pad holds that direction, at most. */
private const val ON_HOLD_MS = 25_000L
private const val OFF_HOLD_MS = 15_000L
/** Once on, how long a stray "asleep" (a device still settling) is ignored. */
private const val ARRIVED_HOLD_MS = 10_000L

/** The power intent that speaks for this remote: this room, the right device, recent. Null otherwise. */
@Composable
internal fun powerIntentFor(hub: DeviceHub, kind: PadKind, withinMs: Long = ON_HOLD_MS): DeviceHub.PowerIntent? {
    val intent by hub.powerIntent.collectAsState()
    val room by hub.activeTvId.collectAsState()
    // Ticks while an intent is fresh, so its window closes on time.
    val now by androidx.compose.runtime.produceState(System.currentTimeMillis(), intent) {
        val i = intent ?: return@produceState
        while (System.currentTimeMillis() - i.at < maxOf(ON_HOLD_MS, OFF_HOLD_MS) + 1000) {
            value = System.currentTimeMillis(); kotlinx.coroutines.delay(500)
        }
        value = System.currentTimeMillis()
    }
    val i = intent ?: return null
    if (i.room != room || now - i.at > withinMs) return null
    val mine = when (i.scope) {
        "all" -> true
        "tv" -> kind == PadKind.TV || hub.isSmart
        else -> kind == PadKind.REMOTE && !hub.isSmart
    }
    return i.takeIf { mine }
}

/**
 * Keeps the pad going one way after you turn things on or off, however the devices flicker on
 * the way (an Apple TV can say awake, asleep, awake while it wakes):
 *  - Turned on: it stays "turning on" until the device is really on, and once it is, a stray
 *    asleep in the next [ARRIVED_HOLD_MS] keeps the on state.
 *  - Turned off: it goes straight to off and stays there for [OFF_HOLD_MS], whatever the
 *    devices say while they wind down. A problem or the Starting card still shows.
 */
@Composable
private fun steady(hub: DeviceHub, kind: PadKind, raw: PadState, name: String): PadState {
    val room by hub.activeTvId.collectAsState()
    val intent = powerIntentFor(hub, kind, ON_HOLD_MS)
    val leaving by hub.poweringOff.collectAsState()
    val now = System.currentTimeMillis()
    // When this intent first reached on, and the last on state since.
    val arrivedAt = remember(room, kind) { LongArray(1) }
    val lastOn = remember(room, kind) { arrayOfNulls<PadState>(1) }
    if (intent == null) return raw
    val age = now - intent.at
    if (!intent.on) {
        if (age > OFF_HOLD_MS && !leaving) return raw
        return when (raw) {
            is PadState.Off -> raw.copy(busy = false)
            is PadState.Problem, is PadState.Start -> raw
            else -> PadState.Off(name, DeviceState(Tone.ASLEEP, "Asleep"), busy = false, leaving = leaving)
        }
    }
    val isOn = raw !is PadState.Off && raw !is PadState.Pending
    if (isOn) {
        if (arrivedAt[0] < intent.at) arrivedAt[0] = now
        lastOn[0] = raw
        return raw
    }
    val arrived = arrivedAt[0] >= intent.at
    return when {
        arrived && raw is PadState.Off && now - arrivedAt[0] < ARRIVED_HOLD_MS -> lastOn[0] ?: raw
        arrived -> raw
        raw is PadState.Off -> raw.copy(busy = true)
        else -> raw
    }
}

/**
 * Marks an Off pad as the whole room being off: on a device's remote when the room's TV (or the
 * device itself, with no TV) is off too. Once it's the room, it stays the room while things turn
 * on, so the words and the hidden buttons don't change halfway. The TV's own remote is only
 * ever about the TV.
 */
@Composable
private fun withRoom(hub: DeviceHub, kind: PadKind, raw: PadState): PadState {
    val roomId by hub.activeTvId.collectAsState()
    val on by hub.activeOn.collectAsState()
    val latch = remember(roomId, kind) { BooleanArray(1) }
    val off = raw as? PadState.Off
    // Just turned off from here: the room, at once (the TV may still say on for a moment).
    val turnedOff = powerIntentFor(hub, kind, OFF_HOLD_MS)?.let { !it.on } == true
    val whole = off != null && kind == PadKind.REMOTE && (on != true || turnedOff || (off.busy && latch[0]))
    latch[0] = whole
    val devices = roomDevices(hub)
    val changes by hub.prefs.changes.collectAsState()
    val items by hub.library.items.collectAsState()
    val last = remember(roomId, whole && off?.busy == false, changes, items) {
        if (whole && off?.busy == false) hub.lastWatchedHere() else null
    }
    val name = remember(roomId, changes) { hub.activeName }
    if (!whole || off == null) return raw
    return off.copy(room = RoomOff(name, devices, last))
}

/** The room's devices in the chips' order, each with its state: the TV, a Vizio/LG beside a stick, the Apple TV. */
@Composable
private fun roomDevices(hub: DeviceHub): List<Pair<String, DeviceState?>> {
    val smart = hub.smart
    val tv = if (hub.hasTv) (smart?.kindName ?: "TV") to (if (smart != null) smartState(hub) else samsungState(hub)) else null
    val panel = panelState(hub)?.let { (hub.tvPanel?.brand ?: "TV") to it }
    val atv = if (!hub.isSmart && hub.hasAppleTv) "Apple TV" to appleTvState(hub) else null
    return listOfNotNull(tv, panel, atv)
}

/** Whether the remote's inputs and buttons step away: the whole room is off (see [withRoom]). */
internal val PadState.roomOff: Boolean get() = this is PadState.Off && room != null

/**
 * Keeps the pad from flashing states that aren't real. While a device is still connecting, a
 * passing "Not answering" (every link starts out unreached until its first answer) would flash
 * amber and vanish, and the pad would show its empty dots and then pop over to Asleep. So: a
 * problem shows only once it has lasted [PROBLEM_HOLD_MS] (until then the pad keeps what it
 * showed, or stays blank at first), and an unknown state keeps the last real one, or a blank pad
 * for at most [FIRST_ANSWER_CAP_MS] when there's none yet. Then the state fades in, once.
 */
@Composable
private fun settled(hub: DeviceHub, kind: PadKind, raw: PadState): PadState {
    val room by hub.activeTvId.collectAsState()
    // The last state worth keeping on screen (Off, Empty, Playing...), per room and remote.
    val kept = remember(room, kind) { arrayOfNulls<PadState>(1) }
    var waitedLong by remember(room, kind) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(room, kind) { kotlinx.coroutines.delay(FIRST_ANSWER_CAP_MS); waitedLong = true }
    // A plain problem (not a Roku setting, which only shows after a refused press) must last.
    val problem = raw is PadState.Problem && !raw.blocked
    var problemHeld by remember(room, kind) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(problem, room, kind) {
        problemHeld = false
        if (problem) { kotlinx.coroutines.delay(PROBLEM_HOLD_MS); problemHeld = true }
    }
    // Come from another room: what was seen on this one from there stands in until it has answered itself.
    val looks by hub.glances.rooms.collectAsState()
    val entering = justEntered(room)
    val seen = if (!entering || kind == PadKind.TV && !hub.isSmart) null else looks[room]
        ?.takeIf { it.hasSomething && System.currentTimeMillis() - it.at < 10 * 60_000L }
        ?.let { g -> g.playing?.let { PadState.Playing(it) } ?: padAppName(g.app)?.let { PadState.InApp(it) } }
    return when {
        problem && !problemHeld -> kept[0] ?: seen ?: if (waitedLong) PadState.Empty else PadState.Pending
        raw is PadState.Pending -> kept[0] ?: seen ?: if (waitedLong) PadState.Empty else PadState.Pending
        raw is PadState.Empty && seen != null -> seen
        else -> raw.also { if (it !is PadState.Start) kept[0] = it }
    }
}

/**
 * The words at the bottom of every pad state: a small label (with a dot or busy dot before it),
 * a big title, one sentence and the buttons. [reserveTop] keeps them below the TV pad's small
 * arrows; the sentence gives way first when room is short.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun BoxScope.PadWords(
    kicker: String,
    title: String,
    line: String?,
    touch: Float,
    reserveTop: Dp = 0.dp,
    compact: Boolean = false,
    lead: @Composable () -> Unit = {},
    room: PadRoom = PadRoom.None,
    actions: (@Composable () -> Unit)? = null,
) {
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp + room.end, bottom = (if (compact) 14.dp else 18.dp) + room.bottom, top = reserveTop + 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f, fill = false).graphicsLayer { alpha = 1f - 0.55f * touch }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (kicker.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                lead()
                Text(kicker, color = Palette.Text.copy(alpha = 0.8f), style = KickerText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten())
            }
            Text(
                title, style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold, color = Palette.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten(),
            )
            if (!line.isNullOrBlank()) Text(
                line, color = Palette.Text.copy(alpha = 0.82f), fontSize = 14.sp, maxLines = if (compact) 2 else 4,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).mayShorten(),
            )
        }
        if (actions != null) FlowRow(
            Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { actions() }
    }
}

/** A colored glow from the upper middle into the pad's dark, the same as Now Playing's app wash. */
private fun Modifier.tintWash(c: Color, strength: Float = 0.45f): Modifier = drawBehind {
    drawRect(Color(0xFF151518))
    drawRect(
        Brush.radialGradient(
            0f to c.copy(alpha = strength), 0.55f to c.copy(alpha = strength * 0.35f), 1f to Color.Transparent,
            center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height * 0.28f), radius = size.maxDimension,
        ),
    )
}

/**
 * Off, asleep, or turning on. The pad goes quiet: a soft moonlight glow, one raised power button
 * with two faint rings that breathe, and words at the bottom. A tap anywhere turns it on.
 *
 * When the whole room is off ([PadState.Off.room]) it speaks for the room ("Living Room is off",
 * and which devices a tap turns on), with what last played here faded behind it and Turn on &
 * resume when it's in My List. While things turn on, a blue arc fills around the button and each
 * device ticks off as it answers.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun BoxScope.PadOff(hub: DeviceHub, s: PadState.Off, touch: Float, compact: Boolean, hold: Float = 0f) {
    val room = s.room
    val last = room?.last?.takeIf { !s.busy && !s.leaving }
    val items by hub.library.items.collectAsState()
    val saved = remember(last, items) { last?.let { hub.savedTitleFor(it) } }
    Box(Modifier.matchParentSize().moonlight())
    // What last played here, faded well back behind the button and words.
    val art = last?.let { it.wideArtUrl ?: it.artworkUrl } ?: saved?.poster
    if (last != null && art != null) {
        val still = rememberDrift(running = false)
        Box(Modifier.matchParentSize().testTag("off-art")) {
            FadeImage(art, null, Modifier.fillMaxSize().livingArt(still, 0.7f), alpha = 0.62f * (1f - 0.5f * touch)) {}
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to Color(0xFF0B0C12).copy(alpha = 0.35f), 0.4f to Color(0xFF0B0C12).copy(alpha = 0.25f),
                    0.8f to Color(0xFF0B0B0E).copy(alpha = 0.92f), 1f to Color(0xFF0D0D10),
                ),
            ),
        )
    }
    // Turning on: a blue glow comes up behind the button.
    val busyBlue by androidx.compose.animation.core.animateFloatAsState(if (s.busy) 1f else 0f, androidx.compose.animation.core.tween(400), label = "offBlue")
    // Holding to turn on, the glow comes up with the charge.
    val blue = maxOf(busyBlue, hold * 0.85f)
    if (blue > 0f) Box(
        Modifier.matchParentSize().graphicsLayer { alpha = blue }.drawBehind {
            drawRect(
                Brush.radialGradient(
                    0f to Palette.Accent.copy(alpha = 0.22f), 1f to Color.Transparent,
                    center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height * 0.38f), radius = size.width * 0.7f,
                ),
            )
        },
    )
    val devices = room?.devices.orEmpty()
    var why by remember { mutableStateOf(false) }
    val word = s.state.word
    val theName = the(s.name).replaceFirstChar { it.uppercase() }
    val asleep = room?.devices?.any { it.second?.tone == Tone.ASLEEP } ?: (s.state.tone == Tone.ASLEEP)
    val many = devices.size > 1
    val kicker = when {
        s.busy -> "TURNING ON"
        s.leaving -> "TURNING OFF"
        room == null -> s.name.uppercase()
        last != null -> (if (many) "ALL ASLEEP" else "ASLEEP") + " · LAST WATCHED HERE"
        asleep -> if (many) "ALL ASLEEP" else "ASLEEP"
        else -> if (many) "ALL OFF" else "OFF"
    }
    val title = when {
        (s.busy || s.leaving) && room != null -> room.name.ifBlank { "Your room" }
        s.busy -> word
        s.leaving -> theName
        last != null -> last.title
        room != null -> "${room.name.ifBlank { "The room" }} is off"
        word == "Asleep" -> "$theName is asleep"
        else -> "$theName is off"
    }
    val line = when {
        s.busy && room != null -> null
        s.busy -> null
        s.leaving -> "Hold the pad to turn it back on."
        last != null -> listOfNotNull(
            last.episode?.let { (se, ep) -> "S$se E$ep" } ?: last.subtitle?.takeIf { saved?.isSeries != false },
            last.minutesLeft?.let { leftText(it) },
            last.app?.takeIf { !it.equals(last.title, ignoreCase = true) },
        ).joinToString(" · ").ifBlank { null }
        room != null -> listOfNotNull(s.state.note, "Hold anywhere to turn on ${phrase(devices.map { it.first })}.").joinToString(" ")
        s.state.note != null -> "${s.state.note} Hold the pad to wake ${the(s.name)}."
        s.state.why != null -> "Hold the pad to try turning it on."
        else -> "Hold the pad to turn it on."
    }
    Column(Modifier.matchParentSize()) {
        Box(Modifier.fillMaxWidth().weight(1f).padding(top = if (compact) 8.dp else 14.dp), contentAlignment = Alignment.Center) {
            PowerOrb(if (compact) 72.dp else if (last != null) 96.dp else 112.dp, s.busy, touch, hold)
        }
        Box(Modifier.fillMaxWidth().testTag("off-words")) {
            PadWords(
                kicker = kicker, title = title, line = line, touch = touch, compact = compact,
                lead = { if (!s.busy && !s.leaving && (room != null || s.state.tone == Tone.ASLEEP)) Icon(AppIcons.Moon, null, tint = Palette.Text.copy(alpha = 0.72f), modifier = Modifier.padding(end = 6.dp).size(11.dp)) },
                actions = when {
                    s.busy && room != null && devices.isNotEmpty() -> ({ devices.forEach { (n, st) -> WakeTick(n, st) } })
                    last != null && saved != null -> ({
                        PlayButton("Turn on & resume", light = rememberPosterLight(saved.poster), pill = true, small = compact) {
                            Haptics.powerOn(); hub.resume(last)
                        }
                    })
                    s.state.why != null && !s.busy -> ({ AppButton("Why?", style = ButtonStyle.Secondary, pill = true) { why = true } })
                    else -> null
                },
            )
        }
    }
    Leaving(why) {
        AppDialog(
            onDismissRequest = { why = false },
            title = { Text("${s.name}: $word") },
            text = { Text(s.state.why.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim) },
            confirmButton = { AppButton(style = ButtonStyle.Primary, onClick = { why = false }) { Text("OK") } },
        )
    }
}

/** "the TV and Apple TV", "the Roku", "the TV, Vizio and Fire TV". */
internal fun phrase(names: List<String>): String = when (names.size) {
    0 -> "everything"
    1 -> "the ${names[0]}"
    else -> "the " + names.dropLast(1).joinToString(", ") + " and " + names.last()
}

/** "18 min left", "1 h 12 min left". */
internal fun leftText(min: Long): String = if (min >= 60) "${min / 60} h ${min % 60} min left" else "$min min left"

/** The moonlight the off pad sits in: a cool glow from the upper middle into the dark. */
private fun Modifier.moonlight(): Modifier = drawBehind {
    drawRect(Brush.verticalGradient(0f to Color(0xFF131521), 0.6f to Color(0xFF0F1016), 1f to Color(0xFF0D0D11)))
    drawRect(
        Brush.radialGradient(
            0f to Color(0xFF5C6EBE).copy(alpha = 0.22f), 0.45f to Color(0xFF3C4682).copy(alpha = 0.08f), 1f to Color.Transparent,
            center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height * 0.36f), radius = size.maxDimension * 0.62f,
        ),
    )
}

/**
 * The off pad's power button: raised, with two faint rings that breathe slowly. Holding it
 * ([hold] 0..1) swells it a little and fills its rim with light, clockwise from the top. Once
 * full, the room is turning on ([busy]): the rim stays full and glows softly in and out until
 * the room is on, so there's nothing left to hold or wait on here (the words below say which
 * device is still coming). It's only a picture: the whole pad takes the touch.
 */
@Composable
private fun PowerOrb(size: Dp, busy: Boolean, touch: Float, hold: Float = 0f) {
    val motionOn = rememberMotionOn()
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "orb")
    val breath = if (motionOn && !busy) t.animateFloat(
        0f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(2600, easing = androidx.compose.animation.core.FastOutSlowInEasing), androidx.compose.animation.core.RepeatMode.Reverse),
        label = "breath",
    ).value else 0f
    val glowPulse = if (motionOn && busy) t.animateFloat(
        0f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.FastOutSlowInEasing), androidx.compose.animation.core.RepeatMode.Reverse),
        label = "glowPulse",
    ).value else if (busy) 1f else 0f
    // The rim's light: the hold's charge, then full while it turns on.
    val rim = if (busy) 1f else hold
    val ringsOut by androidx.compose.animation.core.animateFloatAsState(if (busy) 0f else 1f, androidx.compose.animation.core.tween(400), label = "rings")
    Box(Modifier.size(size + 64.dp).testTag("off-orb"), contentAlignment = Alignment.Center) {
        // The two rings, fading once it's turning on.
        Box(
            Modifier.size(size + 56.dp).graphicsLayer { val k = 1f + 0.03f * breath; scaleX = k; scaleY = k; alpha = ringsOut * (0.7f + 0.3f * breath) }
                .border(1.dp, Color(0xFFA0B4FF).copy(alpha = 0.10f), CircleShape),
        )
        Box(
            Modifier.size(size + 28.dp).graphicsLayer { val k = 1f + 0.018f * breath; scaleX = k; scaleY = k; alpha = ringsOut }
                .border(1.dp, Color(0xFFA0B4FF).copy(alpha = 0.16f), CircleShape),
        )
        // Turning on: a soft blue halo around the lit button, glowing in and out.
        if (busy) Box(
            Modifier.size(size + 56.dp).drawBehind {
                val r = this.size.minDimension / 2f
                drawCircle(
                    Brush.radialGradient(
                        0f to Color.Transparent, 0.62f to Palette.Accent.copy(alpha = 0.10f + 0.22f * glowPulse), 1f to Color.Transparent,
                        center = center, radius = r,
                    ),
                    radius = r,
                )
            },
        )
        Box(
            Modifier.size(size).graphicsLayer { val k = 1f + 0.07f * rim - 0.04f * touch * (1f - rim); scaleX = k; scaleY = k }
                .shadow(14.dp, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(CircleShape)
                .drawBehind {
                    drawRect(Color(0xFF1A1A1F))
                    drawCircle(
                        Brush.radialGradient(
                            0f to Color(0xFF2E2E35), 1f to Color(0xFF1A1A1F),
                            center = androidx.compose.ui.geometry.Offset(this.size.width / 2f, this.size.height * 0.3f), radius = this.size.width * 0.75f,
                        ),
                    )
                }
                .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f + 0.1f * touch), Color.White.copy(alpha = 0.04f))), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(AppIcons.PowerSettingsNew, null, tint = androidx.compose.ui.graphics.lerp(Color.White.copy(alpha = 0.92f), Color(0xFFBFDBFF), rim), modifier = Modifier.size(size * 0.38f))
        }
        if (rim > 0f) Box(
            Modifier.size(size).graphicsLayer { val k = 1f + 0.07f * rim; scaleX = k; scaleY = k; alpha = if (busy) 0.65f + 0.35f * glowPulse else 1f }
                .testTag("off-hold").drawBehind {
                    val w = 3.dp.toPx()
                    val arc = androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w)
                    val tl = androidx.compose.ui.geometry.Offset(w / 2f, w / 2f)
                    drawArc(
                        Brush.sweepGradient(listOf(Color(0xFF5AB0FF), Color.White, Color(0xFF5AB0FF))), -90f, 360f * rim, false, tl, arc,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round),
                    )
                },
        )
    }
}

/** A small turning arc (the app's own, not a stock spinner). */
@Composable
private fun Spinner(size: Dp) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "spin")
    val turn by t.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing)), label = "turn")
    Box(
        Modifier.size(size).graphicsLayer { rotationZ = turn }.drawBehind {
            val w = 2.dp.toPx()
            val arc = androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w)
            val tl = androidx.compose.ui.geometry.Offset(w / 2f, w / 2f)
            drawArc(Color.White.copy(alpha = 0.22f), 0f, 360f, false, tl, arc, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
            drawArc(Color.White, 0f, 90f, false, tl, arc, style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        },
    )
}

/** One device while the room turns on: a green check once it's on, a small spinner until then. */
@Composable
private fun WakeTick(name: String, st: DeviceState?) {
    val on = st?.tone == Tone.ON || st?.tone == Tone.IDLE
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 6.dp)) {
        if (on) Icon(AppIcons.Check, null, tint = Palette.Green, modifier = Modifier.size(14.dp))
        else Spinner(12.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            if (on) (if (st?.word == AWAKE) "$name is awake" else "$name is on") else if (name == "Apple TV") "Waking the Apple TV" else "Turning on the $name",
            color = Palette.Text.copy(alpha = 0.72f), fontSize = 13.sp, maxLines = 1,
        )
    }
}

/**
 * Something to fix, in amber or red, with what's wrong and a way out. Taps still go through. For a
 * device that isn't answering, Look again searches the Wi-Fi and says so while it does, and Turn on
 * is there too: a TV that's fully off can be quiet and still wake.
 */
@Composable
internal fun BoxScope.PadProblem(hub: DeviceHub, s: PadState.Problem, touch: Float, compact: Boolean, reserveTop: Dp, tvOnly: Boolean = false) {
    val busy by hub.looking.collectAsState()
    val looking = busy && !s.blocked
    Box(Modifier.matchParentSize().graphicsLayer { alpha = 1f - 0.4f * touch }.tintWash(s.tint))
    PadWords(
        kicker = (if (s.blocked) "${s.name} setting" else s.name).uppercase(),
        title = if (looking) "Looking for ${the(s.name)}…" else s.title,
        line = if (looking) "Searching this Wi-Fi." else s.line, touch = touch, compact = compact, reserveTop = reserveTop,
        lead = {
            if (looking) Box(Modifier.padding(end = 7.dp)) { Spinner(11.dp) }
            else Box(Modifier.padding(end = 7.dp).size(7.dp).clip(CircleShape).background(s.tint))
        },
        actions = if (looking) null else ({
            if (s.blocked) AppButton("Try again", style = ButtonStyle.Primary, pill = true, small = compact, icon = AppIcons.Refresh) {
                Haptics.click()
                hub.act { runCatching { roku.checkControl() }; runCatching { refreshActivePower() } }
            } else {
                AppButton("Look again", style = ButtonStyle.Primary, pill = true, small = compact, icon = AppIcons.Refresh) { Haptics.click(); hub.lookAgain() }
                if (s.quiet) AppButton("Turn on", style = ButtonStyle.Secondary, pill = true, small = compact, icon = AppIcons.PowerSettingsNew) {
                    Haptics.powerOn()
                    if (tvOnly) hub.tvPower(true) else hub.allOn()
                }
            }
        }),
    )
}

/** A search box is open on the Apple TV: the app's glow, and Type opens the phone's keyboard. */
@Composable
internal fun BoxScope.PadKeyboard(hub: DeviceHub, s: PadState.Keyboard, touch: Float, compact: Boolean) {
    val svc = remember(s.app) { nowService(s.app) }
    Box(Modifier.matchParentSize().graphicsLayer { alpha = 1f - 0.5f * touch }.brandWash(svc))
    var typing by remember { mutableStateOf(false) }
    PadWords(
        kicker = listOfNotNull(s.app?.uppercase(), "SEARCH").joinToString(" · "),
        title = "Type on your phone",
        line = "A search box is open on the Apple TV.",
        touch = touch, compact = compact,
        actions = { AppButton("Type", style = ButtonStyle.Primary, pill = true, small = compact, icon = AppIcons.Keyboard) { typing = true } },
    )
    Leaving(typing) {
        TypeDialog("Type on the Apple TV", "What you type here goes into the search box on the TV.", onSend = { hub.typeOnAppleTv(it) }) { typing = false }
    }
}

/** An app's name worth showing on the pad: not the home screen, not a bare package name. */
internal fun padAppName(front: String?): String? {
    val a = front?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (a.equals("Home", ignoreCase = true) || a.equals("Home screen", ignoreCase = true)) return null
    if (!a.contains(' ') && a.count { it == '.' } >= 2) return null
    return a
}

/**
 * An app is open and nothing says what's playing in it: the app's color glows from the top of
 * the pad with its lit logo, like Now Playing when an app names nothing. Only a picture: every swipe
 * and tap still goes to the TV.
 */
@Composable
internal fun BoxScope.PadApp(s: PadState.InApp, touch: Float, compact: Boolean, reserveTop: Dp = 0.dp, room: PadRoom = PadRoom.None) {
    val svc = remember(s.app) { nowService(s.app) }
    Box(Modifier.matchParentSize().graphicsLayer { alpha = 1f - 0.5f * touch }.brandWash(svc))
    // The same fade as Now Playing, so an app looks the same whether or not something plays in it.
    Box(
        Modifier.matchParentSize().background(
            Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.15f),
                0.45f to Color.Black.copy(alpha = 0.25f),
                0.78f to Palette.Background.copy(alpha = 0.88f),
                1f to Palette.Background.copy(alpha = 0.95f),
            ),
        ),
    )
    // Its logo is still on the way from the neon signs (NeonApps.kt).
    if (!NeonApps.flying.value) PadLitLogo(s.app, svc, touch, "pad-app-logo", reserveTop = reserveTop)
    PadWords(kicker = if (s.opening) "OPENING" else "ON THE TV", title = s.app, line = null, touch = touch, reserveTop = reserveTop, compact = compact, room = room)
}

/**
 * The TV pad's arrows when nothing covers it: a clear arrow button on each edge, faint lines
 * splitting the pad into its four sides, and OK in the middle ring. They're only a picture: the
 * whole side of the pad is that arrow (see Touchpad).
 */
@Composable
internal fun BoxScope.TvArrows(lit: String?) {
    Box(
        Modifier.matchParentSize().drawBehind {
            val c = Color.White.copy(alpha = 0.07f)
            drawLine(c, androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(size.width, size.height), 1.dp.toPx())
            drawLine(c, androidx.compose.ui.geometry.Offset(size.width, 0f), androidx.compose.ui.geometry.Offset(0f, size.height), 1.dp.toPx())
        },
    )
    ArrowWell(AppIcons.KeyboardArrowUp, Modifier.align(Alignment.TopCenter).padding(top = 12.dp), 56.dp, lit == "KEY_UP")
    ArrowWell(AppIcons.KeyboardArrowDown, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp), 56.dp, lit == "KEY_DOWN")
    ArrowWell(AppIcons.KeyboardArrowLeft, Modifier.align(Alignment.CenterStart).padding(start = 12.dp), 56.dp, lit == "KEY_LEFT")
    ArrowWell(AppIcons.KeyboardArrowRight, Modifier.align(Alignment.CenterEnd).padding(end = 12.dp), 56.dp, lit == "KEY_RIGHT")
}

/**
 * The TV pad's arrows while something fills it (a show, the Starting card, a problem): a small
 * d-pad in the top-left corner, clear of the words at the bottom and of Close at the top right. Still only a picture.
 */
@Composable
internal fun BoxScope.TvMiniArrows(lit: String?) {
    Box(Modifier.align(Alignment.TopStart).padding(top = 12.dp, start = 12.dp).size(MINI_ARROWS)) {
        val w = 36.dp
        ArrowWell(AppIcons.KeyboardArrowUp, Modifier.align(Alignment.TopCenter), w, lit == "KEY_UP", dark = true)
        ArrowWell(AppIcons.KeyboardArrowDown, Modifier.align(Alignment.BottomCenter), w, lit == "KEY_DOWN", dark = true)
        ArrowWell(AppIcons.KeyboardArrowLeft, Modifier.align(Alignment.CenterStart), w, lit == "KEY_LEFT", dark = true)
        ArrowWell(AppIcons.KeyboardArrowRight, Modifier.align(Alignment.CenterEnd), w, lit == "KEY_RIGHT", dark = true)
        Box(
            Modifier.align(Alignment.Center).size(38.dp).clip(CircleShape).background(Color.Black.copy(alpha = if (lit == "KEY_ENTER") 0.1f else 0.3f))
                .border(1.5.dp, Color.White.copy(alpha = if (lit == "KEY_ENTER") 0.9f else 0.5f), CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text("OK", color = Palette.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
    }
}

/** How much room the small arrows take at the top of the TV pad. */
internal val MINI_ARROWS = 112.dp

@Composable
private fun ArrowWell(icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, size: Dp, lit: Boolean, dark: Boolean = false) {
    val bg = when {
        lit -> Color.White.copy(alpha = 0.22f)
        dark -> Color.Black.copy(alpha = 0.35f)
        else -> Color.White.copy(alpha = 0.07f)
    }
    Box(
        modifier.size(size).clip(CircleShape).background(bg).border(1.dp, Color.White.copy(alpha = if (dark) 0.22f else 0.12f), CircleShape),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = Palette.Text.copy(alpha = 0.92f), modifier = Modifier.size(size * 0.58f)) }
}

/** OK in the middle of the TV pad: the same ring as the swipe pad, labeled. */
@Composable
internal fun BoxScope.TvOkRing(lit: Boolean) {
    Box(
        Modifier.align(Alignment.Center).size(84.dp).clip(CircleShape)
            .background(Color.White.copy(alpha = if (lit) 0.10f else 0f))
            .border(1.5.dp, Color.White.copy(alpha = if (lit) 0.35f else 0.14f), CircleShape),
        contentAlignment = Alignment.Center,
    ) { Text("OK", color = Palette.Text.copy(alpha = 0.55f), fontWeight = FontWeight.Bold, fontSize = 14.sp) }
}


/**
 * Whether a remote's inputs and buttons are away: the whole room is off on a device's remote, or
 * the TV is off on the TV's remote. While the state isn't known yet it keeps what it was (at
 * first: away if the room is known to be off), so opening the app never flashes the buttons.
 */
@Composable
internal fun controlsAway(hub: DeviceHub, pad: PadState, kind: PadKind): Boolean {
    val on by hub.activeOn.collectAsState()
    val room by hub.activeTvId.collectAsState()
    val was = remember(room, kind) { BooleanArray(1).also { it[0] = on == false } }
    val away = when (pad) {
        is PadState.Off -> kind == PadKind.TV || pad.roomOff
        PadState.Pending -> was[0]
        else -> false
    }
    was[0] = away
    return away
}

/**
 * Whether the remote's buttons should animate coming and going: only right after you turned
 * something on or off from the app, never when you just open or switch to a remote that's off.
 */
@Composable
internal fun powerMotion(hub: DeviceHub, kind: PadKind): Boolean = powerIntentFor(hub, kind, 30_000L) != null

/**
 * Where the remote's buttons come and go: the block opens (the pad settles to its size) while
 * the buttons inside rise into view one after another ([arrival]); going away they sink first,
 * then the block closes and the pad grows.
 */
@Composable
internal fun ArriveBlock(away: Boolean, animate: Boolean, modifier: Modifier = Modifier, content: @Composable androidx.compose.animation.AnimatedVisibilityScope.() -> Unit) {
    val motionOn = rememberMotionOn() && animate
    androidx.compose.animation.AnimatedVisibility(
        !away, modifier,
        enter = if (!motionOn) androidx.compose.animation.EnterTransition.None else androidx.compose.animation.expandVertically(
            androidx.compose.animation.core.tween(420, easing = Motion.Glide), expandFrom = Alignment.Top,
        ),
        exit = if (!motionOn) androidx.compose.animation.ExitTransition.None else androidx.compose.animation.shrinkVertically(
            androidx.compose.animation.core.tween(380, delayMillis = 240, easing = Motion.Glide), shrinkTowards = Alignment.Top,
        ),
        label = "arrive",
        content = content,
    )
}

/** In an [ArriveBlock]: the [i]th of [n] pieces rises 24 dp and fades in, 60 ms after the one before; it sinks away in reverse. */
@Composable
internal fun androidx.compose.animation.AnimatedVisibilityScope.arrival(i: Int, n: Int, animate: Boolean): Modifier {
    val motionOn = rememberMotionOn() && animate
    val p by transition.animateFloat(
        transitionSpec = {
            when {
                !motionOn -> androidx.compose.animation.core.snap()
                targetState == androidx.compose.animation.EnterExitState.Visible ->
                    androidx.compose.animation.core.tween(380, delayMillis = 120 + i * 60, easing = Motion.Glide)
                else -> androidx.compose.animation.core.tween(240, delayMillis = (n - 1 - i) * 40, easing = androidx.compose.animation.core.FastOutLinearInEasing)
            }
        },
        label = "arrival$i",
    ) { if (it == androidx.compose.animation.EnterExitState.Visible) 1f else 0f }
    return Modifier.graphicsLayer {
        alpha = p
        translationY = (1f - p) * 24.dp.toPx()
        val k = 0.94f + 0.06f * p
        scaleX = k; scaleY = k
    }
}
