package app.tvremote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.RoomGlance
import app.tvremote.devices.asPlaying
import app.tvremote.devices.RoomMove
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/*
 * Switching rooms. Pull down from the top of the Remote and the camera steps back out of the
 * touchpad, which turns out to be a TV in a house: every room is there, lit by what's on in it.
 * Outside it's whatever time and season it is (see [HouseMoment]).
 *  - Tap a room to fly into its TV.
 *  - Pick a picture up off any TV and set it down in another room, and the show plays there.
 *  - The handle on the touchpad's picture does the same in one drag, straight from the Remote.
 * Other houses stand down the street, with Settings and Add a room out front.
 */

/** The night, the walls, and the light of a TV that's on with nothing to show for it. */
internal val Night = Color(0xFF0B0F24)
private val PlainLight = Color(0xFF8794C8)

/** How far a pull goes to step all the way back, and how much of it is enough. */
private val PullReach = 300.dp
private const val PullLands = 0.23f

/** The picture while you carry it, and how far over your finger it floats. */
private val CardWidth = 124.dp
private val CardHeight = 74.dp
private val CardLift = 54.dp

/** The house on the Remote; null where there's none (a room list opens instead). */
internal val LocalHouse = staticCompositionLocalOf<HouseView?> { null }

/** How the next room's remote comes in: beside the last one, at once (under the house), or through the round window. */
internal class Entrance(val cut: Boolean, val from: Offset?, val ring: Color)

@Stable
class HouseView internal constructor(internal val hub: DeviceHub, private val scope: CoroutineScope) {
    /** The camera: 0 at the touchpad, 1 back far enough to see the house. */
    internal val cam = Animatable(0f)
    /** Everything at once, for leaving to another page. */
    internal val veil = Animatable(1f)

    /** The house in view, fading as you walk to another one. */
    internal val street = Animatable(1f)

    /** You're looking at the house (or on the way there). */
    internal var open by mutableStateOf(false)
    internal val visible: Boolean get() = open || pulling || carrying != null || cam.value > 0.001f

    internal var pulling by mutableStateOf(false)

    /** The room whose TV the camera is at. */
    internal var focus by mutableStateOf(hub.activeTvId.value)
    /** The house shown when it isn't the one [focus] is in. */
    internal var visiting by mutableStateOf<String?>(null)

    /** The room a picture was picked up in, and the one it's over (or that's under your finger). */
    internal var carrying by mutableStateOf<String?>(null)
    internal var over by mutableStateOf<String?>(null)
    /** A move is under way: the house is only a picture until it's done. */
    internal var moving by mutableStateOf<Pair<String, String>?>(null)
    /** Rooms as a move leaves them, ahead of what the devices say. */
    internal var ahead by mutableStateOf<Map<String, RoomGlance>>(emptyMap())
    internal var asking by mutableStateOf<RoomMove.Plan?>(null)
    private var backTo: String? = null

    internal val card = Animatable(Rect.Zero, Rect.VectorConverter)
    internal val tilt = Animatable(0f)
    private var liftedAt = Offset.Zero

    // Set by the stage as it's laid out.
    internal var plan: HousePlan? = null
    internal var origin = Offset.Zero
    /** Other houses stand down the street, and where the first one's words begin. */
    internal var neighbors by mutableStateOf(false)
    internal var lawnEnd by androidx.compose.runtime.mutableFloatStateOf(0f)
    internal var stage = Size.Zero
    internal var dp = 1f
    internal var glances by mutableStateOf<Map<String, RoomGlance>>(emptyMap())
    internal var pad: () -> Rect = { Rect.Zero }

    /** Where the round window is, while it opens onto the other room. */
    private var window: Pair<Offset, Color>? = null

    internal fun entrance(): Entrance? = when {
        cam.value > 0.02f || open -> Entrance(true, null, Color.Transparent)
        else -> window?.let { (at, c) -> window = null; Entrance(false, at, c) }
    }

    internal fun glance(id: String): RoomGlance? = ahead[id] ?: glances[id]
    private fun canCarry(id: String) = moving == null && glance(id)?.hasSomething == true && (plan?.rooms?.size ?: 0) > 1

    private fun aim() { if (cam.value <= 0.001f) { focus = hub.activeTvId.value; visiting = null } }

    // ---- stepping back, and in

    internal fun pull(dy: Float) {
        if (moving != null) return
        if (!pulling) { aim(); pulling = true }
        scope.launch { cam.snapTo((cam.value + dy / (PullReach.value * dp)).coerceIn(0f, 1f)) }
    }

    internal fun letGo(velocity: Float) {
        if (!pulling) return
        val lands = velocity > 900f * dp / 2.6f || (cam.value > PullLands && velocity > -400f)
        if (lands) stepBack() else stepIn(focus)
    }

    /** Back out of the remote until the whole house is in view. */
    fun stepBack() {
        aim(); open = true; pulling = false
        Haptics.click()
        scope.launch { cam.animateTo(1f, spring(dampingRatio = 0.91f, stiffness = 120f)) }
    }

    /** Into [id]'s TV: its remote is what you hold when you get there. */
    internal fun stepIn(id: String) {
        over = null
        visiting = null
        if (id != focus && cam.value > 0.9f) focus = id
        if (id != hub.activeTvId.value) hub.switchTo(id)
        open = false; pulling = false
        Haptics.click()
        scope.launch { cam.animateTo(0f, spring(dampingRatio = 0.95f, stiffness = 120f, visibilityThreshold = 0.0008f)) }
    }

    /** Down the street to another house, or back. */
    internal fun visit(houseId: String) = scope.launch {
        street.animateTo(0f, tween(160))
        visiting = houseId.takeIf { it != hub.houseOf(focus) }
        street.animateTo(1f, tween(260))
    }

    /** Fades away in place, with another page (Settings, adding a room) coming up behind it. */
    internal fun leave() = scope.launch {
        open = false; pulling = false
        veil.animateTo(0f, tween(220))
        cam.snapTo(0f); veil.snapTo(1f)
    }

    /** Through the round window into [id], from [at]. */
    internal fun swap(id: String, at: Offset, ring: Color) {
        if (visible) return
        window = at to ring
        Haptics.click()
        hub.switchTo(id)
        focus = id
    }

    // ---- carrying

    /** Picks the picture up off [id]'s TV; [finger] is on the stage. [whole]: straight off the touchpad. */
    internal fun lift(id: String, finger: Offset, whole: Boolean = false): Boolean {
        val from = plan?.room(id) ?: return false
        if (!canCarry(id)) return false
        if (whole) { aim(); focus = id }
        carrying = id; over = null; liftedAt = finger
        Haptics.heavy()
        scope.launch { card.snapTo(if (whole) pad() else from.tv); follow(finger) }
        if (whole) { open = true; scope.launch { cam.animateTo(1f, spring(dampingRatio = 0.91f, stiffness = 120f)) } }
        return true
    }

    internal fun follow(finger: Offset) {
        if (carrying == null) return
        val c = finger - Offset(0f, CardLift.value * dp)
        val w = CardWidth.value * dp; val h = CardHeight.value * dp
        scope.launch { card.animateTo(Rect(c.x - w / 2, c.y - h / 2, c.x + w / 2, c.y + h / 2), spring(dampingRatio = 0.82f, stiffness = 420f)) }
        scope.launch { tilt.animateTo(((finger.x - liftedAt.x) / (26f * dp)).coerceIn(-7f, 7f), spring(dampingRatio = 0.5f, stiffness = 120f)) }
        // The room the picture is over, not the finger: that's what you're looking at.
        hover(plan?.at(c)?.id)
    }

    internal fun hover(id: String?) { if (id != over) { over = id; if (id != null) Haptics.tick() } }

    internal fun letDown(cancelled: Boolean = false, home: Boolean = false) {
        val from = carrying ?: return
        val to = over
        if (!cancelled && to != null && to != from) drop(from, to) else putBack(from, home)
    }

    private fun putBack(id: String, home: Boolean) = scope.launch {
        over = null
        plan?.room(id)?.let { settle(it.tv) }
        carrying = null
        if (home) stepIn(focus)
    }

    private suspend fun settle(to: Rect) {
        scope.launch { tilt.animateTo(0f, spring(stiffness = 400f)) }
        card.animateTo(to, spring(dampingRatio = 0.9f, stiffness = 380f))
    }

    /** Set down in another room: the show moves there, then the camera goes in after it. */
    internal fun drop(from: String, to: String) = scope.launch {
        if (moving != null) return@launch
        val seen = glance(from) ?: return@launch
        moving = from to to
        backTo = hub.activeTvId.value
        Haptics.heavy()
        plan?.room(to)?.let { settle(it.tv) }
        ahead = mapOf(to to seen.copy(on = true)) + if (hub.moves.turnOff) mapOf(from to RoomGlance(on = false)) else emptyMap()
        carrying = null; over = null
        val p = runCatching { hub.moves.prepare(from, to, seen) }.getOrNull()
        when {
            p == null -> { hub.say("Nothing is playing in ${hub.roomName(from)} any more"); giveUp() }
            p.guessed -> asking = p
            else -> go(p)
        }
    }

    /** Not moving after all: everything as it was. */
    internal fun giveUp() {
        asking = null; moving = null; ahead = emptyMap()
        backTo?.let { if (it != hub.activeTvId.value) hub.switchTo(it) }
        backTo = null
    }

    internal fun go(p: RoomMove.Plan) = scope.launch {
        asking = null
        val job = hub.moves.run(p)
        // The camera waits for the room to be yours, or the remote it lands on would be the old one's.
        withTimeoutOrNull(20_000) {
            while (hub.activeTvId.value != p.to && job.isActive) delay(60)
        }
        val there = hub.activeTvId.value
        moving = null; backTo = null
        // Closed (or gone in somewhere) meanwhile: leave the camera be.
        if (open) { if (cam.value > 0.9f) focus = there; stepIn(there) }
        delay(900)
        ahead = emptyMap()
    }
}

@Composable
internal fun rememberHouseView(hub: DeviceHub): HouseView {
    val scope = rememberCoroutineScope()
    return remember(hub) { HouseView(hub, scope) }
}

// ------------------------------------------------------------------ what the rooms say

/** The active room's own state, in the same words as a look at the others. */
@Composable
internal fun hereGlance(hub: DeviceHub): RoomGlance {
    val now by hub.nowPlaying.collectAsState()
    val on by hub.activeOn.collectAsState()
    val intent by hub.powerIntent.collectAsState()
    val room by hub.activeTvId.collectAsState()
    val app = if (hub.isSmart) hub.smart?.frontApp?.collectAsState()?.value else null
    // Just turned off from here: dark at once, whatever the TV says while it winds down.
    val turnedOff = intent?.let { !it.on && it.room == room && it.scope != "atv" && System.currentTimeMillis() - it.at < 15_000 } == true
    val music by hub.frontMusic.collectAsState()
    return (if (turnedOff || on == false) RoomGlance(on = false) else RoomGlance(on = on, playing = now, app = padAppName(app)))
        .with(music?.asPlaying())
}

/** True for the first seconds in a room, while its devices are still being connected to. */
@Composable
internal fun justEntered(room: String): Boolean {
    var entering by remember(room) { mutableStateOf(true) }
    LaunchedEffect(room) { delay(7_000); entering = false }
    return entering
}

/** Every room's glance: the live one for the room you're in, the last look for the rest. */
@Composable
internal fun allGlances(hub: DeviceHub): Map<String, RoomGlance> {
    val rooms by hub.glances.rooms.collectAsState()
    val active by hub.activeTvId.collectAsState()
    val here = hereGlance(hub)
    // Just gone in: until this room's own connection has answered, what was seen from outside stands.
    val entering = justEntered(active)
    val before = rooms[active]?.takeIf { entering && it.hasSomething && here.playing == null && here.app == null }
    return rooms + (active to (before ?: here))
}

/** What a room's line says under its name. */
internal fun glanceWords(g: RoomGlance?, setUp: Boolean = true): String {
    val n = g?.playing
    val app = padAppName(g?.app)
    return when {
        !setUp -> "Nothing set up"
        g == null -> ""
        // The TV is off, but the room isn't quiet.
        g.music && n != null -> (if (n.paused) "Paused · " else "\u266A ") + n.title.orEmpty()
        !g.reachable -> "Not answering"
        g.on == false -> "Off"
        n != null -> (if (nowNamed(n)) n.title.orEmpty() else n.app ?: "Playing").let { if (n.paused) "Paused · $it" else it }
        app != null -> app
        g.on == true -> "On"
        else -> "Nothing playing"
    }
}

/** The color a room is lit in: its picture's own, else its app's, else a TV's plain light. */
@Composable
internal fun glanceLight(g: RoomGlance?): Color {
    val n = g?.playing
    val art = n?.let { padArt(it) }
    val glow = rememberArtGlow(art)
    val app = n?.app ?: padAppName(g?.app)
    return when {
        glow != null -> glow.first()
        app != null -> nowService(app)?.let { washColor(it) } ?: PlainLight
        else -> PlainLight
    }
}

internal fun RoomGlance?.lit(): Boolean = this != null && reachable && (on == true || playing != null)

/**
 * The picture on a TV. The same one, at the same size, whether it's across the room, in your hand
 * or filling the screen, so it's there from the first frame each time; only a new one fades in.
 */
@Composable
internal fun BoxScope.FaceArt(art: Any, alpha: Float) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val request = remember(art) {
        coil.request.ImageRequest.Builder(context).data(art).size(900)
            .apply { if (art is ByteArray) memoryCacheKey("face-${art.size}-${art.contentHashCode()}") }.build()
    }
    val fade = remember(art) { mutableStateOf(1f) }
    val scope = rememberCoroutineScope()
    coil.compose.AsyncImage(
        model = request, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        modifier = Modifier.matchParentSize().graphicsLayer { this.alpha = alpha * fade.value },
        onSuccess = { s ->
            if (s.result.dataSource != coil.decode.DataSource.MEMORY_CACHE) {
                fade.value = 0f
                scope.launch { androidx.compose.animation.core.animate(0f, 1f, animationSpec = tween(260)) { v, _ -> fade.value = v } }
            }
        },
    )
}

/** A TV's screen as seen from across the house: the picture, the app's logo, a quiet glow, or dark. */
@Composable
internal fun BoxScope.TvFace(g: RoomGlance?) {
    val n = g?.playing
    val art = n?.let { padArt(it) }
    val app = n?.app ?: padAppName(g?.app)
    when {
        !g.lit() -> Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0xFF12141F), Color(0xFF0A0B11)))))
        art != null || app != null -> {
            val svc = remember(app) { nowService(app) }
            Box(Modifier.matchParentSize().brandWash(svc))
            if (g?.music == true && n != null) MusicFace(n)
            else if (art != null) FaceArt(art, if (n?.paused == true) 0.6f else 1f)
            else PadLitLogo(app, svc, 0f, "house-logo", centered = true)
        }
        else -> Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0xFF39436E), Color(0xFF1D2340)))))
    }
}

// ------------------------------------------------------------------ the stage

/**
 * The house over the Remote. Always there to take its place (so a drag that starts on the
 * touchpad has a house to go to), drawn only once the camera moves.
 */
@Composable
internal fun BoxScope.RoomHouse(house: HouseView, port: PadPort, head: Dp, foot: Dp, onSettings: () -> Unit) {
    val hub = house.hub
    val changes by hub.prefs.changes.collectAsState()
    val here by hub.hereHouse.collectAsState()
    val active by hub.activeTvId.collectAsState()
    val seen by remember(house) { derivedStateOf { house.visible } }
    val density = LocalDensity.current
    house.dp = density.density
    var size by remember { mutableStateOf(Size.Zero) }
    val shown = house.visiting ?: remember(house.focus, changes) { hub.houseOf(house.focus) }
    val rooms = remember(shown, changes) { hub.roomsIn(shown) }
    val plan = remember(rooms, size, head, foot, density) {
        if (size == Size.Zero) null else housePlan(rooms, size.width, size.height - with(density) { foot.toPx() }, density.density, with(density) { head.toPx() })
    }
    house.plan = plan
    house.stage = size
    val glances = allGlances(hub)
    house.glances = glances
    house.pad = {
        val fallback = with(density) { Rect(20.dp.toPx(), size.height * 0.24f, size.width - 20.dp.toPx(), size.height * 0.66f) }
        port.rect?.translate(-house.origin.x, -house.origin.y)?.takeIf { !port.none && it.width > 1f && it.height > 1f } ?: fallback
    }
    Box(Modifier.matchParentSize().onGloballyPositioned {
        house.origin = it.wholeInWindow().topLeft
        size = Size(it.size.width.toFloat(), it.size.height.toFloat())
    })
    Leaving(house.asking) { p -> MoveChoicesDialog(hub, p, onDismiss = { house.giveUp() }) { house.go(it) } }
    if (plan != null) WarmHouse(hub, plan, changes)
    if (!seen || plan == null) return

    // Asked once as the house comes into view, and now and then while you look at it.
    val away = here != null && shown != here
    LaunchedEffect(shown, away, active) {
        if (away) return@LaunchedEffect
        while (true) { hub.glances.look(rooms.map { it.first }); delay(8_000) }
    }
    val moment = rememberHouseMoment(hub.prefs.birthday.takeIf { changes >= 0 }, HouseLook.byId(hub.prefs.houseLook))
    BackHandler(house.open) { if (house.moving == null) house.stepIn(house.focus) }

    Box(
        Modifier.matchParentSize().testTag("house")
            .graphicsLayer { alpha = (house.cam.value * 3.2f).coerceIn(0f, 1f) * house.veil.value }
            .background(Night)
            .houseTouches(house),
    ) {
        Box(Modifier.matchParentSize().graphicsLayer { alpha = house.street.value }) { World(house, plan, moment, away) }
        Street(house, plan, moment, shown, foot, onSettings)
        HouseTitle(house, plan, shown, away, head)
    }
    Screen(house, plan, port)
    Carried(house)
}

/** Tap a room to go in, drag a picture to carry it, pull up to go back to the remote. */
private fun Modifier.houseTouches(house: HouseView): Modifier = pointerInput(house) {
    val slop = 9.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        if (!house.open || house.moving != null) return@awaitEachGesture
        val room = house.plan?.at(down.position)?.id
        house.hover(room)
        var far = 0f
        var last = down.position
        var ended = false
        try {
            while (true) {
                val e = awaitPointerEvent()
                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                last = c.position
                far = maxOf(far, (last - down.position).getDistance())
                // Let go; a gesture the phone took away arrives as an up that's already used.
                if (!c.pressed) { ended = !c.isConsumed; c.consume(); break }
                c.consume()
                if (far > slop && house.carrying == null) {
                    // Nothing on in that room to pick up: the drag is just a drag.
                    if (room == null || !house.lift(room, last)) house.hover(null)
                }
                if (house.carrying != null) house.follow(last)
            }
        } finally {
            when {
                house.carrying != null -> house.letDown(cancelled = !ended)
                !ended -> house.hover(null)
                far <= slop * 1.5f && room != null -> house.stepIn(room)
                last.y - down.position.y < -70.dp.toPx() -> house.stepIn(house.focus)
                else -> house.hover(null)
            }
        }
    }
}

/** The clock the house keeps; a test (or a picture) can set it. */
internal object HouseClock { var now: () -> java.time.ZonedDateTime = { java.time.ZonedDateTime.now() } }

/** The house as it is right now, kept up as you look at it. [held]: a look picked to stay, whatever the date. */
@Composable
internal fun rememberHouseMoment(birthday: java.time.MonthDay?, held: HouseLook?): HouseMoment {
    var now by remember { mutableStateOf(HouseClock.now()) }
    LaunchedEffect(Unit) { while (true) { delay(20_000); now = HouseClock.now() } }
    return remember(now, birthday, held) { HouseMoment(now, held ?: houseLook(now.toLocalDate(), birthday)) }
}

/** Paints the house while you're still on the remote, so it's there the moment you pull it down. */
@Composable
private fun WarmHouse(hub: DeviceHub, plan: HousePlan, changes: Int) {
    val u = LocalDensity.current.density
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(plan, changes, u) {
        if (HouseStudio.atOnce || context.getSystemService(android.app.ActivityManager::class.java).isLowRamDevice) return@LaunchedEffect
        // Again when the app comes back: its paintings may have been let go of (see TvRemoteApp).
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            delay(1_500)
            val now = HouseClock.now()
            val m = HouseMoment(now, HouseLook.byId(hub.prefs.houseLook) ?: houseLook(now.toLocalDate(), hub.prefs.birthday))
            withContext(Dispatchers.Default) { HouseStudio.paint(plan, m, u) }
        }
    }
}

/** Seconds going by, for what moves around the house; standing still when the phone's animations are off. */
@Composable
internal fun rememberHouseTime(): androidx.compose.runtime.FloatState {
    val time = remember { androidx.compose.runtime.mutableFloatStateOf(8f) }
    val moving = rememberMotionOn()
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        var first = 0L
        val pace = HousePace()
        while (true) androidx.compose.animation.core.withInfiniteAnimationFrameNanos { t ->
            if (first == 0L) first = t - 8_000_000_000L
            if (pace.moves(t)) time.floatValue = (t - first) / 1e9f
        }
    }
    return time
}

/**
 * When the house takes its next step: no faster than 60 a second on any screen, since nothing here
 * is that quick, and an even 30 on a phone that can't keep that up, which looks better than a
 * number that jumps around.
 */
internal class HousePace {
    var slow = false
        private set
    private var last = 0L
    private var stepped = 0L
    private var frames = 0
    private var late = 0
    fun moves(t: Long): Boolean {
        val gap = t - last
        // A second's worth at a time; a pause (the app was away) says nothing.
        if (last != 0L && !slow && gap < 200_000_000L) {
            frames++
            if (gap > 21_000_000L) late++
            if (frames == 60) { slow = late > 24; frames = 0; late = 0 }
        }
        last = t
        if (t - stepped < if (slow) 30_000_000L else 15_000_000L) return false
        stepped = t
        return true
    }
}

/** What's drawn at the house's own size, and brought closer or farther by the camera. */
@Composable
private fun World(house: HouseView, plan: HousePlan, moment: HouseMoment, away: Boolean) {
    val hub = house.hub
    // Small print in a picture: it grows with the phone's text size only as far as it fits.
    val d = LocalDensity.current
    val small = remember(d) { Density(d.density, d.fontScale.coerceIn(0.9f, 1.15f)) }
    val lifted = house.carrying
    val over = house.over
    val states = plan.rooms.map { r ->
        val g = if (away) RoomGlance(on = false) else house.glance(r.id)
        val shows = when {
            // What letting go here would do.
            lifted != null && over == r.id && r.id != lifted -> house.glance(lifted)
            lifted == r.id -> if (over == r.id || over == null || !hub.moves.turnOff) g else RoomGlance(on = false)
            else -> g
        }
        val color by animateColorAsState(glanceLight(shows), tween(350), label = "light")
        val level by animateFloatAsState(if (!shows.lit()) 0f else if (shows?.playing?.paused == true) 0.55f else 1f, tween(420), label = "lit")
        Triple(r, { color }, { level })
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val c = camera(house, plan) ?: return@graphicsLayer
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = c.scale; scaleY = c.scale
            translationX = c.center.x - c.tv.center.x * c.scale
            translationY = c.center.y - c.tv.center.y * c.scale
        },
    ) {
        val time = rememberHouseTime()
        // Between the buttons and the next house, or on to the edge when there's none.
        HouseScenery(plan, moment, { time.floatValue }, { Lawn(132f, if (house.neighbors) house.lawnEnd / density - 6 else size.width / density - 14) }) { states.map { (r, c, l) -> RoomLight(r, c(), l()) } }
        CompositionLocalProvider(LocalDensity provides small) {
            for (r in plan.rooms) {
                val g = if (away) null else house.glance(r.id)
                val hot by animateFloatAsState(if (over == r.id && (lifted == null || lifted != r.id)) 1f else 0f, tween(160), label = "hot")
                val setUp = remember(r.id) { hub.devicesIn(r.id).isNotEmpty() }
                val words = if (away) "" else glanceWords(g, setUp)
                Box(Modifier.at(r.tv).clip(RoundedCornerShape(3.dp)).background(Color(0xFF05060B)).padding(1.dp).clip(RoundedCornerShape(2.dp)).glass()) {
                    TvFace(if (away || lifted == r.id) RoomGlance(on = false) else g)
                }
                // Close up, the TV fills the view; its words come in as the room does.
                RoomLabel(r, words, Modifier.at(r.label).graphicsLayer { alpha = (house.cam.value * 2.6f - 1.4f).coerceIn(0f, 1f) })
                // The room under your finger, or that the picture would land in. Also what a screen reader finds.
                val others = plan.rooms.filter { it.id != r.id }
                val canMove = g?.hasSomething == true && !away
                Box(
                    Modifier.at(r.room).testTag("room-${r.id}")
                        .drawBehind { if (hot > 0f) drawRoomEdge(plan, r, Color.White.copy(alpha = 0.9f * hot)) }
                        .clearAndSetSemantics {
                            contentDescription = listOf(r.name, words).filter { it.isNotBlank() }.joinToString(", ")
                            role = Role.Button
                            onClick("Go to this room") { if (house.open && house.moving == null) house.stepIn(r.id); true }
                            if (canMove) customActions = others.map { o -> CustomAccessibilityAction(playIn(o.name)) { house.drop(r.id, o.id); true } }
                        },
                )
            }
        }
    }
}

/** A room's name on its wall, and what's on in it. */
@Composable
internal fun RoomLabel(r: PlacedRoom, words: String, modifier: Modifier) {
    Column(modifier.clearAndSetSemantics { }, horizontalAlignment = if (r.attic) Alignment.CenterHorizontally else Alignment.Start) {
        Text(r.name, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, color = Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten())
        if (words.isNotEmpty()) Text(words, fontSize = 10.sp, lineHeight = 13.sp, color = Palette.Text.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten())
    }
}

/** Placed by a rectangle on the stage. */
internal fun Modifier.at(r: Rect): Modifier = this
    .offset { IntOffset(r.left.roundToInt(), r.top.roundToInt()) }
    .layout { m, _ ->
        val p = m.measure(Constraints.fixed(r.width.roundToInt().coerceAtLeast(1), r.height.roundToInt().coerceAtLeast(1)))
        layout(p.width, p.height) { p.place(0, 0) }
    }

/** Where the camera is: how big the house is drawn, and where the TV it's coming out of sits. */
internal class Camera(val scale: Float, val center: Offset, val tv: Rect, val width: Float, val height: Float, val k: Float)

private fun camera(house: HouseView, plan: HousePlan): Camera? {
    val tv = plan.room(house.focus)?.tv ?: return if (plan.rooms.isEmpty()) null else Camera(1f, plan.rooms[0].tv.center, plan.rooms[0].tv, 0f, 0f, 1f)
    return cameraAt(house.cam.value, house.pad(), tv)
}

/** At [v] = 0 the TV fills the pad's place exactly; at 1 the house is its own size. The zoom is even to the eye. */
internal fun cameraAt(v: Float, pad: Rect, tv: Rect): Camera {
    val full = (pad.width / tv.width).coerceAtLeast(1.05f)
    val s = exp(lerp(ln(full), 0f, v.coerceIn(-0.05f, 1.04f)))
    val k = (full - s) / (full - 1f)
    val c = Offset(lerp(pad.center.x, tv.center.x, k), lerp(pad.center.y, tv.center.y, k))
    return Camera(s, c, tv, tv.width * s, lerp(pad.height, tv.height * s, k.coerceIn(0f, 1f)), k)
}

/** The touchpad on its way to being a TV: its own picture, melting into what that TV shows. */
@Composable
private fun BoxScope.Screen(house: HouseView, plan: HousePlan, port: PadPort) {
    val arrived by remember(house) { derivedStateOf { house.cam.value > 0.995f } }
    if (arrived || plan.room(house.focus) == null) return
    val g = if (house.carrying == house.focus) RoomGlance(on = false) else house.glance(house.focus)
    Box(
        Modifier.matchParentSize().graphicsLayer { alpha = house.veil.value }.layout { m, c ->
            val cam = camera(house, plan)
            val w = cam?.width ?: 1f; val h = cam?.height ?: 1f
            val p = m.measure(Constraints.fixed(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)))
            layout(c.maxWidth, c.maxHeight) { cam?.let { p.place((it.center.x - w / 2).roundToInt(), (it.center.y - h / 2).roundToInt()) } }
        },
    ) {
        Box(
            Modifier.matchParentSize().graphicsLayer {
                val v = house.cam.value
                // Nothing to land on (an empty room, or a phone that can't lend the pad's picture): it fades where it is.
                alpha = if (port.picture == null || port.none) (v * 5f).coerceIn(0f, 1f) else 1f
                shape = RoundedCornerShape(lerp(36f, 3f, (v * 1.1f).coerceIn(0f, 1f)).dp)
                clip = true
            }.background(Color(0xFF151518)),
        ) {
            TvFace(g)
            val picture = port.picture
            if (picture != null && !port.none && house.carrying == null) Box(
                Modifier.matchParentSize().graphicsLayer { alpha = (1f - house.cam.value * 3f).coerceIn(0f, 1f) }.drawBehind {
                    val from = picture.size
                    if (from.width <= 0 || from.height <= 0) return@drawBehind
                    val s = maxOf(size.width / from.width, size.height / from.height)
                    clipRect { withTransform({ translate((size.width - from.width * s) / 2f, (size.height - from.height * s) / 2f); scale(s, s, Offset.Zero) }) { drawLayer(picture) } }
                },
            )
        }
    }
}

/** The picture in your hand. */
@Composable
private fun BoxScope.Carried(house: HouseView) {
    val id = house.carrying ?: return
    val g = house.glance(id)
    Box(
        Modifier.matchParentSize().layout { m, c ->
            val r = house.card.value
            val p = m.measure(Constraints.fixed(r.width.roundToInt().coerceAtLeast(1), r.height.roundToInt().coerceAtLeast(1)))
            layout(c.maxWidth, c.maxHeight) { p.place(r.left.roundToInt(), r.top.roundToInt()) }
        }.testTag("carried").clearAndSetSemantics { },
    ) {
        Box(
            Modifier.matchParentSize().graphicsLayer {
                rotationZ = house.tilt.value
                shadowElevation = 18.dp.toPx()
                // Pad corners when it's the whole pad, a card's in your hand, a TV's as it lands.
                val w = size.width / density
                shape = RoundedCornerShape((if (w > 124f) lerp(12f, 36f, ((w - 124f) / 200f).coerceIn(0f, 1f)) else lerp(3f, 12f, ((w - 60f) / 64f).coerceIn(0f, 1f))).dp)
                clip = true
            }.background(Color(0xFF151518)),
        ) { TvFace(g) }
    }
}

/** What you're looking at, or what letting go would do. */
@Composable
private fun BoxScope.HouseTitle(house: HouseView, plan: HousePlan, shown: String, away: Boolean, head: Dp) {
    val hub = house.hub
    val changes by hub.prefs.changes.collectAsState()
    val ready by hub.playReady.collectAsState()
    val from = house.carrying
    val to = house.over
    val moving = house.moving
    val show = from?.let { house.glance(it) }?.let { g -> g.playing?.takeIf { nowNamed(it) }?.title ?: g.playing?.app ?: padAppName(g.app) }
    // A room with only music lights up too, but its TV is off.
    val tunes = plan.rooms.filter { house.glance(it.id)?.music == true }
    val on = plan.rooms.count { house.glance(it.id).lit() } - tunes.size
    val (title, line) = when {
        moving != null -> "Moving to ${hub.roomName(moving.second)}" to "From ${hub.roomName(moving.first)}"
        from != null && to != null && to != from -> playIn(hub.roomName(to)) to listOfNotNull(
            house.glance(to)?.playing?.let { "Replaces ${if (nowNamed(it)) it.title else it.app ?: "what's on"}" },
            "${hub.roomName(from)} turns off".takeIf { hub.moves.turnOff },
        ).joinToString(". ").ifBlank { "Drop it here" }
        from != null -> "Move ${show ?: "what's on"}" to "Drop it in another room"
        else -> remember(shown, changes) { hub.houseName(shown) ?: "Home" } to when {
            away -> "Not on this Wi-Fi"
            ready == false -> "Can't reach your devices"
            on == 0 && tunes.isEmpty() -> "Everything is off"
            else -> listOfNotNull(
                "$on TV${if (on == 1) "" else "s"} on".takeIf { on > 0 },
                (if (tunes.size == 1) "Music in ${hub.roomName(tunes[0].id)}" else "Music in ${tunes.size} rooms").takeIf { tunes.isNotEmpty() },
            ).joinToString(" · ")
        }
    }
    Column(
        Modifier.align(Alignment.TopCenter).padding(top = head + 22.dp, start = 24.dp, end = 24.dp).fillMaxWidth()
            .graphicsLayer { alpha = (house.cam.value * 3f - 1.6f).coerceIn(0f, 1f) }.testTag("house-title"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.3f))) {
            // Over a sky that can be bright.
            val soft = androidx.compose.ui.graphics.Shadow(Color(0x59081028), Offset.Zero, 6f * d.density)
            FitText(title, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, shadow = soft), color = Palette.Text)
            Text(line, style = MaterialTheme.typography.bodyMedium.copy(shadow = soft), color = Palette.Text.copy(alpha = 0.88f), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.mayShorten())
        }
    }
}

/** Out front: Settings and Add a room, and your other houses down the street. */
@Composable
private fun BoxScope.Street(house: HouseView, plan: HousePlan, moment: HouseMoment, shown: String, foot: Dp, onSettings: () -> Unit) {
    val hub = house.hub
    val changes by hub.prefs.changes.collectAsState()
    val here by hub.hereHouse.collectAsState()
    val others = remember(changes, shown) { hub.prefs.houses.filter { it.id != shown } }
    androidx.compose.runtime.SideEffect { house.neighbors = others.isNotEmpty() }
    if (house.carrying != null || house.moving != null) return
    val ink = if (moment.darkWords) Color(0xFF18223F) else Palette.Text
    Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = foot + 26.dp)
            .graphicsLayer { alpha = (house.cam.value * 3f - 1.8f).coerceIn(0f, 1f) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconButton(AppIcons.Add, "Add a room", size = 48.dp, iconSize = 21.dp, tint = Palette.Text, background = Color(0xFF232949)) { AddTv.open(hub) }
        Box(Modifier.width(10.dp))
        AppIconButton(AppIcons.Settings, "Settings", size = 48.dp, iconSize = 21.dp, tint = Palette.Text, background = Color(0xFF232949)) { onSettings() }
        Box(Modifier.width(12.dp))
        if (others.isNotEmpty()) Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState(), reverseScrolling = true),
            horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically,
        ) {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.15f))) {
                others.forEachIndexed { i, h ->
                    Row(
                        (if (i == 0) Modifier.onGloballyPositioned { house.lawnEnd = it.wholeInWindow().left - house.origin.x } else Modifier).tactile(Corners.Card) { house.visit(h.id) }.padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(h.name, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten().widthIn(max = 110.dp))
                            Text(if (here == h.id) "You're here" else if (here != null) "Not on this Wi-Fi" else "Go there", fontSize = 10.sp, lineHeight = 13.sp, color = ink.copy(alpha = 0.8f), maxLines = 1)
                        }
                        Box(Modifier.width(8.dp))
                        Box(Modifier.size(width = 46.dp, height = 44.dp).drawBehind { drawLittleHouse(lit = here == h.id, moment) })
                    }
                }
            }
        }
    }
}
