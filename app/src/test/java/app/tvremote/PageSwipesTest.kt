package app.tvremote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.tvremote.ui.LocalPageSwipes
import app.tvremote.ui.pageRow
import app.tvremote.ui.pageSwipes
import app.tvremote.ui.rememberPageSwipes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * My List's touches: pages of poster rows in an up/down list, inside a pager. Every touch goes one
 * way only, the way the finger went, whatever was still gliding and however few samples it had.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class PageSwipesTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private lateinit var pager: PagerState
    private lateinit var row: LazyListState
    private lateinit var list: LazyListState
    private var taps = 0

    private fun show(start: Int = 1, keepsAll: Boolean = false) {
        compose.setContent {
            pager = rememberPagerState(initialPage = start, pageCount = { 3 })
            val swipes = rememberPageSwipes(pager)
            // Phones notice a drag after 8dp; Robolectric only after 16, which hides what a light touch does.
            val stock = LocalViewConfiguration.current
            val phone = remember(stock) { object : ViewConfiguration by stock { override val touchSlop = 8f * compose.density.density } }
            CompositionLocalProvider(LocalPageSwipes provides swipes, LocalViewConfiguration provides phone) {
                HorizontalPager(
                    pager, Modifier.pageSwipes(swipes).then(swipes.edge).fillMaxSize().testTag("pages"),
                    userScrollEnabled = false,
                ) { page ->
                    val body = @androidx.compose.runtime.Composable {
                        val l = rememberLazyListState(); val r = rememberLazyListState()
                        if (page == start) { list = l; row = r }
                        LazyColumn(Modifier.fillMaxSize(), state = l) {
                            item { Box(Modifier.fillMaxWidth().height(80.dp).testTag("header$page")) }
                            item {
                                LazyRow(
                                    Modifier.fillMaxWidth().height(200.dp).pageRow(r, keepsAll = keepsAll).testTag("row$page"),
                                    state = r, userScrollEnabled = false,
                                ) { items(12) { Box(Modifier.width(110.dp).height(200.dp).clickable { taps++ }) } }
                            }
                            items(30) { Box(Modifier.fillMaxWidth().height(200.dp)) }
                        }
                    }
                    Box { body() }
                }
            }
        }
        compose.waitForIdle()
    }

    /** A swipe of [steps] equal moves [ms] apart, in dp. */
    private fun swipe(tag: String, dx: Float, dy: Float, steps: Int = 10, ms: Long = 16, from: Offset? = null, wait: Boolean = true) {
        val px = compose.density.density
        compose.onNodeWithTag(tag).performTouchInput {
            down(from ?: center)
            repeat(steps) { moveBy(Offset(dx * px / steps, dy * px / steps), ms) }
            up()
        }
        if (wait) compose.waitForIdle()
    }
    private fun rowAt() = row.firstVisibleItemIndex * 10_000 + row.firstVisibleItemScrollOffset
    private fun listAt() = list.firstVisibleItemIndex * 10_000 + list.firstVisibleItemScrollOffset
    private fun settledOn(page: Int, why: String) {
        assertEquals(why, page, pager.currentPage)
        assertEquals("$why: stopped part way", 0f, pager.currentPageOffsetFraction, 0.001f)
    }

    @Test fun fastUpDownFlickOnARowScrollsThePage() {
        show()
        swipe("row1", dx = -70f, dy = -160f, steps = 3, ms = 8)
        assertEquals("the row took an up/down flick", 0, rowAt())
        assertTrue("the page didn't scroll", listAt() > 0)
        settledOn(1, "page turned")
    }

    @Test fun fastSidewaysFlickWithSomeDriftTurnsThePage() {
        show()
        swipe("header1", dx = -160f, dy = -70f, steps = 3, ms = 8)
        settledOn(2, "the flick didn't turn the page")
        assertEquals("the page scrolled instead", 0, listAt())
    }

    @Test fun sidewaysSwipeWhileThePageStillGlides() {
        show()
        compose.mainClock.autoAdvance = false
        swipe("pages", 0f, -200f, steps = 5, ms = 8, wait = false)
        compose.mainClock.advanceTimeBy(100)
        assertTrue("the page isn't gliding", list.isScrollInProgress)
        swipe("pages", -150f, -20f, steps = 6, wait = false)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        settledOn(2, "a gliding page swallowed the swipe")
    }

    @Test fun upDownSwipeWhileTheRowStillGlides() {
        show()
        compose.mainClock.autoAdvance = false
        swipe("row1", -120f, 0f, steps = 5, ms = 8, wait = false)
        compose.mainClock.advanceTimeBy(60)
        assertTrue("the row isn't gliding", row.isScrollInProgress)
        swipe("row1", -20f, -150f, steps = 6, wait = false)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue("a gliding row swallowed the scroll", listAt() > 0)
    }

    @Test fun thumbHookThenSidewaysTurnsThePage() {
        show()
        val px = compose.density.density
        compose.onNodeWithTag("header1").performTouchInput {
            down(center)
            moveBy(Offset(-2f * px, -9f * px)); repeat(10) { moveBy(Offset(-14f * px, -1f * px)) }
            up()
        }
        compose.waitForIdle()
        settledOn(2, "a hook at the start lost the swipe")
    }

    @Test fun slowShortSwipeTurnsThePage() {
        show()
        // A quarter of the page, then a pause before letting go, so there's no flick to help.
        val px = compose.density.density
        compose.onNodeWithTag("header1").performTouchInput {
            down(center)
            repeat(12) { moveBy(Offset(-9f * px, 0f)) }
            advanceEventTime(300); move(); up()
        }
        compose.waitForIdle()
        settledOn(2, "a quarter-page swipe fell back")
    }

    @Test fun swipeBackBeforeLettingGoStays() {
        show()
        val px = compose.density.density
        compose.onNodeWithTag("header1").performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(-15f * px, 0f)) }
            repeat(3) { moveBy(Offset(15f * px, 0f)) }
            up()
        }
        compose.waitForIdle()
        settledOn(1, "a swipe taken back still turned the page")
    }

    @Test fun twoQuickSwipesTurnTwoPages() {
        show(start = 0)
        compose.mainClock.autoAdvance = false
        swipe("pages", -120f, 0f, steps = 5, ms = 8, from = Offset(400f, 60f), wait = false)
        compose.mainClock.advanceTimeBy(48)
        swipe("pages", -120f, 0f, steps = 5, ms = 8, from = Offset(400f, 60f), wait = false)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        settledOn(2, "the second swipe was lost")
    }

    @Test fun flickingThroughARowNeverTurnsThePage() {
        show()
        compose.mainClock.autoAdvance = false
        repeat(10) {
            swipe("row1", -250f, 10f, steps = 5, wait = false)
            // On to the next flick as soon as the row stops.
            var ms = 0
            while (row.isScrollInProgress && ms < 5_000) { compose.mainClock.advanceTimeBy(32); ms += 32 }
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue("the row didn't reach its end", !row.canScrollForward)
        settledOn(1, "flicking to the row's end turned the page")
    }

    @Test fun rowRestingAtItsEndHandsTheSwipeToThePage() {
        show()
        // At its start, a swipe back goes to the page before; a swipe on goes through the row.
        swipe("row1", -150f, 0f)
        settledOn(1, "a swipe through the row turned the page")
        assertTrue("the row didn't move", rowAt() > 0)
        compose.runOnIdle { row.requestScrollToItem(0) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        swipe("row1", 150f, 0f)
        settledOn(0, "a swipe back from a row at its start did nothing")
    }

    @Test fun touchingAGlidingRowStopsItWithoutATap() {
        show()
        compose.mainClock.autoAdvance = false
        swipe("row1", -120f, 0f, steps = 5, ms = 8, wait = false)
        compose.mainClock.advanceTimeBy(60)
        compose.onNodeWithTag("row1").performTouchInput { down(center); advanceEventTime(40); up() }
        compose.mainClock.advanceTimeBy(64)
        assertTrue("the row kept gliding", !row.isScrollInProgress)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("stopping the row opened a poster", 0, taps)
        compose.onNodeWithTag("row1").performTouchInput { down(center); advanceEventTime(40); up() }
        compose.waitForIdle()
        assertEquals("a tap on a still row was lost", 1, taps)
    }

    /** A touch that moves through [points] (dp from where it landed), [ms] apart, then lifts. */
    private fun trace(vararg points: Pair<Float, Float>, tag: String = "pages", ms: Long = 16) {
        val px = compose.density.density
        compose.onNodeWithTag(tag).performTouchInput {
            val at = Offset(width / 2f, height * 0.6f)
            down(at)
            points.forEach { (x, y) -> moveTo(at + Offset(x * px, y * px), ms) }
            up()
        }
        compose.waitForIdle()
    }

    @Test fun smudgedTapStaysOnThePage() {
        show()
        trace(-5f to 1f, -11f to 2f, -16f to 2f)
        settledOn(1, "a tap that slid a little turned the page")
    }

    @Test fun shortSidewaysTwitchStaysOnThePage() {
        show()
        trace(-12f to 2f, -24f to 4f, -34f to 5f)
        settledOn(1, "a twitch turned the page")
    }

    @Test fun scrollThatStartsSidewaysScrollsThePage() {
        show()
        // A thumb pivots: the first bit of an upward scroll goes mostly sideways.
        trace(-9f to -4f, -15f to -13f, -21f to -34f, -26f to -70f, -29f to -110f, -31f to -150f)
        settledOn(1, "a curved scroll turned the page")
        assertTrue("a curved scroll didn't scroll", listAt() > 0)
    }

    @Test fun leaningScrollScrollsThePage() {
        show()
        trace(-12f to -11f, -30f to -27f, -55f to -50f, -85f to -80f)
        settledOn(1, "a leaning scroll turned the page")
        assertTrue("a leaning scroll didn't scroll", listAt() > 0)
    }

    @Test fun swipeThatEndsUpAsAScrollStaysOnThePage() {
        show()
        trace(-14f to -2f, -30f to -5f, -42f to -30f, -50f to -80f, -55f to -140f)
        settledOn(1, "a touch that went mostly up turned the page")
    }

    @Test fun leaningSwipeStillTurnsThePage() {
        show()
        trace(-15f to -6f, -40f to -16f, -80f to -35f, -120f to -55f)
        settledOn(2, "a sideways swipe at a slant was lost")
    }

    @Test fun shortClearFlickStillTurnsThePage() {
        show()
        trace(-20f to -1f, -45f to -3f, -75f to -5f)
        settledOn(2, "a short clear flick was lost")
    }

    @Test fun thumbArcScrollStaysOnThePage() {
        show()
        // A thumb swings around its base: off to the side first, then up.
        trace(-14f to -5f, -30f to -13f, -45f to -25f, -57f to -40f, -64f to -56f)
        settledOn(1, "a thumb's arc turned the page")
        assertTrue("a thumb's arc didn't scroll", listAt() > 0)
    }

    @Test fun shortFlickStaysOnThePage() {
        show()
        trace(-18f to -3f, -38f to -6f, -56f to -9f)
        settledOn(1, "a short flick turned the page")
    }

    @Test fun slantedTouchInTheMiddleOfScrollingStaysOnThePage() {
        show()
        // Flick after flick down the list; one of them comes out slanted.
        compose.mainClock.autoAdvance = false
        swipe("pages", -10f, -200f, steps = 6, ms = 8, wait = false)
        compose.mainClock.advanceTimeBy(200)
        swipe("pages", -110f, -45f, steps = 6, ms = 12, wait = false)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        settledOn(1, "a slanted touch while scrolling turned the page")
    }

    @Test fun touchTheSystemTakesAwayStaysOnThePage() {
        show()
        val px = compose.density.density
        compose.onNodeWithTag("header1").performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(-15f * px, 0f)) }
            cancel()
        }
        compose.waitForIdle()
        settledOn(1, "a touch the system took away turned the page")
    }

    @Test fun rowThatKeepsAllNeverTurnsThePage() {
        show(keepsAll = true)
        compose.runOnIdle { row.requestScrollToItem(11) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertTrue("the row isn't at its end", !row.canScrollForward)
        swipe("row1", -200f, 0f)
        settledOn(1, "a swipe on the row's end turned the page")
    }
}
