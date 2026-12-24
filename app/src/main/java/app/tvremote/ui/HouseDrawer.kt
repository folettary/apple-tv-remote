package app.tvremote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.RoomGlance
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The question before something takes over a TV (see [Guard]), asked by the house itself.
 *  - Play: the poster you pressed flies onto the TV it would play on. Tap another room and it hops
 *    there; nothing changes in any room until you say so. Then the TV switches on, and the camera
 *    goes in through it to the touchpad.
 *  - Turning off, or another app or input: a closer look at just that room, and what's on in it.
 * Swipe it down, tap outside, X or Back leave everything as it was.
 */

// ------------------------------------------------------------------ what it says

internal class AskWords(val title: String, val line: String, val primary: String, val icon: ImageVector?, val secondary: String? = null)

/** What [n] is, by name where it has one: "Dune (Netflix)", else just the app. */
private fun named(n: DeviceHub.NowPlaying): String =
    n.title?.let { t -> if (n.app != null && n.app != t) "$t (${n.app})" else t } ?: n.app ?: "Something"

private fun isOn(n: DeviceHub.NowPlaying) = "${named(n)} is ${if (n.paused) "paused" else "playing"}"

/** "12:03 of 45:00 in Bedroom", or just the room when nothing says how far. */
private fun where(n: DeviceHub.NowPlaying, room: String): String {
    val pos = n.positionNow() ?: return "In $room"
    return clock(pos) + n.durationMs?.takeIf { it > 0 }?.let { " of ${clock(it)}" }.orEmpty() + " in $room"
}

/** The words for playing in [room], which says [g]. [here]: it's the room you're in, called [hereRoom], where [p] found what's on. */
internal fun playWords(p: Guard.Pending, room: String, here: Boolean, g: RoomGlance?, hereRoom: String): AskWords {
    val shuffle = p.action.startsWith("Shuffle ")
    val what = p.action.removePrefix("Play ").removePrefix("Shuffle ").trim()
    val verb = if (shuffle) "shuffle" else "play"
    val icon = if (shuffle) AppIcons.Shuffle else AppIcons.PlayArrow
    val hereToo = if (shuffle) "Shuffle here" else "Play here"
    val now = p.now
    if (here && now != null) return AskWords(isOn(now), "${where(now, room)}. $what would replace it.", hereToo, icon, "Keep watching")
    // What you leave behind goes on without you.
    val stays = now?.takeIf { !it.paused }?.let { " ${it.title ?: it.app ?: "What's on"} keeps playing in $hereRoom." }.orEmpty()
    val other = g?.playing?.takeIf { g.hasSomething }
    val app = padAppName(g?.app)?.takeIf { g?.hasSomething == true }
    return when {
        g?.on == false -> AskWords("$room TV is off", "It'll turn on and $verb $what.$stays", "Turn on & $verb", AppIcons.PowerSettingsNew)
        !here && other != null -> AskWords(isOn(other), "${where(other, room)}. $what would replace it.$stays", hereToo, icon)
        !here && app != null -> AskWords("$app is open in $room", "$what would replace it.$stays", hereToo, icon)
        else -> AskWords(playIn(room), "$what will start here.$stays", if (shuffle) "Shuffle" else "Play", icon)
    }
}

/** The words for turning [room] off, or putting something else on its TV. */
internal fun stopWords(p: Guard.Pending, room: String): AskWords {
    val off = p.kind == Guard.Kind.OFF
    val now = p.now ?: return AskWords("${p.action}?", "In $room", p.action, null, "Cancel")
    return AskWords(
        isOn(now), where(now, room) + if (off) ". Turn it off anyway?" else ". This would take its place.",
        p.action, if (off) AppIcons.PowerSettingsNew else null, "Keep watching",
    )
}

private fun clock(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

// ------------------------------------------------------------------ how it's laid out

/** The drawer in pixels: how tall it is, where the house's ground lies, and the house. */
internal class AskPlan(val height: Float, val house: HousePlan)

/**
 * A drawer just tall enough for its house: [words] above it, [foot] (the buttons, on the lawn, and
 * the phone's own) under it. A small phone or large text squeezes the house, never the buttons.
 */
internal fun askPlan(rooms: List<Pair<String, String>>, w: Float, window: Float, status: Float, words: Float, foot: Float, u: Float): AskPlan {
    val floors = floorsFor((rooms.size - 1).coerceAtLeast(1)).size
    val want = when (floors) { 1 -> 280f; 2 -> 380f; 3 -> 440f; else -> 480f } * u
    // What [housePlan] needs before its lowest floors stop fitting under its roof.
    val least = maxOf(130f + 44f * floors, (44f * floors + 8f) / 0.56f + 2f) * u
    val most = window - status - 12 * u
    val h = (words + want + foot).coerceAtMost(maxOf(window * 0.86f, words + least + foot)).coerceAtMost(most)
    return AskPlan(h, housePlan(rooms, w, h - foot + 128 * u, u, words - 100 * u))
}

/** The drawer's edge: rounded at [top], opening up to the whole window as the camera goes in. */
internal class StageShape(val top: Float, val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = CornerRadius(radius)
        return Outline.Rounded(RoundRect(0f, top.coerceIn(0f, size.height), size.width, size.height, r, r))
    }
}

/** A poster on its way: its middle, and how wide it is. */
private class Spot(val x: Float, val y: Float, val w: Float)

private fun mix(a: Spot, b: Spot, t: Float) = Spot(lerp(a.x, b.x, t), lerp(a.y, b.y, t), lerp(a.w, b.w, t))

internal const val DROP_MS = 280
/** How long the lit TV waits for the remote to be behind it; a mix may still be finding an episode. */
private const val PAD_WAIT_MS = 1_800L

// ------------------------------------------------------------------ the layer

/**
 * Over the whole app. [port]: the touchpad the camera can go into; null where there's none to
 * see (the quick remote). [onRemote]: that touchpad is what's showing.
 */
@Composable
fun HouseDrawerLayer(hub: DeviceHub, port: PadPort?, onRemote: () -> Boolean = { false }) {
    val ask = Guard.pending.value
    // Stays while it leaves.
    var shown by remember { mutableStateOf<Guard.Pending?>(null) }
    if (ask != null && shown !== ask) shown = ask
    shown?.let { p -> key(p) { HouseDrawer(hub, p, port, onRemote) { if (shown === p) shown = null } } }
}

@Composable
private fun HouseDrawer(hub: DeviceHub, p: Guard.Pending, port: PadPort?, onRemote: () -> Boolean, onGone: () -> Unit) {
    val changes by hub.prefs.changes.collectAsState()
    val active by hub.activeTvId.collectAsState()
    val play = p.kind == Guard.Kind.PLAY
    // The room it was asked in; [p] found what's on there.
    val here = remember { hub.activeTvId.value }
    val rooms = remember {
        // With houses: the rooms of the house you're at (or the room's own house).
        val all = if (hub.hasHouses) hub.roomsIn(hub.hereHouse.value ?: hub.houseOf(here)) else hub.allTvs()
        if (all.isEmpty() || (!play && all.none { it.first == here })) listOf(here to hub.roomName(here)) else all
    }
    val ready = remember(changes) { rooms.filter { hub.devicesIn(it.first).isNotEmpty() }.map { it.first }.toSet() }
    var picked by remember { mutableStateOf(if (!play || rooms.any { it.first == here }) here else rooms.firstOrNull { it.first in ready }?.first ?: rooms.first().first) }
    val looked = allGlances(hub)
    // Answered: the picked TV's news waits, or it would light up before it's switched on here.
    var held by remember { mutableStateOf<RoomGlance?>(null) }
    val glances = held?.let { looked + (picked to it) } ?: looked

    val scope = rememberCoroutineScope()
    val motionOn = rememberMotionOn()
    val density = LocalDensity.current
    val u = density.density
    val navBar = WindowInsets.navigationBars.getBottom(density).toFloat()
    val status = WindowInsets.statusBars.getTop(density).toFloat()

    // Answered yes: it stays up a moment longer for the TV to come on (or go off).
    var going by remember { mutableStateOf(false) }
    val leaving = Guard.pending.value !== p && !going
    // 0: below the screen. 1: up.
    val rise = remember { Animatable(0f) }
    var drag by remember { mutableFloatStateOf(0f) }
    // The posters' way to the picked room, and into its TV.
    val hop = remember { Animatable(0f) }
    val land = remember { Animatable(0f) }
    // The picked TV: 0 as it was, 1 switched over (on with the poster, or off).
    val power = remember { Animatable(0f) }
    // The camera: 1 at the house, 0 with that TV in the touchpad's place.
    val cam = remember { Animatable(1f) }
    val veil = remember { Animatable(1f) }

    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) {
        keyboard?.hide(); focus.clearFocus()
        if (motionOn) rise.animateTo(1f, tween(440, easing = Motion.Glide)) else rise.snapTo(1f)
    }
    LaunchedEffect(Unit) { if (motionOn) { delay(90); hop.animateTo(1f, tween(560, easing = Motion.Glide)) } else hop.snapTo(1f) }
    LaunchedEffect(leaving) {
        if (!leaving) return@LaunchedEffect
        if (motionOn && veil.value > 0f) rise.animateTo(0f, tween(DROP_MS, easing = FastOutLinearInEasing)) else rise.snapTo(0f)
        onGone()
    }
    // How the other rooms are, now and then while you choose.
    LaunchedEffect(leaving || going) { if (play && !leaving && !going) while (true) { hub.glances.look(rooms.map { it.first }); delay(8_000) } }
    // It's about that room's TV: in another room it's no question any more.
    LaunchedEffect(active) { if (!play && active != here && !going && Guard.pending.value === p) Guard.pending.value = null }

    fun close() { going = false; if (Guard.pending.value === p) Guard.pending.value = null }
    BackHandler(enabled = !leaving) { close() }

    val live = !leaving && !going
    val said = if (play) playWords(p, hub.roomName(picked), picked == here, glances[picked], hub.roomName(here)) else stopWords(p, hub.roomName(here))
    // Once answered, it doesn't start to say something else.
    val kept = remember { arrayOf(said) }
    if (live) kept[0] = said
    val words = kept[0]

    val posters = remember { if (play) p.posters.filterNotNull().distinct().take(3).ifEmpty { listOf(null) } else emptyList() }
    val name = remember { p.action.removePrefix("Play ").removePrefix("Shuffle ").trim() }
    val glow = rememberArtGlow(posters.firstOrNull())?.first()
    val moment = rememberHouseMoment(hub.prefs.birthday.takeIf { changes >= 0 }, HouseLook.byId(hub.prefs.houseLook))
    val time = rememberHouseTime()

    var origin by remember { mutableStateOf(Offset.Zero) }
    var wordsH by remember { mutableIntStateOf((96 * u).toInt()) }
    var footH by remember { mutableIntStateOf((86 * u + navBar).toInt()) }

    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }.graphicsLayer { alpha = veil.value }.testTag("house-drawer")) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        // The closer look needs no more than one room's height.
        val view = 214 * u
        val plan = remember(rooms, w, h, status, wordsH, footH, u, play) {
            if (play) askPlan(rooms, w, h, status, wordsH.toFloat(), footH.toFloat(), u)
            else AskPlan((wordsH + view + footH).coerceAtMost(h - status - 12 * u), housePlan(rooms, w, 600 * u, u))
        }
        val house = plan.house
        val room = house.room(picked)
        fun top() = h - plan.height + (1f - rise.value) * plan.height + drag

        /** How the house's own pixels land in the window: size, and shift. */
        fun camera(): Triple<Float, Float, Float> {
            val t = top()
            if (!play && room != null) {
                val seen = plan.height - wordsH - footH
                val k = minOf(1.7f, w * 0.94f / room.room.width, (seen - 6 * u) / room.room.height).coerceAtLeast(0.3f)
                return Triple(k, w / 2 - room.room.center.x * k, t + wordsH + seen / 2 - room.room.center.y * k)
            }
            val pad = port?.rect
            if (cam.value >= 1f || room == null || pad == null) return Triple(1f, 0f, t)
            val c = cameraAt(cam.value, pad.translate(-origin.x, -origin.y), room.tv.translate(0f, t))
            return Triple(c.scale, c.center.x - room.tv.center.x * c.scale, c.center.y - room.tv.center.y * c.scale)
        }

        // ---- where the posters are

        /** On the picked TV, a little over its edges; a mix's are fanned out. */
        fun resting(i: Int): Spot {
            val tv = room?.tv ?: Rect(w / 2, 0f, w / 2, 0f)
            val tall = (tv.height + 22 * u).coerceIn(40 * u, 96 * u)
            val wide = tall / 1.5f
            val fan = (i - (posters.size - 1) / 2f) * wide * 0.42f
            val bob = if (motionOn) sin(time.floatValue * 1.9f) * 1.6f * u else 0f
            return Spot(tv.center.x + fan, top() + tv.top - 3 * u + tall / 2 + bob, wide)
        }
        // Where the poster you pressed is on the page (a mix's shows all come out of the first one's).
        val sources = remember { posters.map { url -> (PosterSpots.get(url) ?: posters.firstNotNullOfOrNull { PosterSpots.get(it) })?.let { Spot(it.center.x, it.center.y, it.width) } } }
        fun source(i: Int) = sources[i]?.let { Spot(it.x - origin.x, it.y - origin.y, it.w) }
        var starts by remember { mutableStateOf<List<Spot>?>(null) }
        fun poster(i: Int): Spot {
            val to = resting(i)
            val from = starts?.get(i) ?: source(i) ?: Spot(w / 2, h + 80 * u, to.w)
            val s = mix(from, to, hop.value)
            val lifted = Spot(s.x, s.y - sin(PI.toFloat() * hop.value.coerceIn(0f, 1f)) * 34 * u, s.w)
            // No after all: back to where it came from.
            return if (leaving && !going && land.value == 0f) source(i)?.let { mix(it, lifted, rise.value) } ?: lifted else lifted
        }

        fun pick(id: String) {
            if (!live || !play || id == picked || id !in ready) return
            Haptics.click()
            starts = posters.indices.map { poster(it) }
            picked = id
            scope.launch { hop.snapTo(0f); if (motionOn) hop.animateTo(1f, tween(460, easing = Motion.Glide)) else hop.snapTo(1f) }
        }

        fun confirm() {
            if (!live) return
            Haptics.heavy()
            val before = hub.launches.launch.value?.id
            held = glances[picked] ?: RoomGlance()
            going = true
            Guard.pending.value = null
            // The TV hears at once; the rest is only for show.
            if (play && picked != hub.activeTvId.value) hub.switchTo(picked)
            p.run()
            scope.launch {
                if (motionOn && p.kind != Guard.Kind.OTHER) {
                    if (play) land.animateTo(1f, tween(240, easing = FastOutLinearInEasing))
                    power.animateTo(1f, tween(if (play) 460 else 380, easing = LinearEasing))
                }
                if (motionOn && play && port != null) {
                    val there = withTimeoutOrNull(PAD_WAIT_MS) {
                        while (hub.launches.launch.value?.id.let { it == null || it == before } || !onRemote() || port.none || port.rect == null || port.away() > 0.01f) delay(40)
                        true
                    } == true
                    if (there && going) {
                        cam.animateTo(0f, tween(620, easing = Motion.Glide))
                        veil.animateTo(0f, tween(200))
                    }
                }
                going = false
            }
        }

        // The app behind it, dimmed. A tap there leaves everything as it was.
        Box(
            Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = 0.66f * rise.value.coerceIn(0f, 1f))) }
                .clickable(remember { MutableInteractionSource() }, null, enabled = !leaving) { close() }
                .testTag("ask-outside").clearAndSetSemantics { },
        )

        // ---- the house
        Box(
            Modifier.fillMaxSize().clearAndSetSemantics { }.graphicsLayer {
                val open = cam.value.coerceIn(0f, 1f)
                shape = StageShape(top() * open, 30 * u * open); clip = true
            }.background(Night),
        ) {
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    val (k, x, y) = camera()
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = k; scaleY = k; translationX = x; translationY = y
                },
            ) { HouseRooms(p.kind, house, glances, ready, picked, moment, time, posters.firstOrNull(), glow, { power.value }, { cam.value }) }
        }

        // Going in: the TV's own shape gives way to the touchpad's.
        val inside = port?.rect
        if (cam.value < 1f && room != null && inside != null) Box(
            Modifier.fillMaxSize().layout { m, c ->
                val at = cameraAt(cam.value, inside.translate(-origin.x, -origin.y), room.tv.translate(0f, top()))
                val pw = at.width.roundToInt().coerceAtLeast(1); val ph = at.height.roundToInt().coerceAtLeast(1)
                val screen = m.measure(Constraints.fixed(pw, ph))
                layout(c.maxWidth, c.maxHeight) { screen.place((at.center.x - at.width / 2).roundToInt(), (at.center.y - at.height / 2).roundToInt()) }
            }.clip(RoundedCornerShape(lerp(36f, 3f, cam.value.coerceIn(0f, 1f)).dp)).background(Night).clearAndSetSemantics { },
        ) { Showing(posters.firstOrNull()) }

        // ---- the words and the buttons, and every touch
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height((plan.height / u).dp)
                .graphicsLayer { translationY = top() - (h - plan.height); alpha = (cam.value * 3f - 2f).coerceIn(0f, 1f) }
                .semantics { paneTitle = words.title }
                .draggable(
                    rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) }, Orientation.Vertical, enabled = live,
                    onDragStopped = { v ->
                        if (drag > 110 * u || v > 900 * u) close()
                        else Animatable(drag).animateTo(0f, Motion.bouncy()) { drag = value.coerceAtLeast(0f) }
                    },
                )
                .pointerInput(house, live, picked) { detectTapGestures { at -> if (play) house.at(at)?.let { pick(it.id) } } }
                .drawBehind {
                    if (play) return@drawBehind
                    // The closer look: its words and buttons stand on plain night.
                    val a = wordsH.toFloat(); val b = size.height - footH; val soft = 18 * u
                    drawRect(Brush.verticalGradient(0f to Night, a / (a + soft) to Night, 1f to Color.Transparent, endY = a + soft), size = Size(size.width, a + soft))
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.2f to Night, 1f to Night, startY = b - soft, endY = size.height), Offset(0f, b - soft), Size(size.width, size.height - b + soft))
                },
        ) {
            if (play) for (r in house.rooms) RoomNode(r, glanceWords(glances[r.id], r.id in ready), r.id == picked, r.id in ready) { pick(r.id) }
            Box(Modifier.align(Alignment.TopCenter).padding(top = 11.dp).size(36.dp, 4.dp).clip(Corners.Pill).background(Color.White.copy(alpha = 0.28f)))
            // Grows for longer words, but doesn't shrink back: the house would jump as you look from room to room.
            DrawerWords(words, Modifier.align(Alignment.TopCenter).onSizeChanged { if (it.height > wordsH) wordsH = it.height })
            AppIconButton(AppIcons.Close, "Close", Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 14.dp), size = 40.dp, iconSize = 20.dp, background = Color(0x59081028)) { close() }
            Buttons(words, if (play) rememberPosterLight(posters.firstOrNull()) else null, Modifier.align(Alignment.BottomCenter).onSizeChanged { if (it.height > footH) footH = it.height }, onNo = { if (live) close() }) { confirm() }
        }

        // ---- what you pressed, over the TV it would play on
        val moves = posters.size - 1
        val cardW = 64f
        posters.forEachIndexed { i, url ->
            Box(
                Modifier.size(cardW.dp, (cardW * 1.5f).dp).graphicsLayer {
                    val s = poster(i)
                    val into = land.value
                    val k = s.w / (cardW * u) * lerp(1f, 0.25f, into)
                    transformOrigin = TransformOrigin.Center
                    scaleX = k; scaleY = k
                    val y = lerp(s.y, room?.tv?.center?.y?.plus(top()) ?: s.y, into)
                    translationX = lerp(s.x, room?.tv?.center?.x ?: s.x, into) - size.width / 2
                    translationY = y - size.height / 2
                    rotationZ = (i - moves / 2f) * 9f * hop.value
                    val home = leaving && land.value == 0f
                    alpha = (1f - into) * (if (home) (rise.value * 6f).coerceIn(0f, 1f) else 1f) * if (starts == null && sources[i] == null) hop.value.coerceIn(0f, 1f) else 1f
                    shadowElevation = 10 * u * hop.value
                    shape = RoundedCornerShape(7.dp); clip = true
                }.background(Palette.SurfaceHigh).testTag("ask-poster").clearAndSetSemantics { },
            ) { PosterArt(url, name, Modifier.fillMaxSize(), track = false) }
        }
    }
}

/** The house at its own size: the scene outside, each room in its TV's light, and what's on the TVs. */
@Composable
internal fun BoxScope.HouseRooms(
    kind: Guard.Kind, plan: HousePlan, glances: Map<String, RoomGlance>, ready: Set<String>, picked: String, moment: HouseMoment,
    time: androidx.compose.runtime.FloatState, art: String?, glow: Color?, power: () -> Float, cam: () -> Float,
) {
    val play = kind == Guard.Kind.PLAY
    val off = kind == Guard.Kind.OFF
    val lights = plan.rooms.map { r ->
        val g = glances[r.id]
        val color by animateColorAsState(glanceLight(g), tween(350), label = "light")
        val level by animateFloatAsState(if (!g.lit()) 0f else if (g?.playing?.paused == true) 0.55f else 1f, tween(420), label = "lit")
        Triple(r, { color }, { level })
    }
    Box(Modifier.matchParentSize()) {
        HouseScenery(plan, moment, { time.floatValue }, { null }) {
            lights.map { (r, c, l) ->
                val on = if (r.id == picked) power() else 0f
                when {
                    on <= 0f -> RoomLight(r, c(), l())
                    play -> RoomLight(r, glow ?: Palette.Accent, maxOf(l() * (1f - on), on))
                    off -> RoomLight(r, c(), l() * (1f - on))
                    else -> RoomLight(r, c(), l())
                }
            }
        }
    }
    val d = LocalDensity.current
    val small = remember(d) { Density(d.density, d.fontScale.coerceIn(0.9f, 1.15f)) }
    CompositionLocalProvider(LocalDensity provides small) {
        for (r in plan.rooms) {
            val g = glances[r.id]
            val mine = r.id == picked
            val switching = mine && power() > 0f
            Box(Modifier.at(r.tv).clip(RoundedCornerShape(3.dp)).background(Color(0xFF05060B)).padding(1.dp).clip(RoundedCornerShape(2.dp)).glass()) {
                if (!switching) TvFace(g)
                // There from the start, so the picture has loaded by the time it's asked for.
                if (mine && (play || switching)) Box(Modifier.matchParentSize().graphicsLayer {
                    // An old set: a dot, a line, then the picture. Going off, the same backwards.
                    val t = if (play) power() else 1f - power()
                    alpha = if (power() > 0f) 1f else 0f
                    scaleX = (t / 0.3f).coerceIn(0.01f, 1f)
                    scaleY = ((t - 0.3f) / 0.45f).coerceIn(0.03f, 1f)
                }) {
                    if (play) Showing(art) else TvFace(g)
                    Box(Modifier.matchParentSize().drawBehind { val t = if (play) power() else 1f - power(); drawRect(Color.White.copy(alpha = ((1f - t) * 1.6f).coerceIn(0f, 1f))) })
                }
            }
            val now = when { !switching -> glanceWords(g, r.id in ready); play -> "On"; off -> "Off"; else -> glanceWords(g, true) }
            RoomLabel(r, now, Modifier.at(r.label).graphicsLayer { alpha = (cam() * 3f - 2f).coerceIn(0f, 1f) })
            // A lit room is a TV that's on, so the one you picked gets an outline instead.
            val edge by animateFloatAsState(if (play && mine) 1f else 0f, tween(200), label = "edge")
            Box(Modifier.at(r.room).drawBehind { if (edge > 0f) drawRoomEdge(plan, r, Color.White.copy(alpha = 0.95f * edge * cam().coerceIn(0f, 1f))) })
        }
    }
}

/** The TV just switched on: what you picked, or plain light when it has no picture. */
@Composable
private fun BoxScope.Showing(art: String?) {
    TvFace(RoomGlance(on = true))
    if (art != null) FaceArt(art, 1f)
}

/** What a screen reader finds where a room is drawn; a finger's tap goes to the house under it. */
@Composable
internal fun RoomNode(r: PlacedRoom, words: String, picked: Boolean, ready: Boolean, onPick: () -> Unit) {
    Box(
        Modifier.at(r.room).testTag("ask-room-${r.id}").clearAndSetSemantics {
            contentDescription = listOf(r.name, words).filter { it.isNotBlank() }.joinToString(", ")
            role = Role.RadioButton
            selected = picked
            if (ready) onClick(playIn(r.name)) { onPick(); true } else disabled()
        },
    )
}

@Composable
internal fun DrawerWords(words: AskWords, modifier: Modifier) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.3f))) {
        Column(modifier.fillMaxWidth().padding(top = 26.dp, start = 24.dp, end = 24.dp, bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // Over a sky that can be bright.
            val soft = Shadow(Color(0x8C081028), Offset.Zero, 7f * d.density)
            Text(
                words.title, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, shadow = soft), color = Palette.Text,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 32.dp).semantics { liveRegion = LiveRegionMode.Polite }.mayShorten(),
            )
            Text(
                words.line, style = MaterialTheme.typography.bodyMedium.copy(textAlign = TextAlign.Center, shadow = soft), color = Palette.Text.copy(alpha = 0.92f),
                maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp).mayShorten(),
            )
        }
    }
}

/** On the lawn, always above the phone's own buttons. Side by side while both fit. [light]: yes plays something, whose light this is. */
@Composable
private fun Buttons(words: AskWords, light: Color?, modifier: Modifier, onNo: () -> Unit, onYes: () -> Unit) {
    val no = words.secondary
    val room = Modifier.heightIn(min = 54.dp)
    val stack = no != null && (LocalDensity.current.fontScale > 1.15f || maxOf(words.primary.length, no.length) > 15)
    @Composable fun yes(m: Modifier) =
        if (light != null) PlayButton(words.primary, m.then(room), light, icon = words.icon ?: AppIcons.PlayArrow, onClick = onYes)
        else AppButton(words.primary, m.then(room), icon = words.icon, onClick = onYes)
    Box(modifier.fillMaxWidth().padding(top = 20.dp, start = 20.dp, end = 20.dp).navigationBarsPadding().padding(bottom = 12.dp)) {
        when {
            no == null -> yes(Modifier.fillMaxWidth())
            stack -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                yes(Modifier.fillMaxWidth())
                AppButton(no, Modifier.fillMaxWidth().then(room), style = ButtonStyle.Secondary, onClick = onNo)
            }
            else -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppButton(no, Modifier.weight(1f).then(room), style = ButtonStyle.Secondary, onClick = onNo)
                yes(Modifier.weight(1f))
            }
        }
    }
}
