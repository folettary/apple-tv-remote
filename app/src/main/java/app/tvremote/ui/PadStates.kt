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
import androidx.compose.foundation.layout.offset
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
    /** Something to fix: [tint] amber when it may come back by itself, red when you must act. */
    data class Problem(val name: String, val title: String, val line: String?, val tint: Color, val blocked: Boolean) : PadState
    /** Off, asleep or in standby ([busy] while it turns on). A tap anywhere turns it on. */
    data class Off(val name: String, val state: DeviceState, val busy: Boolean) : PadState
    /** A search box is up on the Apple TV: type on the phone. */
    data class Keyboard(val app: String?) : PadState
    data class Playing(val n: DeviceHub.NowPlaying) : PadState
    /**
     * An app is open but nothing says what's in it (a Google TV never does; a Roku or Fire TV
     * between shows): the pad takes the app's color and logo.
     */
    data class InApp(val app: String) : PadState
    data object Empty : PadState
    /** The device's state isn't in yet (just opened, connecting): the pad waits, blank, then fades the state in. */
    data object Pending : PadState
}

/** A small number per kind of state, so the pad crossfades between kinds but not on every update. */
internal val PadState.slot: Int get() = when (this) {
    is PadState.Start -> 1; is PadState.Problem -> 2; is PadState.Off -> 3
    is PadState.Keyboard -> 4; is PadState.Playing -> 5; is PadState.InApp -> 6; PadState.Empty -> 0; PadState.Pending -> -1
}

/** How long a problem must last before the pad shows it, and how long the pad waits, blank, for a first answer. */
private const val PROBLEM_HOLD_MS = 2500L
private const val FIRST_ANSWER_CAP_MS = 2500L

/** "the Roku", "the Apple TV", "the TV". */
private fun the(name: String) = "the $name"

@Composable
internal fun padState(hub: DeviceHub, kind: PadKind): PadState {
    val starting = startingNow(hub)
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
        starting != null -> PadState.Start(starting)
        blocked -> PadState.Problem(
            "Roku", "The Roku is blocking buttons",
            "On the Roku, open Settings > System > Advanced system settings > Control by mobile apps > Network access, and choose Enabled.",
            Palette.Red, blocked = true,
        )
        st?.tone == Tone.PROBLEM -> PadState.Problem(
            name,
            when (st.word) {
                "Can't reach" -> "Can't reach ${the(name)}"
                "Can't turn on" -> "Can't turn ${the(name)} on"
                else -> st.word
            },
            st.why,
            if (st.word.startsWith("Can't")) Palette.Amber else Palette.Red,
            blocked = false,
        )
        st?.tone == Tone.OFF || st?.tone == Tone.ASLEEP -> PadState.Off(name, st, busy = false)
        st?.tone == Tone.BUSY && (st.word == "Waking…" || st.word == "Turning on…") -> PadState.Off(name, st, busy = true)
        kind == PadKind.REMOTE && !hub.isSmart && keyboard -> PadState.Keyboard(now?.app)
        now != null -> PadState.Playing(now)
        // Still connecting or checking: not known yet, so nothing to show (see below).
        st?.tone == Tone.BUSY -> PadState.Pending
        // The Roku, Google TV or Fire TV says which app is in front (the chip's "On · YouTube TV").
        fromSmart && st?.tone == Tone.ON -> padAppName(st.detail)?.let { PadState.InApp(it) } ?: PadState.Empty
        else -> PadState.Empty
    }
    return settled(hub, kind, raw)
}

/**
 * Keeps the pad from flashing states that aren't real. While a device is still connecting, a
 * passing "Can't reach" (every link starts out unreached until its first answer) would flash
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
    return when {
        problem && !problemHeld -> kept[0] ?: if (waitedLong) PadState.Empty else PadState.Pending
        raw is PadState.Pending -> kept[0] ?: if (waitedLong) PadState.Empty else PadState.Pending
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
    actions: (@Composable () -> Unit)? = null,
) {
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, bottom = if (compact) 14.dp else 18.dp, top = reserveTop + 12.dp),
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

/** Off, asleep, or turning on: the ring becomes a power button, and a tap anywhere turns it on. */
@Composable
internal fun BoxScope.PadOff(hub: DeviceHub, s: PadState.Off, touch: Float, compact: Boolean) {
    Box(Modifier.matchParentSize().background(Color(0xFF111114)))
    val ring = if (compact) 72.dp else 96.dp
    Box(
        Modifier.align(Alignment.Center).offset(y = if (compact) (-36).dp else (-56).dp).size(ring).clip(CircleShape)
            .background(Color.White.copy(alpha = 0.04f + 0.06f * touch))
            .border(1.5.dp, Color.White.copy(alpha = 0.22f + 0.15f * touch), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (s.busy) BusyDot(14.dp) else Icon(AppIcons.PowerSettingsNew, null, tint = Palette.Text, modifier = Modifier.size(ring * 0.42f))
    }
    var why by remember { mutableStateOf(false) }
    val word = s.state.word
    PadWords(
        kicker = hub.activeName.uppercase(),
        title = when {
            s.busy -> word
            word == "Asleep" -> "${the(s.name).replaceFirstChar { it.uppercase() }} is asleep"
            else -> "${the(s.name).replaceFirstChar { it.uppercase() }} is off"
        },
        line = when {
            s.busy -> null
            s.state.note != null -> "${s.state.note} Tap the pad to wake ${the(s.name)}."
            s.state.why != null -> "Tap the pad to try turning it on."
            else -> "Tap the pad to turn it on."
        },
        touch = touch, compact = compact,
        actions = if (s.state.why != null && !s.busy) ({ AppButton("Why?", style = ButtonStyle.Secondary, pill = true) { why = true } }) else null,
    )
    if (why) AppDialog(
        onDismissRequest = { why = false },
        title = { Text("${s.name}: $word") },
        text = { Text(s.state.why.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim) },
        confirmButton = { AppButton(style = ButtonStyle.Primary, onClick = { why = false }) { Text("OK") } },
    )
}

/** Something to fix, in amber or red, with what's wrong and Try again. Taps still go through. */
@Composable
internal fun BoxScope.PadProblem(hub: DeviceHub, s: PadState.Problem, touch: Float, compact: Boolean, reserveTop: Dp) {
    Box(Modifier.matchParentSize().graphicsLayer { alpha = 1f - 0.4f * touch }.tintWash(s.tint))
    PadWords(
        kicker = (if (s.blocked) "${s.name} setting" else s.name).uppercase(),
        title = s.title, line = s.line, touch = touch, compact = compact, reserveTop = reserveTop,
        lead = { Box(Modifier.padding(end = 7.dp).size(7.dp).clip(CircleShape).background(s.tint)) },
        actions = {
            AppButton("Try again", style = ButtonStyle.Primary, pill = true, small = compact, icon = AppIcons.Refresh) {
                Haptics.click()
                hub.act {
                    if (s.blocked) runCatching { roku.checkControl() }
                    runCatching { refreshActivePower() }
                    if (hasAppleTv) runCatching { appleTv.refreshAwake() }
                }
            }
        },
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
    if (typing) TypeDialog("Type on the Apple TV", "What you type here goes into the search box on the TV.", onSend = { hub.typeOnAppleTv(it) }) { typing = false }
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
 * the pad with its logo, like Now Playing when an app names nothing. Only a picture: every swipe
 * and tap still goes to the TV.
 */
@Composable
internal fun BoxScope.PadApp(s: PadState.InApp, touch: Float, compact: Boolean, reserveTop: Dp = 0.dp) {
    val svc = remember(s.app) { nowService(s.app) }
    Box(Modifier.matchParentSize().graphicsLayer { alpha = 1f - 0.5f * touch }.brandWash(svc))
    val logo = Modifier.align(Alignment.Center).offset(y = if (compact) (-36).dp else (-80).dp).size(if (compact) 48.dp else 68.dp)
        .graphicsLayer { alpha = 1f - 0.6f * touch }.testTag("pad-app-logo")
    if (svc != null) AppIconImage(svc, Corners.Large, logo)
    else Box(logo.clip(Corners.Large).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
        Text(s.app.take(1).uppercase(), color = Palette.Text, fontWeight = FontWeight.Bold, fontSize = if (compact) 22.sp else 30.sp)
    }
    PadWords(kicker = "ON THE TV", title = s.app, line = null, touch = touch, reserveTop = reserveTop, compact = compact)
}

/** Typing into the TV's search box from the phone: one field and Send. */
@Composable
internal fun TypeDialog(title: String, hint: String, onSend: (String) -> Unit, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AppDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                AppTextField(text, { text = it }, placeholder = "Search", autoFocus = true, onDone = { if (text.isNotBlank()) { onSend(text); onClose() } })
            }
        },
        confirmButton = { AppButton(style = ButtonStyle.Primary, enabled = text.isNotBlank(), onClick = { onSend(text); onClose() }) { Text("Send") } },
        dismissButton = { AppButton(style = ButtonStyle.Quiet, onClick = onClose) { Text("Cancel") } },
    )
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

