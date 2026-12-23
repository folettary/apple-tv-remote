package app.tvremote

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.tvremote.ui.LocalRevealCapMs
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.WatchScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Discover's search bar scrolls away with the posters instead of hiding in one go: dragging up
 * in small steps, the bar gets shorter by each step and the posters move up by exactly the step
 * (no jump), and dragging back down brings it back the same way.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class SearchBarScrollTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    private fun node(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
    private fun barHeight() = (node("search-bar")?.boundsInRoot?.height ?: 0f) / compose.density.density
    private fun gridTop() = (node("section:grid")?.boundsInRoot?.top ?: Float.NaN) / compose.density.density

    /**
     * Waits for the screen to be laid out after a drag that has to change the bar's height from [before].
     * waitForIdle alone can return just too early: a picture finishing on a background thread can be the
     * one to pass on "something changed", and the new layout then reaches the screen's thread a moment
     * later. Animations have run to their end by then, so a bar that lags or pops still measures wrong.
     */
    private fun laidOut(before: Float) {
        compose.waitForIdle()
        val end = System.nanoTime() + 1_000_000_000
        while (barHeight() == before && System.nanoTime() < end) { Thread.sleep(5); compose.waitForIdle() }
    }

    @Test fun barScrollsAwayWithTheFinger() {
        compose.setContent { CompositionLocalProvider(LocalRevealCapMs provides 120_000L) { TvRemoteTheme { WatchScreen(app.hub) {} } } }
        compose.waitUntil(120_000) { compose.onAllNodesWithTag("reveal:open", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()

        val full = barHeight()
        println("BAR full height ${full}dp, grid at ${gridTop()}dp")
        assertTrue("search bar not found", full > 30f)
        val px = compose.density.density
        val step = 8f
        val problems = mutableListOf<String>()
        val heights = mutableListOf<Float>()

        compose.onRoot().performTouchInput {
            down(Offset(center.x, height * 0.75f))
            // Past touch slop first, so every step after this one scrolls.
            moveBy(Offset(0f, -24f * px))
        }
        laidOut(full)
        repeat(12) {
            val bar0 = barHeight(); val grid0 = gridTop()
            compose.onRoot().performTouchInput { moveBy(Offset(0f, -step * px)) }
            laidOut(bar0)
            val bar1 = barHeight(); val grid1 = gridTop()
            heights += bar1
            println("BAR up: bar ${"%.1f".format(bar1)}dp, grid moved ${"%.1f".format(grid0 - grid1)}dp")
            if (grid0 - grid1 > step + 2f) problems += "posters jumped ${grid0 - grid1}dp for a ${step}dp drag"
            if (bar1 > step && bar0 - bar1 < step - 2f) problems += "bar lagged behind the finger: ${bar0 - bar1}dp for a ${step}dp drag"
            if (bar0 - bar1 > step + 2f) problems += "bar dropped ${bar0 - bar1}dp at once for a ${step}dp drag"
        }
        // It went partly, not all or nothing, along the way.
        if (heights.none { it > 2f && it < full - 2f }) problems += "bar never showed part way: $heights"
        if (heights.last() > full - step) problems += "bar didn't scroll away: $heights"

        // Back down: it comes back with the finger, before the posters scroll.
        heights.clear()
        repeat(6) {
            val bar0 = barHeight()
            compose.onRoot().performTouchInput { moveBy(Offset(0f, step * px)) }
            laidOut(bar0)
            val bar1 = barHeight()
            heights += bar1
            println("BAR down: bar ${"%.1f".format(bar1)}dp")
            if (bar1 - bar0 > step + 2f) problems += "bar popped back ${bar1 - bar0}dp at once"
        }
        if (heights.last() <= heights.first()) problems += "bar didn't come back on scroll up: $heights"
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        val settled = barHeight()
        println("BAR settled at ${settled}dp of ${full}dp")
        if (settled > 1f && settled < full - 1f) problems += "bar left half shown (${settled}dp of ${full}dp)"
        assertTrue("Search bar scroll:\n" + problems.joinToString("\n"), problems.isEmpty())
    }
}
