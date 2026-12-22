package app.tvremote.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext

/**
 * The app's shared motion: one easing for things that travel, one spring for things that settle
 * with a little overshoot, one for small pops. New animations use these so the app moves as one.
 */
object Motion {
    /** Fast start, long soft landing (pages, cards growing, bars gliding). */
    val Glide = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    /** Settles with a small overshoot (tab pill, list springing back). */
    fun <T> bouncy(): SpringSpec<T> = spring(dampingRatio = 0.62f, stiffness = 380f)

    /** A quick pop for small things (a check filling, an icon bump, a badge). */
    fun <T> pop(): SpringSpec<T> = spring(dampingRatio = 0.45f, stiffness = 650f)
}

/**
 * False when the phone's "Remove animations" setting is on. Compose already shortens one-off
 * animations then; looping and purely decorative motion (art drift, dot waves, finger trails)
 * checks this and stays still.
 */
@Composable
fun rememberMotionOn(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
            ) > 0f
        }.getOrDefault(true)
    }
}

/**
 * Adding to My List: a small copy of the poster flies in an arc from where you added it down to
 * the round My List button, which bumps when it lands. [FlightLayer] draws it over everything.
 */
object MyListFlight {
    class Flight(val id: Long, val from: androidx.compose.ui.geometry.Rect, val art: String?)

    val current = androidx.compose.runtime.mutableStateOf<Flight?>(null)

    /** The round My List button, in window coordinates (null while it shows Discover). */
    var target: androidx.compose.ui.geometry.Rect? = null

    /** Counts landings; the My List button bumps on each. */
    val landed = androidx.compose.runtime.mutableIntStateOf(0)

    fun launch(from: androidx.compose.ui.geometry.Rect, art: String?) {
        if (target == null || from.isEmpty) return
        current.value = Flight(System.nanoTime(), from, art)
    }
}

/**
 * Fires [MyListFlight] from a poster when [saved] turns true while it's on screen (not when it
 * was already saved on opening). Put [Modifier.flightSource] on the poster with the same [spot].
 */
@androidx.compose.runtime.Composable
fun FlyToMyListOnSave(saved: Boolean, spot: androidx.compose.runtime.MutableState<androidx.compose.ui.geometry.Rect?>, art: String?) {
    val motionOn = rememberMotionOn()
    var was by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(saved) }
    androidx.compose.runtime.LaunchedEffect(saved) {
        if (saved && !was && motionOn) spot.value?.let { MyListFlight.launch(it, art) }
        was = saved
    }
}

/** Records this poster's place on screen for [FlyToMyListOnSave]. */
fun androidx.compose.ui.Modifier.flightSource(spot: androidx.compose.runtime.MutableState<androidx.compose.ui.geometry.Rect?>): androidx.compose.ui.Modifier =
    this.then(androidx.compose.ui.Modifier.onGloballyPositioned { spot.value = it.boundsInWindow() })

/** Draws the poster in flight; touches pass straight through. Place it over the whole window. */
@androidx.compose.runtime.Composable
fun FlightLayer() {
    TitleFlight.current.value?.let { TitleFlightView(it) }
    FaceFlight.current.value?.let { FaceFlightView(it) }
    MyListFlight.current.value?.let { MyListFlightView(it) }
}

/**
 * Opening an actor from a face (a title's cast, or Discover's search): the photo flies to its
 * place on their page and grows into it; Back carries it home to the row. Drawn by [FlightLayer].
 */
object FaceFlight {
    class Flight(val id: Long, val person: app.tvremote.core.search.Person, val from: androidx.compose.ui.geometry.Rect, val home: androidx.compose.ui.geometry.Rect?)

    val current = androidx.compose.runtime.mutableStateOf<Flight?>(null)

    /** The open actor page's photo, in window coordinates. */
    val target = androidx.compose.runtime.mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)

    /** Where each actor's face was tapped, for the way back. */
    private val homes = HashMap<Any, androidx.compose.ui.geometry.Rect>()

    fun tapped(person: app.tvremote.core.search.Person, from: androidx.compose.ui.geometry.Rect?) {
        if (from == null) homes.remove(person.id) else homes[person.id] = from
    }

    /** The page for [person] is opening; [motionOn] is the phone's Remove animations setting. */
    fun open(person: app.tvremote.core.search.Person, motionOn: Boolean) {
        val from = homes[person.id]
        target.value = null
        current.value = if (from != null && motionOn) Flight(System.nanoTime(), person, from, home = null) else null
    }

    fun close(person: app.tvremote.core.search.Person, motionOn: Boolean) {
        val from = target.value
        val home = homes.remove(person.id)
        current.value = if (from != null && !from.isEmpty && home != null && motionOn) Flight(System.nanoTime(), person, from, home) else null
    }
}

@androidx.compose.runtime.Composable
private fun FaceFlightView(f: FaceFlight.Flight) {
    val t = androidx.compose.runtime.remember(f.id) { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(f.id) {
        fun over() { if (FaceFlight.current.value?.id == f.id) FaceFlight.current.value = null }
        if (f.home == null) {
            val placed = kotlinx.coroutines.withTimeoutOrNull(500) {
                androidx.compose.runtime.snapshotFlow { FaceFlight.target.value }.first { it != null }
            }
            if (placed == null) { over(); return@LaunchedEffect }
        }
        t.animateTo(1f, androidx.compose.animation.core.tween(if (f.home == null) 440 else 380, easing = Motion.Glide))
        over()
    }
    val p = t.value
    val r = androidx.compose.ui.geometry.lerp(f.from, f.home ?: FaceFlight.target.value ?: f.from, p)
    var origin by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        Headshot(
            f.person, with(density) { r.width.toDp() },
            androidx.compose.ui.Modifier
                .offset { androidx.compose.ui.unit.IntOffset((r.left - origin.x).toInt(), (r.top - origin.y).toInt()) }
                // Lands, then melts into the real photo underneath.
                .graphicsLayer { alpha = if (p > 0.88f) (1f - p) / 0.12f else 1f },
        )
    }
}

@androidx.compose.runtime.Composable
private fun MyListFlightView(f: MyListFlight.Flight) {
    val to = MyListFlight.target ?: return
    val t = androidx.compose.runtime.remember(f.id) { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(f.id) {
        // Speeds up as it falls toward the tab, like it's being pulled in.
        t.animateTo(1f, androidx.compose.animation.core.tween(640, easing = CubicBezierEasing(0.45f, 0f, 0.8f, 0.45f)))
        MyListFlight.landed.intValue++
        if (MyListFlight.current.value?.id == f.id) MyListFlight.current.value = null
    }
    var origin by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.layout.Box(
        androidx.compose.ui.Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() },
    ) {
        val p = t.value
        val start = f.from.center - origin
        val end = to.center - origin
        // A curve that swings out to the side before dropping into the tab.
        val ctrl = androidx.compose.ui.geometry.Offset(maxOf(start.x, end.x) + with(density) { 70.dp.toPx() }, start.y + (end.y - start.y) * 0.1f)
        val q = 1f - p
        val at = start * (q * q) + ctrl * (2f * q * p) + end * (p * p)
        val w = androidx.compose.ui.util.lerp(f.from.width.coerceAtMost(with(density) { 120.dp.toPx() }), with(density) { 18.dp.toPx() }, p)
        val h = w * 1.5f
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier
                .offset { androidx.compose.ui.unit.IntOffset((at.x - w / 2f).toInt(), (at.y - h / 2f).toInt()) }
                .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                .graphicsLayer {
                    alpha = if (p > 0.85f) (1f - p) / 0.15f else 1f
                    shadowElevation = 12.dp.toPx() * q
                    shape = Corners.Small
                    clip = true
                }
                .background(Palette.SurfaceHigh),
        ) { if (f.art != null) PosterArt(f.art, "", androidx.compose.ui.Modifier.fillMaxSize(), track = false) }
    }
}

/** Where each poster was last drawn on screen, by its picture (any size of the same TMDB art). */
object PosterSpots {
    private val spots = HashMap<String, androidx.compose.ui.geometry.Rect>()
    private val size = Regex("/t/p/[^/]+/")

    private fun key(url: String) = url.replace(size, "/t/p/")

    fun put(url: String, rect: androidx.compose.ui.geometry.Rect) {
        if (rect.width > 0f && rect.height > 0f) spots[key(url)] = rect
    }

    fun get(url: String?): androidx.compose.ui.geometry.Rect? = url?.let { spots[key(it)] }
}

/**
 * Opening a title from a poster: that poster lifts off the list and grows into the title page's
 * poster spot while the page fades in around it; Back carries it home to its slot. Drawn by
 * [FlightLayer]; the page reports its poster spot in [target].
 */
object TitleFlight {
    class Flight(val id: Long, val art: String, val from: androidx.compose.ui.geometry.Rect, val home: androidx.compose.ui.geometry.Rect?)

    val current = androidx.compose.runtime.mutableStateOf<Flight?>(null)

    /** The open title page's poster, in window coordinates. */
    val target = androidx.compose.runtime.mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)

    /** Where the title page grows from (the tapped poster's middle), as a fraction of the window. */
    var origin = androidx.compose.ui.graphics.TransformOrigin.Center

    fun open(art: String?, window: androidx.compose.ui.geometry.Size) {
        val from = PosterSpots.get(art)
        origin = if (from != null && window.width > 0f && window.height > 0f) {
            androidx.compose.ui.graphics.TransformOrigin(from.center.x / window.width, from.center.y / window.height)
        } else {
            androidx.compose.ui.graphics.TransformOrigin.Center
        }
        target.value = null
        current.value = if (art != null && from != null) Flight(System.nanoTime(), art, from, home = null) else null
    }

    fun close(art: String?) {
        val from = target.value
        val home = PosterSpots.get(art)
        current.value = if (art != null && from != null && home != null) Flight(System.nanoTime(), art, from, home) else null
    }
}

@androidx.compose.runtime.Composable
private fun TitleFlightView(f: TitleFlight.Flight) {
    val t = androidx.compose.runtime.remember(f.id) { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(f.id) {
        if (f.home == null) {
            // Wait for the page to place its poster (it's still growing in, so it's read live below).
            val placed = kotlinx.coroutines.withTimeoutOrNull(500) {
                androidx.compose.runtime.snapshotFlow { TitleFlight.target.value }.first { it != null }
            }
            if (placed == null) { if (TitleFlight.current.value?.id == f.id) TitleFlight.current.value = null; return@LaunchedEffect }
        }
        t.animateTo(1f, androidx.compose.animation.core.tween(if (f.home == null) 440 else 380, easing = Motion.Glide))
        if (TitleFlight.current.value?.id == f.id) TitleFlight.current.value = null
    }
    val end = f.home ?: TitleFlight.target.value ?: f.from
    val p = t.value
    val r = androidx.compose.ui.geometry.lerp(f.from, end, p)
    var origin by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier
                .offset { androidx.compose.ui.unit.IntOffset((r.left - origin.x).toInt(), (r.top - origin.y).toInt()) }
                .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
                .graphicsLayer {
                    // Lands, then melts into the real poster underneath.
                    alpha = if (p > 0.88f) (1f - p) / 0.12f else 1f
                    shadowElevation = 18.dp.toPx() * kotlin.math.sin(p * kotlin.math.PI.toFloat())
                    shape = Corners.Control
                    clip = true
                }
                .background(Palette.SurfaceHigh),
        ) { PosterArt(f.art, "", androidx.compose.ui.Modifier.fillMaxSize(), track = false) }
    }
}
