package app.tvremote.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs

/*
 * Sideways rows inside the remotes' swipeable pages, where the touchpad must see touches first
 * (My List and Discover use PageSwipes.kt). Two rules keep a row's swipe from turning the page:
 *
 *  1. A row keeps every sideways swipe that starts on it ([keepsSideSwipes]). At either end of
 *     the row the swipe just stops there; it never spills over into the next page, and neither
 *     does a fling that runs out of row. Swipes that start off the rows (headers, gaps, the
 *     grids, the edges) still turn the page as before.
 *  2. Direction lock ([DirectionLockedPage]): a drag that starts out mostly up or down is a
 *     scroll for its whole length, so drifting sideways mid-scroll never turns the page.
 *
 * Page swipes are not made any firmer: a deliberate sideways swipe off the rows turns the page
 * exactly as before.
 */

/** Eats whatever sideways scroll or fling the row couldn't use, so none of it reaches the pager. */
private class KeepSideSwipes(private val row: ScrollableState) : NestedScrollConnection {
    // A row whose items all fit on screen doesn't swipe, so it doesn't count as a row: the page
    // turns from there as from anywhere else.
    private val swipes get() = row.canScrollForward || row.canScrollBackward
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        if (swipes) Offset(available.x, 0f) else Offset.Zero
    override suspend fun onPostFling(consumed: Velocity, available: Velocity) =
        if (swipes) Velocity(available.x, 0f) else Velocity.Zero
}

/**
 * Put on a sideways row ([androidx.compose.foundation.lazy.LazyRow] or a horizontalScroll Row),
 * before its scroll modifier, with the row's own scroll state: a swipe that starts on the row
 * only ever scrolls the row.
 */
fun Modifier.keepsSideSwipes(row: ScrollableState): Modifier = nestedScroll(KeepSideSwipes(row))

/**
 * Wrap each page of a HorizontalPager in this (inside the pager's page lambda). Once a touch has
 * moved past touch slop, if it went more up/down than sideways, every move after that which
 * nothing on the page used is marked used before the pager sees it, so the pager sits that whole
 * gesture out, however far the finger drifts sideways. Lists that scroll up and down, swipe rows,
 * the touchpad and the seek bar all see the touch first and work as before.
 */
@Composable
fun DirectionLockedPage(content: @Composable () -> Unit) {
    Box(Modifier.verticalDragLock(), propagateMinConstraints = true) { content() }
}

private fun Modifier.verticalDragLock(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val slop = viewConfiguration.touchSlop
        var total = Offset.Zero
        var decided = false
        var vertical = false
        while (true) {
            // The main pass reaches this page's own content first and the pager after this.
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!decided) {
                total += change.positionChangeIgnoreConsumed()
                // Decided the moment it passes slop by distance, which is no later than the
                // pager could take it (it needs slop along the sideways axis alone).
                if (total.getDistance() > slop) { decided = true; vertical = abs(total.y) > abs(total.x) }
            }
            if (vertical) event.changes.forEach { if (!it.isConsumed && it.positionChange() != Offset.Zero) it.consume() }
            if (!change.pressed) break
        }
    }
}
