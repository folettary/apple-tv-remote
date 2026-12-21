package app.tvremote.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.delay

/*
 * The small moves shared by many screens: sheets and pop-ups that leave instead of vanishing
 * (Leaving), one highlight that glides between choices (GlideRow), posters that reshuffle when a
 * list changes (Shuffle), things that arrive or fold away, and icons that change shape.
 */

// ------------------------------------------------------------------ sheets and pop-ups leave

/** Tells the sheet or pop-up inside [Leaving] that it was answered, and hears when it's gone. */
class LeavingState internal constructor(val leaving: Boolean, private val gone: () -> Unit) {
    fun done() { if (leaving) gone() }
}

val LocalLeaving = staticCompositionLocalOf<LeavingState?> { null }

/**
 * Shows a sheet or pop-up while [value] isn't null, and keeps it a moment longer once it is: it
 * was answered, so it slides or fades away (AppSheet, AppDialog and ActionSheet do that by
 * themselves in here) instead of blinking out. The answer itself runs at once.
 */
@Composable
fun <T : Any> Leaving(value: T?, content: @Composable (T) -> Unit) {
    val kept = remember { mutableStateOf<T?>(null) }
    if (value != null && kept.value != value) kept.value = value
    val shown = value ?: kept.value ?: return
    val leaving = value == null
    val state = remember(leaving) { LeavingState(leaving) { kept.value = null } }
    CompositionLocalProvider(LocalLeaving provides state) { content(shown) }
}

@Composable
fun Leaving(open: Boolean, content: @Composable () -> Unit) = Leaving(if (open) Unit else null) { _: Unit -> content() }

/** On its way out: a second tap must not answer again. */
fun Modifier.deafWhile(leaving: Boolean): Modifier = if (!leaving) this else this.pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
}

// ------------------------------------------------------------------ one highlight that glides

/** The choices of a [GlideRow]: where each one is, and which is picked. */
class GlideState internal constructor() {
    internal var root: LayoutCoordinates? = null
    internal val spots = mutableStateMapOf<Any, Rect>()
    internal var picked by mutableStateOf<Any?>(null)
}

/** Set inside a [GlideRow]: its chips leave their background to it. */
val LocalGlide = staticCompositionLocalOf<GlideState?> { null }

/** Paints every choice's background and, over them, one highlight that slides to the picked one. */
@Composable
fun Modifier.glideGround(state: GlideState, on: Color, off: Color, radius: Dp): Modifier {
    val box = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    val last = remember { arrayOfNulls<Any>(1) }
    val key = state.picked
    val target = key?.let { state.spots[it] }
    LaunchedEffect(key, target) {
        target ?: return@LaunchedEffect
        // The first one, or the same one moved by the layout: no travelling.
        if (last[0] == null || last[0] == key) box.snapTo(target)
        else { last[0] = key; box.animateTo(target, spring(dampingRatio = 0.78f, stiffness = 420f)) }
        last[0] = key
    }
    val shown by animateFloatAsState(if (target != null) 1f else 0f, tween(180), label = "glideShown")
    return this.onGloballyPositioned { state.root = it }.drawBehind {
        val r = CornerRadius(radius.toPx(), radius.toPx())
        if (off.alpha > 0f) state.spots.values.forEach { s ->
            val c = CornerRadius(minOf(r.x, s.height / 2f), minOf(r.y, s.height / 2f))
            drawRoundRect(off, s.topLeft, s.size, c)
        }
        val b = if (last[0] == null && target != null) target else box.value
        if (!b.isEmpty) drawRoundRect(on.copy(alpha = on.alpha * shown), b.topLeft, b.size, CornerRadius(minOf(r.x, b.height / 2f), minOf(r.y, b.height / 2f)))
    }
}

/** One choice inside a [glideGround]. */
fun Modifier.glideItem(state: GlideState, key: Any, on: Boolean): Modifier = composed {
    if (on) androidx.compose.runtime.SideEffect { state.picked = key }
    DisposableEffect(key) { onDispose { state.spots.remove(key); if (state.picked == key) state.picked = null } }
    // Nothing picked any more (an input that's no longer known).
    LaunchedEffect(on) { if (!on && state.picked == key) state.picked = null }
    onGloballyPositioned { c ->
        val root = state.root ?: return@onGloballyPositioned
        if (!root.isAttached || !c.isAttached) return@onGloballyPositioned
        val at = root.localPositionOf(c, Offset.Zero)
        val r = Rect(at, androidx.compose.ui.geometry.Size(c.size.width.toFloat(), c.size.height.toFloat()))
        if (state.spots[key] != r) state.spots[key] = r
    }
}

/** A row of [AppChip]s with one white highlight that slides from the old choice to the new. */
@Composable
fun GlideRow(modifier: Modifier = Modifier, gap: Dp = 8.dp, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val state = remember { GlideState() }
    CompositionLocalProvider(LocalGlide provides state) {
        Row(
            modifier.glideGround(state, on = Palette.Text, off = Palette.SurfaceHigh, radius = 100.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically, content = content,
        )
    }
}

// ------------------------------------------------------------------ posters reshuffle

/**
 * A grid that changed (a filter, a title hidden): posters in both the old and the new list glide
 * to their new places, and the rest grow in one after another. [listChanged] says so before the
 * grid is drawn; more loaded at the end isn't a change.
 */
class Shuffle {
    private class Spot(val rect: Rect)

    private val now = HashMap<String, Spot>()
    private var before: Map<String, Rect> = emptyMap()
    private var ids: List<String>? = null
    private var at = 0L
    private var gen by mutableIntStateOf(0)

    /** Goes up when the list is new or longer, but not when it's reshuffled (that has its own motion). */
    var stage = 0
        private set

    fun listChanged(next: List<String>?) {
        val old = ids
        if (next == old) return
        ids = next
        if (old == null || next == null || (next.size >= old.size && next.subList(0, old.size) == old)) { stage++; return }
        before = now.mapValues { it.value.rect }
        at = SystemClock.uptimeMillis()
        gen++
    }

    @Composable
    fun tile(id: String, order: Int): Modifier {
        val g = gen
        // Only what's on screen as the list changes moves; a poster scrolled to later just shows.
        val t = remember(g, id) { Animatable(if (g > 0 && SystemClock.uptimeMillis() - at < 400) 0f else 1f) }
        val from = remember(g, id) { before[id] }
        val mine = remember(id) { arrayOfNulls<Spot>(1) }
        var place by remember(id) { mutableStateOf<Offset?>(null) }
        LaunchedEffect(t) {
            if (t.value >= 1f) return@LaunchedEffect
            if (from == null) delay(order.coerceIn(0, 11) * 24L)
            t.animateTo(1f, tween(if (from != null) 440 else 320, easing = Motion.Glide))
        }
        DisposableEffect(id) { onDispose { if (now[id] === mine[0]) now.remove(id) } }
        return Modifier.onGloballyPositioned { c ->
            place = c.positionInWindow()
            Spot(c.wholeInWindow()).let { mine[0] = it; now[id] = it }
        }.graphicsLayer {
            val p = t.value
            if (p >= 1f) return@graphicsLayer
            val a = place
            if (from != null && a != null) {
                translationX = (from.left - a.x) * (1f - p)
                translationY = (from.top - a.y) * (1f - p)
            } else {
                alpha = p
                scaleX = lerp(0.86f, 1f, p); scaleY = scaleX
            }
        }
    }
}

// ------------------------------------------------------------------ arriving, unfolding, popping

/** Drops down into place, pushing what's under it, and folds back up. */
val UnfoldIn: EnterTransition = expandVertically(tween(360, easing = Motion.Glide), expandFrom = Alignment.Top) + fadeIn(tween(240, delayMillis = 70))
val FoldOut: ExitTransition = shrinkVertically(tween(300, easing = Motion.Glide), shrinkTowards = Alignment.Top) + fadeOut(tween(160))

/** Rises into place when it first shows, a beat after the ones before it ([order]). */
fun Modifier.arrives(order: Int = 0): Modifier = composed {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (order > 0) delay(order.coerceAtMost(12) * 45L)
        p.animateTo(1f, tween(380, easing = Motion.Glide))
    }
    graphicsLayer {
        val v = p.value
        alpha = v
        translationY = (1f - v) * 18.dp.toPx()
        scaleX = lerp(0.96f, 1f, v); scaleY = scaleX
    }
}

private class Popped<T>(var item: T, val state: MutableTransitionState<Boolean>)

/**
 * Chips that come and go inside a row: a new one grows in and one taken off shrinks away, so the
 * row closes up instead of jumping. [content] must keep its own space around it.
 */
@Composable
fun <T : Any> Popping(items: List<T>, content: @Composable (T) -> Unit) {
    val known = remember { LinkedHashMap<T, Popped<T>>() }
    val first = remember { booleanArrayOf(true) }
    items.forEach { i -> known.getOrPut(i) { Popped(i, MutableTransitionState(first[0])) }.apply { item = i } }
    first[0] = false
    known.values.removeAll { it.item !in items && it.state.isIdle && !it.state.currentState }
    known.values.toList().forEach { k ->
        key(k.item) {
            k.state.targetState = k.item in items
            AnimatedVisibility(
                visibleState = k.state,
                enter = expandHorizontally(tween(300, easing = Motion.Glide)) + scaleIn(Motion.bouncy(), initialScale = 0.6f) + fadeIn(tween(160)),
                exit = shrinkHorizontally(tween(260, easing = Motion.Glide)) + scaleOut(tween(180), targetScale = 0.6f) + fadeOut(tween(140)),
            ) { content(k.item) }
        }
    }
}

/** A small mark that changes (a check to a cross): the old one shrinks away and the new one pops in. */
@Composable
fun <T> PopSwap(value: T, content: @Composable (T) -> Unit) {
    AnimatedContent(
        value,
        transitionSpec = {
            (scaleIn(Motion.pop(), initialScale = 0.3f) + fadeIn(tween(120))) togetherWith (scaleOut(tween(130), targetScale = 0.3f) + fadeOut(tween(110)))
        },
        contentAlignment = Alignment.Center, label = "popSwap",
    ) { content(it) }
}

// ------------------------------------------------------------------ icons that change shape

/** Pause's two bars and Play's triangle, one turning into the other. */
@Composable
fun PlayPauseGlyph(paused: Boolean, size: Dp, tint: Color, modifier: Modifier = Modifier) {
    val p by animateFloatAsState(if (paused) 1f else 0f, spring(dampingRatio = 0.75f, stiffness = 420f), label = "playPause")
    Canvas(modifier.size(size)) {
        val k = this.size.minDimension / 24f
        fun half(bar: List<Offset>, tri: List<Offset>) = Path().apply {
            bar.indices.forEach { i ->
                val x = lerp(bar[i].x, tri[i].x, p) * k
                val y = lerp(bar[i].y, tri[i].y, p) * k
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        // The triangle is cut down the middle: each half is one of the bars.
        val left = half(
            listOf(Offset(6f, 4f), Offset(9f, 4f), Offset(9f, 20f), Offset(6f, 20f)),
            listOf(Offset(6f, 4f), Offset(13.2f, 8.2f), Offset(13.2f, 15.8f), Offset(6f, 20f)),
        )
        val right = half(
            listOf(Offset(15f, 4f), Offset(18f, 4f), Offset(18f, 20f), Offset(15f, 20f)),
            listOf(Offset(12.8f, 8f), Offset(19.7f, 12f), Offset(19.7f, 12f), Offset(12.8f, 16f)),
        )
        val round = Stroke(1.9f * k, cap = StrokeCap.Round, join = StrokeJoin.Round)
        listOf(left, right).forEach { drawPath(it, tint, style = Fill); drawPath(it, tint, style = round) }
    }
}

private val Speaker by lazy { PathParser().parsePathString("M11 4.702a.705.705 0 0 0-1.203-.498L6.413 7.587A1.4 1.4 0 0 1 5.416 8H3a1 1 0 0 0-1 1v6a1 1 0 0 0 1 1h2.416a1.4 1.4 0 0 1 .997.413l3.383 3.384A.705.705 0 0 0 11 19.298z").toPath() }
private val WaveNear by lazy { PathParser().parsePathString("M16 9a5 5 0 0 1 0 6").toPath() }
private val WaveFar by lazy { PathParser().parsePathString("M19.364 18.364a9 9 0 0 0 0-12.728").toPath() }

/** The speaker: muting pulls its waves in and draws a red cross; unmuting sends them out again. */
@Composable
fun MuteGlyph(muted: Boolean, modifier: Modifier = Modifier) {
    val m by animateFloatAsState(if (muted) 1f else 0f, tween(360, easing = Motion.Glide), label = "mute")
    val tint by animateColorAsState(if (muted) Palette.Red else Palette.Text, tween(240), label = "muteTint")
    Canvas(modifier.size(24.dp)) {
        val k = size.minDimension / 24f
        val line = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(k, k, Offset.Zero) {
            drawPath(Speaker, tint, style = line)
            fun wave(path: Path, from: Float, to: Float) {
                val out = 1f - ((m - from) / (to - from)).coerceIn(0f, 1f)
                if (out > 0f) translate(left = -5f * (1f - out)) { drawPath(path, tint.copy(alpha = out), style = line) }
            }
            wave(WaveFar, 0f, 0.4f)
            wave(WaveNear, 0.12f, 0.55f)
            fun stroke(a: Offset, b: Offset, from: Float, to: Float) {
                val d = ((m - from) / (to - from)).coerceIn(0f, 1f)
                if (d > 0f) drawLine(tint, a, a + (b - a) * d, 1.9f, StrokeCap.Round)
            }
            stroke(Offset(16.5f, 9.5f), Offset(21.5f, 14.5f), 0.45f, 0.8f)
            stroke(Offset(21.5f, 9.5f), Offset(16.5f, 14.5f), 0.62f, 1f)
        }
    }
}
