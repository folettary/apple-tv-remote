package app.tvremote.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.MOVIE_KEY
import app.tvremote.devices.Phase
import app.tvremote.devices.SavedTitle
import app.tvremote.devices.asPlaying
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * How you get around the app. It has two halves, the remote and what to watch, and whichever one
 * you're not on waits at the bottom of the screen:
 *  - On the Remote, the next titles from My List peek up from the bottom edge. Pull them up (or
 *    tap them) and My List rises over the remote, while the touchpad shrinks into the bar.
 *  - Everywhere else that bar shows what's on. Pull it up (or tap it) and it grows back into the
 *    touchpad. The round button beside it goes to My List from Discover, and the other way.
 * Settings is in the TV button's sheet, at the top right of every page (see [OpenSettings]).
 */

/** How far the posters peek up over the bottom of the Remote. */
internal val PeekHeight = 58.dp
private val BarHeight = 66.dp
private val BarSide = 14.dp
private val BarFoot = 12.dp
private val BarGap = 10.dp

/** What a page's foot leaves free, over the phone's own buttons, so its last row clears the bar. */
internal val BarRoom = BarHeight + BarFoot * 2

/** How far the app is between its halves, and which way it's moving. */
@Stable
class Halves(browsing: Boolean) {
    /** 0 on the Remote, 1 on the other half; in between while one gives way to the other. */
    val at = Animatable(if (browsing) 1f else 0f)

    /** True when the other half rises over the remote like a sheet; false when it sinks back behind it. */
    var rising by mutableStateOf(!browsing)

    /** A finger is on the posters or on the bar. */
    var pullingPosters by mutableStateOf(false)
    var pullingBar by mutableStateOf(false)

    /** How fast the finger was going when it let go, for the settle to carry on from. */
    internal var fling = 0f

    suspend fun settle(browsing: Boolean) {
        aim()
        val v = fling
        fling = 0f
        at.animateTo(if (browsing) 1f else 0f, spring(dampingRatio = 1f, stiffness = 330f), initialVelocity = if (v != 0f) v else at.velocity)
    }

    /** From rest, the way it's about to move (never changed half way, or the page would jump). */
    internal fun aim() {
        if (at.value <= 0f) rising = true else if (at.value >= 1f) rising = false
    }
}

/** Whether letting go here finishes the pull: far enough along, or a flick that way. [v] is halves per second. */
internal fun pullLands(at: Float, v: Float): Boolean = v > 1.1f || (at > 0.24f && v > -0.5f)

// ------------------------------------------------------------------ the pad, as the bar sees it

/**
 * The touchpad on screen: where it is, and its picture, which the bar takes along as the pad
 * shrinks into it. While it's away the pad itself isn't drawn; the picture is.
 */
class PadPort internal constructor(internal val picture: GraphicsLayer?) {
    internal var rect by mutableStateOf<Rect?>(null)

    /** The room has no remote (nothing set up): the bar just fades in and out where it is. */
    internal var none by mutableStateOf(false)

    /** The pad would show an app's lit logo now: one picked from the neon signs can fly there (NeonApps.kt). */
    internal var takesLogo = false
    internal var away: () -> Float = { 0f }
}

/** The pad of the remote in front (none for the one beside it, or the quick remote). */
val LocalPadPort = staticCompositionLocalOf<PadPort?> { null }

@Composable
fun rememberPadPort(halves: Halves, house: HouseView? = null): PadPort {
    val picture = if (frostWorks) rememberGraphicsLayer() else null
    return remember(picture, halves, house) { PadPort(picture).apply { away = { maxOf(halves.at.value, house?.cam?.value ?: 0f) } } }
}

fun Modifier.padPort(port: PadPort?): Modifier = if (port == null) this else this
    .onGloballyPositioned { port.rect = it.wholeInWindow() }
    .drawWithContent {
        val picture = port.picture
        if (picture != null && port.away() > 0f) picture.record { this@drawWithContent.drawContent() } else drawContent()
    }

// ------------------------------------------------------------------ the layers

/** The remote's half: fades as the other half rises over it; coming back, it waits until that one is nearly gone. */
fun Modifier.remoteHalf(h: Halves): Modifier = graphicsLayer { alpha = (1f - h.at.value * if (h.rising) 1.6f else 2.2f).coerceIn(0f, 1f) }

/** The other half: rises from the bottom edge with rounded corners, or sinks back and fades. */
fun Modifier.browseHalf(h: Halves, foot: Dp): Modifier = graphicsLayer {
    val p = h.at.value
    if (p >= 1f) return@graphicsLayer
    if (h.rising) {
        translationY = (size.height - foot.toPx()) * (1f - p)
        // Solid almost at once, so the remote's words never show through it.
        alpha = (p * 16f).coerceIn(0f, 1f)
    } else {
        val s = lerp(0.9f, 1f, p)
        scaleX = s; scaleY = s
        alpha = ((p - 0.45f) * 2.2f).coerceIn(0f, 1f)
    }
    shape = RoundedCornerShape((34f * (1f - p)).coerceAtLeast(0f).dp)
    clip = true
}.drawWithContent {
    drawContent()
    // A fine light edge, so it reads as a sheet lying over the remote (both are black).
    val p = h.at.value
    if (p > 0f && p < 1f && h.rising) {
        val r = 34.dp.toPx() * (1f - p)
        drawRoundRect(
            Brush.verticalGradient(0f to Color.White.copy(alpha = 0.22f * (1f - p)), 0.25f to Color.Transparent),
            cornerRadius = CornerRadius(r, r), style = Stroke(1.5.dp.toPx()),
        )
    }
}

/** Darkens the page's foot, so the bar and the phone's buttons read over any poster. */
@Composable
private fun BoxScope.BarShade(foot: Dp, alpha: () -> Float) {
    Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(foot + BarRoom + 16.dp).graphicsLayer { this.alpha = alpha() }.background(
            Brush.verticalGradient(0f to Color.Transparent, 0.7f to Palette.Background.copy(alpha = 0.78f), 1f to Palette.Background.copy(alpha = 0.96f)),
        ),
    )
}

/**
 * Everything at the bottom edge: the peeking posters, the bar the pad turns into, and the round
 * button. Lies over both halves and fills the stage; [foot] is the phone's own buttons.
 * [tab] is the page that's open (0 on the Remote), [shown] the one the browsing half has.
 * [aside]: something on the page has the bar's place for now, so the bar and the button drop away.
 * [onBrowse] and [onRemote] make the switch; the halves settle by themselves after it.
 */
@Composable
fun BoxScope.OtherHalf(
    hub: DeviceHub, halves: Halves, port: PadPort, frost: Frost, foot: Dp, tab: Int, shown: Int, aside: Boolean = false,
    onReach: () -> Unit, onBrowse: () -> Unit, onRemote: () -> Unit, onTab: (Int) -> Unit,
) {
    // Which half it rests on, for a pull that's let go of too early.
    val browsing by rememberUpdatedState(tab != 0)
    BoxWithConstraints(Modifier.matchParentSize()) {
        val density = LocalDensity.current
        val scope = rememberCoroutineScope()
        // A pull this long takes one half all the way to the other.
        val reach = with(density) { maxHeight.toPx() } * 0.55f
        val low by remember(halves) { derivedStateOf { halves.at.value < 0.5f } }
        val between by remember(halves) { derivedStateOf { halves.at.value > 0f } }
        val notThere by remember(halves) { derivedStateOf { halves.at.value < 1f } }

        if (notThere) PeekPosters(hub, halves, foot)
        if (between) {
            val gone by animateFloatAsState(if (aside) 1f else 0f, tween(300, easing = Motion.Glide), label = "aside")
            BarShade(foot) { halves.at.value * (1f - gone) }
            val drop = Modifier.matchParentSize().graphicsLayer { translationY = gone * (foot + BarRoom).toPx(); alpha = 1f - gone }
            Box(drop) { MorphBar(hub, halves, port, foot) }
            val to = if (shown == MY_LIST_TAB) DISCOVER_TAB else MY_LIST_TAB
            if (gone < 1f) Box(drop) { RoundTab(to, halves, frost, foot) { onTab(to) } }
        }

        // The touch areas stay still while the things drawn under them move, so a pull never fights itself.
        if ((low || halves.pullingPosters) && !halves.pullingBar) {
            val pull = rememberDraggableState { dy -> scope.launch { halves.at.snapTo((halves.at.value - dy / reach).coerceIn(0f, 1f)) } }
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = foot).height(PeekHeight).testTag("peek")
                    .draggable(
                        pull, Orientation.Vertical,
                        onDragStarted = { halves.aim(); onReach(); halves.pullingPosters = true },
                        onDragStopped = { v ->
                            halves.pullingPosters = false
                            val speed = -v / reach
                            if (pullLands(halves.at.value, speed)) {
                                halves.fling = speed
                                Haptics.click()
                                // Caught on its way there already: just carry on.
                                if (browsing) scope.launch { halves.settle(true) } else onBrowse()
                            } else scope.launch { halves.settle(browsing) }
                        },
                    )
                    .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { Haptics.click(); onReach(); onBrowse() }
                    .semantics { contentDescription = "My List" },
            )
        }
        if ((!low || halves.pullingBar) && !halves.pullingPosters && !aside) {
            val pull = rememberDraggableState { dy -> scope.launch { halves.at.snapTo((halves.at.value + dy / reach).coerceIn(0f, 1f)) } }
            Box(
                Modifier.align(Alignment.BottomStart).padding(start = BarSide, end = BarSide + BarHeight + BarGap, bottom = foot + BarFoot)
                    .fillMaxWidth().height(BarHeight).testTag("remote-bar")
                    .draggable(
                        pull, Orientation.Vertical,
                        onDragStarted = { halves.aim(); halves.pullingBar = true },
                        onDragStopped = { v ->
                            halves.pullingBar = false
                            val speed = v / reach
                            if (pullLands(1f - halves.at.value, -speed)) {
                                halves.fling = speed
                                Haptics.click()
                                if (browsing) onRemote() else scope.launch { halves.settle(false) }
                            } else scope.launch { halves.settle(browsing) }
                        },
                    )
                    .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { Haptics.click(); onRemote() }
                    .semantics { contentDescription = "Remote" },
            ) { BarPlay(hub, halves) }
        }
    }
}

// ------------------------------------------------------------------ the posters under the Remote

/** Up to five titles you could put on next, fanned out with only their tops showing. */
@Composable
private fun BoxScope.PeekPosters(hub: DeviceHub, halves: Halves, foot: Dp) {
    val next = rememberUpNext(hub)
    BoxWithConstraints(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(PeekHeight + foot).clearAndSetSemantics { }.graphicsLayer {
            val p = halves.at.value
            // Pulled, they lead the page up; coming back, they rise into place last.
            translationY = if (halves.rising) -p * 190.dp.toPx() else p * 90.dp.toPx()
            alpha = (1f - p * 3.2f).coerceIn(0f, 1f)
        },
    ) {
        val mid = maxWidth / 2
        val card = 76.dp
        val step = minOf(68.dp, (maxWidth - card - 12.dp) / 4)
        Box(Modifier.align(Alignment.TopCenter).padding(top = 1.dp).size(width = 38.dp, height = 4.dp).clip(Corners.Pill).background(Color.White.copy(alpha = 0.38f)))
        if (next.isEmpty()) {
            // Nothing saved (or not read yet): the edge of an empty sheet that says what it is.
            Row(
                Modifier.fillMaxSize().padding(top = 12.dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Palette.SurfaceHigh).padding(top = 11.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(AppIcons.VideoLibrary, null, tint = Palette.Text, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("My List", style = MaterialTheme.typography.labelLarge, color = Palette.Text, maxLines = 1)
            }
            return@BoxWithConstraints
        }
        // The middle one is next up and sits on top; the rest go out to its sides in turn.
        val slots = next.mapIndexed { i, t -> t to (if (i % 2 == 1) 1 else -1) * ((i + 1) / 2) }
        // An even number leans to one side: shift by half a step so the fan stays centered.
        val lean = if (next.size % 2 == 0) 0.5f else 0f
        slots.sortedByDescending { abs(it.second) }.forEach { (t, slot) ->
            val d = slot - lean
            PosterArt(
                t.poster, t.title, track = false,
                modifier = Modifier.offset(x = mid - card / 2 + step * d, y = 11.dp + 4.5.dp * (d * d))
                    .graphicsLayer { rotationZ = d * 5f; shadowElevation = 10.dp.toPx(); shape = Corners.Control; clip = true }
                    .size(width = card, height = card * 1.5f).background(Palette.SurfaceHigh),
            )
        }
    }
}

/** What you'd likely put on next, from what My List already knows: shows you're in the middle of first. */
@Composable
private fun rememberUpNext(hub: DeviceHub): List<SavedTitle> {
    val lib = hub.library
    val next by produceState(LastUpNext.titles, lib) {
        // Conflated: a slow reader here must never fill the library's queue and cost My List its updates.
        merge(lib.items.map { }, lib.snapshotReady.map { }, lib.rebuilt.map { }, lib.reloaded).conflate().collect {
            value = withContext(Dispatchers.Default) { runCatching { upNext(hub) }.getOrDefault(value) }
            LastUpNext.titles = value
        }
    }
    return next
}

/** Kept while the app runs, so the posters are there at once each time the Remote comes back. */
private object LastUpNext { @Volatile var titles: List<SavedTitle> = emptyList() }

private fun upNext(hub: DeviceHub): List<SavedTitle> {
    val lib = hub.library
    fun rank(t: SavedTitle): Int {
        if (t.poster == null) return 9
        if (!t.isSeries) return when {
            MOVIE_KEY in t.watched -> 4
            (lib.cachedMovie(t.id) as? DeviceHub.Availability.Streaming)?.options?.any { it.included } == true -> 1
            else -> 3
        }
        // Not looked up yet: one you've started is still the likelier pick.
        val data = lib.cached(t.id) ?: return if (t.watched.isEmpty()) 3 else 1
        if (lib.status(t, data).phase != Phase.READY) return if (t.watched.isEmpty()) 3 else 2
        return if (t.watched.isEmpty()) 1 else 0
    }
    return lib.items.value.map { it to rank(it) }.filter { it.second < 9 }
        .sortedWith(compareBy<Pair<SavedTitle, Int>> { it.second }.thenByDescending { it.first.lastWatchedAt ?: it.first.addedAt })
        .take(5).map { it.first }
}

// ------------------------------------------------------------------ the bar

/** What the bar says: what's starting or playing, or else the room and what its device is doing. */
private class BarWords(val title: String, val line: String?, val art: Any?, val service: String?, val playing: DeviceHub.NowPlaying?)

@Composable
private fun barWords(hub: DeviceHub): BarWords {
    val starting = startingNow(hub)
    val now by hub.nowPlaying.collectAsState()
    hub.activeTvId.collectAsState().value
    val music by hub.frontMusic.collectAsState()
    val n = music?.asPlaying() ?: now
    val l = starting?.launch
    if (starting != null) {
        val service = l?.service ?: starting.assist?.service
        return BarWords(l?.title ?: starting.assist?.text ?: service ?: hub.activeName, l?.status?.ifBlank { null } ?: service, l?.poster, service, null)
    }
    if (n != null) {
        val word = if (n.paused) "Paused" else "Playing"
        return if (nowNamed(n)) BarWords(n.title.orEmpty(), listOfNotNull(n.subtitle, n.app).joinToString(" · ").ifBlank { word }, padArt(n), n.app, n)
        else BarWords(n.app ?: word, if (n.app == null) hub.activeName else "$word · ${hub.activeName}", padArt(n), n.app, n)
    }
    val state = (if (hub.hasTv) (if (hub.smart != null) smartState(hub) else samsungState(hub)) else null) ?: appleTvState(hub)
    return BarWords(hub.activeName, listOfNotNull(playerName(hub) ?: "Nothing set up", state?.text).joinToString(" · "), null, null, null)
}

/**
 * The touchpad on its way to being the bar, and the bar itself. Drawn only: the touches go to the
 * still area over it. It travels between the pad's place and the bar's, the pad's picture melting
 * into the bar's words as it goes.
 */
@Composable
private fun BoxScope.MorphBar(hub: DeviceHub, halves: Halves, port: PadPort, foot: Dp) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val w = barWords(hub)
    val svc = remember(w.service) { nowService(w.service) }
    Box(
        Modifier.matchParentSize().onGloballyPositioned { origin = it.wholeInWindow().topLeft }.layout { m, c ->
            val p = halves.at.value
            val width = c.maxWidth
            val side = BarSide.toPx()
            val bar = Rect(
                side, c.maxHeight - (foot + BarFoot + BarHeight).toPx(),
                width - side - (BarHeight + BarGap).toPx(), c.maxHeight - (foot + BarFoot).toPx(),
            )
            // Before the remote has been on screen (the app opened on My List): about where its pad will be.
            val pad = if (port.none) bar else port.rect?.translate(-origin.x, -origin.y) ?: Rect(20.dp.toPx(), c.maxHeight * 0.24f, width - 20.dp.toPx(), c.maxHeight * 0.66f)
            val r = androidx.compose.ui.geometry.lerp(pad, bar, p)
            val it = m.measure(Constraints.fixed(r.width.toInt().coerceAtLeast(1), r.height.toInt().coerceAtLeast(1)))
            layout(width, c.maxHeight) { it.place(r.left.toInt(), r.top.toInt()) }
        },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val p = halves.at.value
                // Without the pad's picture (before Android 12) the pad fades where it is, and the bar fades in.
                alpha = if (port.picture == null || port.none) ((p - 0.3f) * 2.5f).coerceIn(0f, 1f) else 1f
                shadowElevation = 14.dp.toPx() * p
                shape = RoundedCornerShape(lerp(36f, 24f, p).dp)
                clip = true
            }.background(Color(0xFF1F1F24)),
        ) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((halves.at.value - 0.1f) * 2.2f).coerceIn(0f, 1f) }) {
                if (w.service != null) Box(Modifier.fillMaxSize().brandWash(svc))
                if (w.art != null) NowArt(w.art, Modifier.fillMaxSize())
                // The words' side is darker, so they read over any picture.
                if (w.service != null || w.art != null) Box(
                    Modifier.fillMaxSize().background(
                        Brush.horizontalGradient(0f to Palette.Background.copy(alpha = 0.82f), 0.65f to Palette.Background.copy(alpha = 0.55f), 1f to Palette.Background.copy(alpha = 0.25f)),
                    ),
                )
            }
            val picture = port.picture
            if (picture != null && !port.none) Box(
                Modifier.fillMaxSize().graphicsLayer { alpha = (1f - halves.at.value * 1.6f).coerceIn(0f, 1f) }.drawBehind {
                    val from = picture.size
                    if (from.width <= 0 || from.height <= 0) return@drawBehind
                    val s = maxOf(size.width / from.width, size.height / from.height)
                    // A little above the middle: where the faces are.
                    clipRect { withTransform({ translate((size.width - from.width * s) / 2f, (size.height - from.height * s) * 0.35f); scale(s, s, Offset.Zero) }) { drawLayer(picture) } }
                },
            )
            BarLabel(w, Modifier.graphicsLayer { alpha = ((halves.at.value - 0.5f) * 2.5f).coerceIn(0f, 1f) })
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = halves.at.value.coerceIn(0f, 1f) }.border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(24.dp)))
    }
}

@Composable
private fun BoxScope.BarLabel(w: BarWords, modifier: Modifier) {
    val n = w.playing
    Row(modifier.fillMaxSize().padding(start = 14.dp, end = if (n != null) 64.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (w.service == null && n == null) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
                Icon(AppIcons.SettingsRemote, null, tint = Palette.Text, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(11.dp))
        }
        Column(Modifier.weight(1f)) {
            // The bar is one height at every text size, so its words stop growing where they'd run out of it.
            Text(w.title, fontSize = barSp(15f), lineHeight = barSp(19f), fontWeight = FontWeight.SemiBold, color = Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten())
            w.line?.let { Text(it, fontSize = barSp(12f), lineHeight = barSp(16f), color = Palette.Text.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten().padding(top = 1.dp)) }
        }
    }
    val dur = n?.durationMs
    val pos = n?.let { livePosition(it) }
    if (n != null && !n.live && pos != null && dur != null && dur > 0) Box(
        modifier.align(Alignment.BottomStart).padding(horizontal = 14.dp).padding(bottom = 5.dp).fillMaxWidth().height(2.5.dp).clip(Corners.Pill).background(Color.White.copy(alpha = 0.18f)),
    ) { Box(Modifier.fillMaxWidth((pos.toFloat() / dur).coerceIn(0f, 1f)).fillMaxHeight().clip(Corners.Pill).background(Color.White)) }
}

/** Text sizes inside the fixed-height bar: they follow the phone's text size up to 130%. */
@Composable
private fun barSp(size: Float): androidx.compose.ui.unit.TextUnit = with(LocalDensity.current) { (size * fontScale.coerceAtMost(1.3f)).dp.toSp() }

/** Play or pause from the bar, without going to the remote. */
@Composable
private fun BoxScope.BarPlay(hub: DeviceHub, halves: Halves) {
    val now by hub.nowPlaying.collectAsState()
    val music by hub.frontMusic.collectAsState()
    if (startingNow(hub) != null) return
    val n = music?.asPlaying() ?: now ?: return
    Box(
        Modifier.align(Alignment.CenterEnd).padding(end = 11.dp).graphicsLayer {
            val q = (halves.at.value * 3f - 2f).coerceIn(0f, 1f)
            alpha = q; scaleX = lerp(0.6f, 1f, q); scaleY = scaleX
        },
    ) {
        AppIconButton(
            if (n.paused) AppIcons.PlayArrow else AppIcons.Pause, if (n.paused) "Play" else "Pause",
            size = 44.dp, iconSize = 18.dp, tint = Palette.Background, background = Palette.Text,
            glyph = { PlayPauseGlyph(n.paused, 18.dp, Palette.Background) },
        ) { hub.playPause() }
    }
}

// ------------------------------------------------------------------ the round button

internal const val DISCOVER_TAB = 1

/** The other place to browse: Discover from My List, My List from Discover. Titles you add fly into it. */
@Composable
private fun BoxScope.RoundTab(to: Int, halves: Halves, frost: Frost, foot: Dp, onClick: () -> Unit) {
    val list = to == MY_LIST_TAB
    val bump = remember { Animatable(1f) }
    val landed = MyListFlight.landed.intValue
    val first = remember { landed }
    LaunchedEffect(landed) {
        if (landed != first && list) { bump.animateTo(1.15f, androidx.compose.animation.core.tween(110)); bump.animateTo(1f, Motion.pop()) }
    }
    // Titles fly here only while it is My List's button.
    var at by remember { mutableStateOf<Rect?>(null) }
    DisposableEffect(list, at) {
        MyListFlight.target = if (list) at else null
        onDispose { MyListFlight.target = null }
    }
    val label = if (list) "My List" else "Discover"
    Box(
        Modifier.align(Alignment.BottomEnd).padding(end = BarSide, bottom = foot + BarFoot).size(BarHeight)
            .onGloballyPositioned { at = it.boundsInWindow() }
            .testTag("round-tab")
            .graphicsLayer {
                val q = (halves.at.value * 2f - 1f).coerceIn(0f, 1f)
                scaleX = q * bump.value; scaleY = scaleX; alpha = q
            }
            .tactile(CircleShape, onClick = onClick).frosted(frost, tint = Palette.SurfaceHighest)
            .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
            .semantics { contentDescription = label; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        PopSwap(list) { l ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(if (l) AppIcons.VideoLibrary else AppIcons.Movie, null, tint = Palette.Text, modifier = Modifier.size(23.dp))
                Spacer(Modifier.height(2.dp))
                // One size at every text size: it has to stay inside the circle.
                Text(
                    if (l) "My List" else "Discover", fontSize = with(LocalDensity.current) { 10.dp.toSp() }, lineHeight = with(LocalDensity.current) { 13.dp.toSp() },
                    fontWeight = FontWeight.SemiBold, color = Palette.Text, maxLines = 1, softWrap = false,
                )
            }
        }
    }
}

/** Asks for Settings, from the round button's rooms on any page. */
object OpenSettings {
    val request = mutableStateOf(false)
}
