package app.tvremote.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.overscroll
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.scrollToIndex
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/*
 * One judge for every touch on My List and Discover's pages.
 *
 * Left to themselves, the page (up/down), each poster row (sideways) and the pager (sideways) race
 * for a touch, and the innermost one to notice wins: a quick diagonal flick goes to whichever sits
 * deepest, and anything still gliding grabs the next touch whatever its direction. Here one place
 * looks at the whole movement first and decides, once per touch:
 *
 *  - Up/down: the page scrolls natively. Rows and the pager never see it.
 *  - Sideways: the page's scroll is called off (even mid-glide) and this file moves the row under
 *    the finger, or turns the page when there's no row there.
 *
 * A row keeps its swipes. Only a row already resting at its end (or start) hands a new swipe that
 * way to the pager; flicking through a row and hitting its end never turns the page.
 *
 * Turning the page asks for more than moving a row does ([judgePageSwipe], [pageAfterSwipe]): it
 * swaps everything on screen, so a tap that slid or a scroll that leaned must not do it.
 *
 * The remotes don't use this (their touchpad must see touches first): see SwipeRows.kt.
 */

internal enum class Swipe { UNDECIDED, SIDEWAYS, UP_DOWN }

/**
 * Which way a touch is going, from how far it has moved ([total]) since it landed. Clearly sideways
 * is settled at touch slop. Anything else is watched up to three times that, because a thumb's
 * sideways swipe often starts with a small hook up or down; then the longer axis wins for good.
 */
internal fun judgeSwipe(total: Offset, slop: Float): Swipe {
    val x = abs(total.x)
    val y = abs(total.y)
    val far = total.getDistance()
    return when {
        far <= slop -> Swipe.UNDECIDED
        x >= y * 1.5f -> Swipe.SIDEWAYS
        far >= slop * 3f -> if (x > y) Swipe.SIDEWAYS else Swipe.UP_DOWN
        else -> Swipe.UNDECIDED
    }
}

/**
 * [judgeSwipe] for a touch that would turn the page. It has to go 32dp and twice as far sideways as
 * up or down; right after a scroll ([scrolling]), when the next touch is most likely one too, 64dp
 * and three times as far. The page's own scroll answers up/down movement meanwhile, so waiting
 * never holds a scroll back, and once it has clearly moved the touch is a scroll for good.
 *
 * Measured in [dp] (pixels in one), not in touch slops: phones set their slop anywhere from 8 to 16dp.
 */
internal fun judgePageSwipe(total: Offset, dp: Float, scrolling: Boolean): Swipe {
    val x = abs(total.x)
    val y = abs(total.y)
    val lean = if (scrolling) 3f else 2f
    val sideways = x >= y * lean
    return when {
        total.getDistance() >= dp * 24f && x <= y -> Swipe.UP_DOWN
        y >= dp * 16f && !sideways -> Swipe.UP_DOWN
        sideways && x >= dp * (if (scrolling) 64f else 32f) -> Swipe.SIDEWAYS
        else -> Swipe.UNDECIDED
    }
}

/**
 * The page a sideways swipe lands on, from how far it went in all ([total], since it landed): a
 * flick or a quarter of the page's [width] is enough. Flicking back the other way before letting
 * go stays on [base], and so does a touch that went less than [minMove] sideways, or less than one
 * and a half times as far sideways as up or down.
 */
internal fun pageAfterSwipe(
    base: Int, total: Offset, velocity: Float, width: Int, pages: Int, minFlick: Float, minMove: Float,
): Int {
    if (abs(total.x) < minMove || abs(total.x) < abs(total.y) * 1.5f) return base
    val way = when {
        abs(velocity) >= minFlick -> -sign(velocity).toInt()
        abs(total.x) >= width * 0.25f -> -sign(total.x).toInt()
        else -> 0
    }
    if (way != -sign(total.x).toInt()) return base
    return (base + way).coerceIn(0, (pages - 1).coerceAtLeast(0))
}

/** How long after a scroll's finger lifts the next touch still counts as part of the scrolling. */
private const val SCROLLING_MS = 700L

/** How long a row must have been still at its end before a swipe there turns the page. */
private const val REST_MS = 600L

/** Something a finger drags sideways: a poster row or the pager, with the system's edge stretch. */
@OptIn(ExperimentalFoundationApi::class)
private class SideDrag(
    scope: CoroutineScope, private val state: ScrollableState, private val stretch: OverscrollEffect,
    private val settle: suspend (velocity: Velocity) -> Unit,
) {
    private val moves = Channel<Float>(Channel.UNLIMITED)
    private var velocity = Velocity.Zero
    val job: Job = scope.launch {
        state.scroll(MutatePriority.UserInput) {
            for (dx in moves) {
                stretch.applyToScroll(Offset(dx, 0f), NestedScrollSource.UserInput) { Offset(-scrollBy(-it.x), 0f) }
            }
        }
        settle(velocity)
    }
    fun by(dx: Float) { moves.trySend(dx) }
    fun release(v: Float) { velocity = Velocity(v, 0f); moves.close() }
}

/** A poster row on the page: how it glides, and whether it has come to rest. */
@OptIn(ExperimentalFoundationApi::class)
internal class SideRow(
    val state: LazyListState, private val scope: CoroutineScope,
    private val glide: FlingBehavior, private val stretch: OverscrollEffect, private val keepsAll: Boolean,
) {
    /** False from the moment it's swiped until a moment after it stops. */
    private var rested = true
    private var moving: Job? = null

    /** A row whose posters all fit doesn't swipe: the page turns from there as from anywhere. */
    val swipes get() = state.canScrollForward || state.canScrollBackward

    /** Whether a swipe this way is the row's own (see the top of this file). */
    fun keeps(forward: Boolean) = keepsAll || (if (forward) state.canScrollForward else state.canScrollBackward) || !rested

    /** A finger landed on it mid-glide: stop there, and let go of any stretch. */
    fun halt() {
        moving?.cancel()
        rested = false
        moving = scope.launch {
            stretch.applyToFling(Velocity.Zero) { state.scroll(MutatePriority.UserInput) {}; Velocity.Zero }
            rest()
        }
    }

    fun drag(): Pair<(Float) -> Unit, (Float) -> Unit> {
        moving?.cancel()
        rested = false
        val d = SideDrag(scope, state, stretch) { velocity ->
            stretch.applyToFling(velocity) { v ->
                var left = 0f
                state.scroll { left = with(glide) { performFling(-v.x) } }
                Velocity(v.x + left, 0f)
            }
            rest()
        }
        moving = d.job
        return d::by to d::release
    }

    private suspend fun rest() { delay(REST_MS); rested = true }
}

/** The sideways side of a set of swipeable pages: which row a touch is on, and turning the page. */
@OptIn(ExperimentalFoundationApi::class)
class PageSwipes internal constructor(
    private val pager: PagerState, private val scope: CoroutineScope,
    private val stretch: OverscrollEffect, private val minFlick: Float, private val minMove: Float,
) {
    /** The row under the finger, set by the row itself as the touch lands. */
    internal var touched: SideRow? = null
    /** When a finger last lifted from an up/down scroll, on the touches' own clock. */
    internal var scrolledAt = Long.MIN_VALUE / 2
    /** Where the pager is sliding to after a swipe, so a second quick swipe counts from there. */
    private var settlingTo: Int? = null

    internal val edge: Modifier get() = Modifier.overscroll(stretch)

    /** Whether a swipe this way moves [row], rather than turning the page. */
    private fun rowTakes(row: SideRow?, forward: Boolean): Boolean {
        // No page that way either: the row stretches, as it does at any end.
        val pageThere = if (forward) pager.currentPage < pager.pageCount - 1 else pager.currentPage > 0
        return row != null && row.swipes && (row.keeps(forward) || !pageThere)
    }

    internal fun judge(row: SideRow?, total: Offset, slop: Float, dp: Float, scrolling: Boolean): Swipe =
        if (rowTakes(row, forward = total.x < 0f)) judgeSwipe(total, slop) else judgePageSwipe(total, dp, scrolling)

    /**
     * Starts moving the row or the page; [total] is how far the touch has gone since it landed, or
     * null once the system has taken it away (its own back swipe, say), which turns nothing.
     */
    internal fun drag(row: SideRow?, forward: Boolean, total: () -> Offset?): Pair<(Float) -> Unit, (Float) -> Unit> {
        if (row != null && rowTakes(row, forward)) return row.drag()
        val base = settlingTo ?: if (pager.isScrollInProgress) pager.targetPage else pager.currentPage
        settlingTo = null
        val d = SideDrag(scope, pager, stretch) { velocity ->
            val target = total()?.let { pageAfterSwipe(base, it, velocity.x, pager.layoutInfo.pageSize, pager.pageCount, minFlick, minMove) } ?: base
            settlingTo = target
            try {
                stretch.applyToFling(velocity) { v -> pager.scroll { slideTo(target, -v.x) }; v }
                if (abs(pager.currentPageOffsetFraction) > 1e-4f || pager.currentPage != target) pager.scrollToPage(target)
            } finally {
                if (settlingTo == target) settlingTo = null
            }
        }
        return d::by to d::release
    }

    /** Springs to [target] carrying the finger's speed, and never past it. */
    private suspend fun ScrollScope.slideTo(target: Int, velocity: Float) {
        val size = pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing
        val distance = (target - pager.currentPage - pager.currentPageOffsetFraction) * size
        if (abs(distance) < 0.5f) return
        val toward = if (velocity * distance > 0f) velocity else 0f
        var at = 0f
        animate(0f, distance, toward, spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.5f)) { v, _ ->
            val next = if (distance > 0f) v.coerceIn(at, distance) else v.coerceIn(distance, at)
            scrollBy(next - at)
            at = next
        }
    }
}

internal val LocalPageSwipes = staticCompositionLocalOf<PageSwipes?> { null }

/** Swiping for [pager]. Provide it as [LocalPageSwipes] around the pager so its rows take part. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberPageSwipes(pager: PagerState): PageSwipes {
    val scope = rememberCoroutineScope()
    val stretch = ScrollableDefaults.overscrollEffect()
    // Half of what the stock pager asks for: what a flick needs is distance ([minMove]), not speed.
    val minFlick = with(androidx.compose.ui.platform.LocalDensity.current) { 200.dp.toPx() }
    // About a centimeter: shorter than a swipe that's meant, longer than a tap that slid.
    val minMove = with(androidx.compose.ui.platform.LocalDensity.current) { 64.dp.toPx() }
    return remember(pager, scope, stretch, minFlick, minMove) { PageSwipes(pager, scope, stretch, minFlick, minMove) }
}

/**
 * Judges every touch here and turns [swipes]' pages. Goes on the HorizontalPager itself, which must
 * have userScrollEnabled = false, and on the page titles above it, so a swipe there works too.
 */
fun Modifier.pageSwipes(swipes: PageSwipes, enabled: Boolean = true): Modifier = pointerInput(swipes, enabled) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        // Seen on the way in, before the page's own scroll, so the verdict always comes first.
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        swipes.touched = null
        awaitPointerEvent(PointerEventPass.Main) // the same touch once the rows have seen it
        val row = swipes.touched
        val slop = viewConfiguration.touchSlop
        val speed = VelocityTracker().apply { addPointerInputChange(down) }
        var move: ((Float) -> Unit)? = null
        var release: ((Float) -> Unit)? = null
        var total = Offset.Zero
        var lifted = false
        val scrolling = down.uptimeMillis - swipes.scrolledAt < SCROLLING_MS
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val calledOff = change.isConsumed // the system took the touch away
                speed.addPointerInputChange(change)
                total = change.position - down.position
                if (move == null) {
                    when (swipes.judge(row, total, slop, density, scrolling)) {
                        Swipe.UP_DOWN -> {
                            // The page's scroll has it; note when it ends.
                            swipes.scrolledAt = change.uptimeMillis
                            while (true) {
                                val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                                swipes.scrolledAt = c.uptimeMillis
                                if (!c.pressed) break
                            }
                            break
                        }
                        Swipe.SIDEWAYS -> swipes.drag(row, forward = total.x < 0f) { total.takeIf { lifted } }.let { (m, r) -> move = m; release = r }
                        Swipe.UNDECIDED -> {
                            if (!change.pressed) break
                            // A held poster opened its menu and is using the touch: leave it alone.
                            val held = change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
                            awaitPointerEvent(PointerEventPass.Main)
                            if (held && total.getDistance() <= slop && change.isConsumed) break
                            continue
                        }
                    }
                }
                val dx = change.positionChangeIgnoreConsumed().x
                event.changes.forEach { it.consume() }
                if (!change.pressed) {
                    val max = viewConfiguration.maximumFlingVelocity
                    val v = if (calledOff) 0f else speed.calculateVelocity(Velocity(max, max)).x
                    lifted = !calledOff
                    release?.invoke(if (v.isNaN()) 0f else v)
                    release = null
                    break
                }
                move?.invoke(dx)
            }
        } finally {
            release?.invoke(0f)
        }
    }
}

/**
 * Put on a LazyRow inside [pageSwipes] pages, with the row's state, and turn off the row's own
 * swiping (userScrollEnabled = false): [pageSwipes] moves it instead. [glide] is how it comes to
 * rest after a swipe, for a row that stops at set places. With [keepsAll] a swipe on the row never
 * turns the page, even when it rests at its end.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.pageRow(state: LazyListState, glide: FlingBehavior = ScrollableDefaults.flingBehavior(), keepsAll: Boolean = false): Modifier {
    val swipes = LocalPageSwipes.current ?: return this
    val scope = rememberCoroutineScope()
    val stretch = ScrollableDefaults.overscrollEffect()
    val row = remember(state, scope, glide, stretch, keepsAll) { SideRow(state, scope, glide, stretch, keepsAll) }
    return this
        // What the row's own swiping gave TalkBack.
        .semantics {
            scrollBy { x, _ -> scope.launch { state.animateScrollBy(x) }; true }
            scrollToIndex { i -> scope.launch { state.scrollToItem(i) }; true }
        }
        .pointerInput(swipes, row) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // Touching a gliding row stops it, and isn't a tap on the poster that was passing.
                if (state.isScrollInProgress) { row.halt(); down.consume() }
                awaitPointerEvent(PointerEventPass.Main)
                swipes.touched = row
            }
        }
        // While it stretches, the system redraws the row only as wide as the layer it's in. These
        // rows run past the page's margins, so in the page's layer their right edge was cut off
        // (the poster peeking in there vanished). A layer of its own is as wide as the row.
        .graphicsLayer()
        .overscroll(stretch)
}
