package app.tvremote.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp

/*
 * Pages that open from something: a Settings row grows into its page (GrowPages), a My List row
 * unfolds into its grid (Unfold), a room slides in beside the last one (RoomSlide), and setup
 * steps follow each other sideways (stepMotion). All of them finish at once with the phone's
 * Remove animations setting on.
 */

/** Where this is on screen, whole, even when part of it is scrolled out of view. */
internal fun LayoutCoordinates.wholeInWindow(): Rect = Rect(positionInWindow(), size.toSize())

// ------------------------------------------------------------------ a row grows into its page

/** The row that was just tapped, for the page it opens to grow out of. */
object GrowSpot {
    private var rect: Rect? = null
    private var at = 0L

    fun tapped(from: Rect?) { rect = from; at = SystemClock.uptimeMillis() }

    /** The row tapped a moment ago, once; null when the page was opened some other way. */
    internal fun take(): Rect? = rect.takeIf { SystemClock.uptimeMillis() - at < 1_000 }.also { rect = null }
}

/** A row's place, kept so [GrowSpot] can be told about it when it's tapped. */
class RowSpot { var rect: Rect? = null }

fun Modifier.growsFrom(spot: RowSpot): Modifier = onGloballyPositioned { spot.rect = it.wholeInWindow() }

private const val GrowMs = 420

/** A rounded window from [from] (relative to the page) to the whole page, as [p] goes 0 to 1. */
private class GrowShape(val from: Rect, val p: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { lerp(18.dp.toPx(), 0f, p) }
        return Outline.Rounded(
            RoundRect(
                Rect(lerp(from.left, 0f, p), lerp(from.top, 0f, p), lerp(from.right, size.width, p), lerp(from.bottom, size.height, p)),
                CornerRadius(r, r),
            ),
        )
    }
}

private class GrowMemory<T : Any>(var page: T) {
    val from = HashMap<T, Rect?>()
    var mover by mutableStateOf<T?>(null)
}

/**
 * Pages inside a tab, one opening over another: the tapped row (see [GrowSpot]) grows into its
 * page while the page under it settles back, and Back shrinks the page into that row again. Every
 * page keeps its scroll place while another is over it.
 */
@Composable
fun <T : Any> GrowPages(page: T, depth: (T) -> Int, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val memory = remember { GrowMemory(page) }
    val states = rememberSaveableStateHolder()
    if (memory.page != page) {
        val before = memory.page
        if (depth(page) > depth(before)) { memory.from[page] = GrowSpot.take(); memory.mover = page }
        else { memory.mover = before; states.removeState(before) }
        memory.page = page
    }
    AnimatedContent(
        page, modifier.fillMaxSize(),
        transitionSpec = {
            val deeper = depth(targetState) > depth(initialState)
            if (deeper) ContentTransform(
                EnterTransition.None,
                fadeOut(tween(GrowMs, easing = Motion.Glide), targetAlpha = 0.45f) + scaleOut(tween(GrowMs, easing = Motion.Glide), targetScale = 0.95f),
                targetContentZIndex = depth(targetState).toFloat(), sizeTransform = null,
            ) else ContentTransform(
                fadeIn(tween(GrowMs - 60, easing = Motion.Glide), initialAlpha = 0.45f) + scaleIn(tween(GrowMs - 60, easing = Motion.Glide), initialScale = 0.95f),
                // Held on screen while it shrinks into its row (below).
                fadeOut(tween(GrowMs - 60), targetAlpha = 0.99f),
                targetContentZIndex = depth(targetState).toFloat(), sizeTransform = null,
            )
        },
        label = "growPages",
    ) { shown ->
        val p by transition.animateFloat(transitionSpec = { tween(if (targetState == EnterExitState.Visible) GrowMs else GrowMs - 60, easing = Motion.Glide) }, label = "grow") {
            if (it == EnterExitState.Visible) 1f else 0f
        }
        var origin by remember { mutableStateOf(Offset.Zero) }
        val from = memory.from[shown]
        Box(
            Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }
                .graphicsLayer {
                    if (memory.mover != shown || p >= 1f) return@graphicsLayer
                    if (from != null) {
                        shape = GrowShape(from.translate(-origin.x, -origin.y), p)
                        clip = true
                        // Melts out of (and back into) the row's own look.
                        alpha = (p / 0.12f).coerceIn(0f, 1f)
                    } else {
                        alpha = p
                        translationY = (1f - p) * 48.dp.toPx()
                    }
                }
                .background(Palette.Background),
        ) {
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    if (memory.mover != shown || p >= 1f || from == null) return@graphicsLayer
                    alpha = ((p - 0.15f) / 0.5f).coerceIn(0f, 1f)
                    translationY = (from.top - origin.y) * (1f - p) * 0.6f
                },
            ) { states.SaveableStateProvider(shown) { content(shown) } }
        }
    }
}

// ------------------------------------------------------------------ a swipe row unfolds into its grid

/** Where the posters of My List's swipe rows are, so a row can unfold into its grid and fold back. */
class UnfoldSpots {
    private class Spot(val rect: Rect)

    private val now = HashMap<String, Spot>()
    /** The places when the grid opened: where its posters come from, and go home to on Back. */
    var home: Map<String, Rect> = emptyMap()
        private set

    fun open() { home = now.mapValues { it.value.rect } }

    /** Goes on each card of a swipe row. */
    @Composable
    fun card(id: String): Modifier {
        val mine = remember(id) { arrayOfNulls<Spot>(1) }
        androidx.compose.runtime.DisposableEffect(id) { onDispose { if (now[id] === mine[0]) now.remove(id) } }
        return Modifier.onGloballyPositioned { c -> Spot(c.wholeInWindow()).let { mine[0] = it; now[id] = it } }
    }
}

/** Inside an opening (or closing) grid: how far open it is, and where each poster came from. */
class Unfolding(val progress: State<Float>, val home: Map<String, Rect>)

val LocalUnfolding = staticCompositionLocalOf<Unfolding?> { null }

/** A grid card that flies from its place in the swipe row; one that wasn't on screen there rises in. */
fun Modifier.unfolds(id: String): Modifier = composed {
    val u = LocalUnfolding.current ?: return@composed this
    var at by remember { mutableStateOf<Offset?>(null) }
    val from = u.home[id]
    onGloballyPositioned { at = it.positionInWindow() }.graphicsLayer {
        val p = u.progress.value
        if (p >= 1f) return@graphicsLayer
        val a = at
        if (from != null && a != null && size.width > 0f) {
            transformOrigin = TransformOrigin(0f, 0f)
            val s = lerp(from.width / size.width, 1f, p)
            scaleX = s; scaleY = s
            translationX = (from.left - a.x) * (1f - p)
            translationY = (from.top - a.y) * (1f - p)
        } else {
            alpha = ((p - 0.35f) / 0.65f).coerceIn(0f, 1f)
            translationY = (1f - p) * 40.dp.toPx()
        }
    }
}

// ------------------------------------------------------------------ rooms side by side

private class RoomSlideMemory(var room: String, var live: GraphicsLayer?, var spare: GraphicsLayer?) {
    var dir = 1
    /** Through the round window instead, from there. */
    var how: Entrance? = null
    var ghost: GraphicsLayer? = null
    var run by mutableStateOf<Animatable<Float, AnimationVector1D>?>(null)
}

/**
 * Switching rooms slides the new room's remote in from its side of the list as the last room's
 * slides out the other way, as if the rooms sat next to each other. What slides out is the last
 * room's picture as it was drawn: everything live already belongs to the new room. Phones older
 * than Android 12 get the new room sliding in on its own.
 */
@Composable
fun RoomSlide(room: String, order: List<String>, house: HouseView? = null, content: @Composable () -> Unit) {
    val motionOn = rememberMotionOn()
    val a = if (frostWorks && motionOn) rememberGraphicsLayer() else null
    val b = if (frostWorks && motionOn) rememberGraphicsLayer() else null
    val m = remember(a, b) { RoomSlideMemory(room, a, b) }
    if (m.room != room) {
        m.dir = if (order.indexOf(room) >= order.indexOf(m.room)) 1 else -1
        m.room = room
        m.how = house?.entrance()
        // Under the house: the camera is what moves, so the remote is simply the new room's.
        if (m.how?.cut == true) m.run = null
        else if (motionOn) {
            val old = m.live
            m.live = m.spare; m.spare = old; m.ghost = old
            m.run = Animatable(0f)
        }
    }
    val run = m.run
    LaunchedEffect(run) {
        run ?: return@LaunchedEffect
        if (m.how?.from != null) run.animateTo(1f, tween(620, easing = androidx.compose.animation.core.LinearEasing))
        else run.animateTo(1f, tween(420, easing = Motion.Glide))
        m.ghost = null
    }
    var corner by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Box(
        Modifier.fillMaxSize().onGloballyPositioned { corner = it.positionInWindow() }.drawWithContent {
            val p = run?.value ?: 1f
            val live = m.live
            val from = m.how?.from
            if (from != null && p < 1f) {
                live?.record { this@drawWithContent.drawContent() }
                throughWindow(p, from - corner, m.how?.ring ?: Color.White, m.ghost?.let { g -> { drawLayer(g) } }) {
                    if (live != null) drawLayer(live) else this@drawWithContent.drawContent()
                }
                return@drawWithContent
            }
            if (live == null) {
                if (p >= 1f) drawContent()
                else clipRect { translate(left = m.dir * size.width * (1f - p) * 0.35f) { this@drawWithContent.drawContent() } }
                return@drawWithContent
            }
            // Drawn into a layer each time, so the picture is there when the next room takes over.
            live.record { this@drawWithContent.drawContent() }
            if (p >= 1f) { drawLayer(live); return@drawWithContent }
            clipRect {
                m.ghost?.let { g -> translate(left = -m.dir * size.width * p) { drawLayer(g) } }
                translate(left = m.dir * size.width * (1f - p)) { drawLayer(live) }
            }
        },
    ) { content() }
}

/**
 * The other room seen through the round button: the window opens from [at] until it's the whole
 * page, and the room comes up to meet you as the last one falls back a little.
 */
private fun DrawScope.throughWindow(p: Float, at: Offset, ring: Color, old: (DrawScope.() -> Unit)?, new: DrawScope.() -> Unit) {
    val open = if (p < 0.5f) 4 * p * p * p else 1f - (-2 * p + 2).let { it * it * it } / 2
    val far = listOf(Offset.Zero, Offset(size.width, 0f), Offset(0f, size.height), Offset(size.width, size.height)).maxOf { (it - at).getDistance() }
    val r = lerp(20.dp.toPx(), far + 4.dp.toPx(), open)
    old?.let { scale(lerp(1f, 0.93f, open)) { it() } }
    val hole = Path().apply { addOval(Rect(at, r)) }
    clipPath(hole) {
        drawRect(Palette.Background)
        scale(lerp(1.18f, 1f, open), pivot = at) { new() }
    }
    drawCircle(ring.copy(alpha = (1f - open) * 0.9f), r, at, style = Stroke(3.dp.toPx()))
}

// ------------------------------------------------------------------ one step after another

/** Setup steps: the next one comes in from the right as the last leaves to the left; Back the other way. */
fun <S> AnimatedContentTransitionScope<S>.stepMotion(order: (S) -> Int): ContentTransform {
    val dir = if (order(targetState) >= order(initialState)) 1 else -1
    val glide = tween<IntOffset>(420, easing = Motion.Glide)
    return ContentTransform(
        slideInHorizontally(glide) { w -> dir * w / 3 } + fadeIn(tween(260, delayMillis = 60)),
        slideOutHorizontally(glide) { w -> -dir * w / 4 } + fadeOut(tween(160)),
        sizeTransform = null,
    )
}

/** Setup opening over the app rises up over it, and drops away when it's done. */
fun AnimatedContentTransitionScope<Int>.overApp(): ContentTransform {
    val opening = targetState > initialState
    val glide = tween<IntOffset>(460, easing = Motion.Glide)
    return if (opening) ContentTransform(
        androidx.compose.animation.slideInVertically(glide) { it / 3 } + fadeIn(tween(240)),
        fadeOut(tween(300), targetAlpha = 0.3f) + scaleOut(tween(460, easing = Motion.Glide), targetScale = 0.94f),
        targetContentZIndex = targetState.toFloat(), sizeTransform = null,
    ) else ContentTransform(
        fadeIn(tween(300), initialAlpha = 0.3f) + scaleIn(tween(460, easing = Motion.Glide), initialScale = 0.94f),
        androidx.compose.animation.slideOutVertically(glide) { it / 3 } + fadeOut(tween(240)),
        targetContentZIndex = targetState.toFloat(), sizeTransform = null,
    )
}
