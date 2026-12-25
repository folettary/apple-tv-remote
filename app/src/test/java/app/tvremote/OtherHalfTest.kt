package app.tvremote

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import app.tvremote.ui.MainActivity
import app.tvremote.ui.pullLands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Getting around by the app's two halves: the posters under the Remote pull up into My List, the
 * bar goes back, the round button flips My List and Discover, and Settings (in the TV button's
 * sheet, and in front of the house on the Remote) comes back to where it was opened from.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp", application = SeededApp::class)
class OtherHalfTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    private fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun back() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** Drags the node up by [px] in small steps, then holds still for a moment unless [flick]. */
    private fun pullUp(tag: String, px: Float, flick: Boolean = false) {
        compose.onNodeWithTag(tag).performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, -px / 10)) }
            if (!flick) repeat(20) { moveBy(Offset(0f, if (it % 2 == 0) 0.5f else -0.5f)) }
            up()
        }
        compose.waitForIdle()
    }

    private fun onRemote() { assertTrue("the posters peek", shows("peek")); assertFalse("no bar on the Remote", shows("remote-bar")) }
    private fun onBrowse(other: String) {
        assertTrue("the bar shows", shows("remote-bar")); assertFalse("no posters while browsing", shows("peek"))
        compose.onNodeWithTag("round-tab").assertContentDescriptionEquals(other)
    }

    @Test fun pullingGoesThereAndBack() {
        compose.waitForIdle()
        onRemote()
        // Let go too early and it settles back.
        pullUp("peek", 70f)
        onRemote()
        pullUp("peek", 330f)
        onBrowse("Discover")
        pullUp("remote-bar", 70f)
        onBrowse("Discover")
        pullUp("remote-bar", 330f)
        onRemote()
        // A short flick is enough.
        pullUp("peek", 120f, flick = true)
        onBrowse("Discover")
        back()
        onRemote()
    }

    @Test fun tapsWorkToo() {
        compose.waitForIdle()
        compose.onNodeWithTag("peek").performClick(); compose.waitForIdle()
        onBrowse("Discover")
        compose.onNodeWithTag("round-tab").performClick(); compose.waitForIdle()
        onBrowse("My List")
        compose.onNodeWithTag("remote-bar").performClick(); compose.waitForIdle()
        onRemote()
        // The posters are always My List's, even after Discover.
        compose.onNodeWithTag("peek").performClick(); compose.waitForIdle()
        onBrowse("Discover")
    }

    @Test fun theBarStepsAsideWhileYouChooseFilters() {
        compose.waitForIdle()
        compose.onNodeWithTag("peek").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("round-tab").performClick(); compose.waitForIdle()
        onBrowse("My List")
        org.junit.Assume.assumeTrue(compose.onAllNodes(hasTestTag("filter-line")).fetchSemanticsNodes().isNotEmpty())
        fun open() { compose.onAllNodes(hasContentDescription("Sort: Trending"))[0].performClick(); compose.waitForIdle() }
        open()
        assertTrue("the way out is where the bar was", shows("see-filtered") && !shows("remote-bar") && !shows("round-tab"))
        compose.onNodeWithTag("see-filtered").performClick(); compose.waitForIdle()
        onBrowse("My List"); assertFalse(shows("see-filtered"))
        open(); back()
        onBrowse("My List")
    }

    @Test fun settingsComesBackToWhereItWasOpened() {
        compose.waitForIdle()
        compose.onNodeWithTag("peek").performClick(); compose.waitForIdle()
        openSettings()
        onBrowse("My List")
        back()
        onBrowse("Discover")
        back()
        onRemote()
        // On the Remote it's out in front of the house, a tap on the round button away with one room.
        compose.onNodeWithTag("porthole").performClick(); compose.waitForIdle()
        assertTrue("the house shows", shows("house"))
        compose.onNode(hasContentDescription("Settings") and hasClickAction()).performClick(); compose.waitForIdle()
        assertFalse("the house is gone", shows("house"))
        compose.onNode(hasContentDescription("Back") and hasClickAction()).performClick(); compose.waitForIdle()
        onRemote()
    }

    private fun openSettings() {
        // One room: a tap on the round button is the house, over the page.
        compose.onNodeWithTag("room-button").performClick(); compose.waitForIdle()
        compose.onNode(hasText("Settings") and hasClickAction()).performClick(); compose.waitForIdle()
    }

    @Test fun aPullLandsFarEnoughOrFastEnough() {
        assertEquals(listOf(false, true, true, false), listOf(pullLands(0.1f, 0f), pullLands(0.3f, 0f), pullLands(0.05f, 2f), pullLands(0.5f, -1f)))
    }
}
