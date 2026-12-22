package app.tvremote

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import app.tvremote.ui.keepsSideSwipes
import app.tvremote.ui.DirectionLockedPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Swipe rows inside swipeable pages (My List, Discover, the remotes): a sideways swipe that
 * starts on a row only scrolls the row, even past its end, and never turns the page; a swipe
 * off the rows still turns the page; a drag that starts out up/down never turns the page,
 * however far it drifts sideways after.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class SwipeRowsTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private lateinit var pager: PagerState
    private lateinit var row: LazyListState

    @Before fun setUp() {
        compose.setContent {
            pager = rememberPagerState(pageCount = { 3 })
            HorizontalPager(pager, Modifier.fillMaxSize()) { page -> DirectionLockedPage {
                // A plain column, so nothing up/down claims a drag: only the lock can stop a turn.
                if (page == 0) Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().height(80.dp).testTag("header"))
                    row = rememberLazyListState()
                    LazyRow(Modifier.fillMaxWidth().height(160.dp).keepsSideSwipes(row).testTag("row"), state = row) {
                        items(12) { Box(Modifier.width(110.dp).height(160.dp)) }
                    }
                    // A plain area that doesn't scroll sideways (like a grid or the remote's buttons).
                    Box(Modifier.fillMaxWidth().height(500.dp).testTag("plain"))
                } else Box(Modifier.fillMaxSize())
            } }
        }
        compose.waitForIdle()
    }

    @Test fun rowSwipesNeverTurnThePage() {
        // Swipe the row over and over, well past its end, with quick flicks too.
        repeat(8) {
            compose.onNodeWithTag("row").performTouchInput { swipeLeft(startX = right - 10f, endX = left + 10f, durationMillis = 80) }
            compose.waitForIdle()
        }
        assertTrue("row didn't reach its end", !row.canScrollForward)
        assertEquals("page turned from a row swipe", 0, pager.currentPage)
        assertEquals("page moved part way", 0f, pager.currentPageOffsetFraction, 0.001f)
    }

    @Test fun swipeOffTheRowsStillTurnsThePage() {
        compose.onNodeWithTag("header").performTouchInput { swipeLeft(durationMillis = 200) }
        compose.waitForIdle()
        assertEquals("swipe on a header didn't turn the page", 1, pager.currentPage)
    }

    @Test fun mostlyVerticalDragNeverTurnsThePage() {
        val px = compose.density.density
        compose.onNodeWithTag("plain").performTouchInput {
            down(center)
            // Starts out up (and a little sideways), past touch slop...
            repeat(6) { moveBy(Offset(-2f * px, -6f * px)) }
            // ...then drifts far sideways, as a thumb does.
            repeat(20) { moveBy(Offset(-12f * px, -1f * px)) }
            up()
        }
        compose.waitForIdle()
        assertEquals("a vertical drag turned the page", 0, pager.currentPage)
        assertEquals("page moved part way", 0f, pager.currentPageOffsetFraction, 0.001f)
    }
}
