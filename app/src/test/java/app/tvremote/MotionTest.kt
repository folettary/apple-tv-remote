package app.tvremote

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.tvremote.ui.AppIcons
import app.tvremote.ui.PosterSpots
import app.tvremote.ui.TabBar
import app.tvremote.ui.TabItem
import app.tvremote.ui.TitleFlight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The premium motion pass: the tab pill glides to the tab you pick and settles under its icon;
 * a poster's spot is found again at any TMDB size (so a title grows out of the poster tapped);
 * a title page closing with no known poster spot never starts a flight.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class MotionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun tabPillSettlesUnderTheChosenTab() {
        var selected by mutableIntStateOf(0)
        compose.setContent {
            TabBar(
                listOf(
                    TabItem("Remote", AppIcons.SettingsRemote, 0),
                    TabItem("Discover", AppIcons.Movie, 1),
                    TabItem("My List", AppIcons.VideoLibrary, 4),
                    TabItem("Settings", AppIcons.Settings, 3),
                ),
                selected = selected,
            ) { selected = it }
        }
        compose.waitForIdle()
        fun pillLeft() = compose.onNodeWithTag("tab-pill", useUnmergedTree = true).getUnclippedBoundsInRoot().left
        fun iconLeft(i: Int) = compose.onNodeWithTag("tab-icon-$i", useUnmergedTree = true).getUnclippedBoundsInRoot().left
        assertEquals(iconLeft(0).value, pillLeft().value, 1f)
        compose.onNodeWithText("My List").performClick()
        compose.waitForIdle()
        assertEquals(4, selected)
        assertEquals(iconLeft(4).value, pillLeft().value, 1f)
        // Half way there, it's between the tabs (it glides, it doesn't jump).
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Remote").performClick()
        compose.mainClock.advanceTimeBy(64)
        val mid = pillLeft().value
        assertTrue("pill at $mid should be between ${iconLeft(0).value} and ${iconLeft(4).value}", mid > iconLeft(0).value + 1f && mid < iconLeft(4).value - 1f)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(iconLeft(0).value, pillLeft().value, 1f)
    }

    @Test fun posterSpotsMatchAnySizeOfTheSameArt() {
        val r = Rect(10f, 20f, 110f, 170f)
        PosterSpots.put("https://image.tmdb.org/t/p/w342/abc.jpg", r)
        assertEquals(r, PosterSpots.get("https://image.tmdb.org/t/p/w500/abc.jpg"))
        assertEquals(r, PosterSpots.get("https://image.tmdb.org/t/p/original/abc.jpg"))
        assertNull(PosterSpots.get("https://image.tmdb.org/t/p/w500/other.jpg"))
        assertNull(PosterSpots.get(null))
    }

    @Test fun titleFlightOnlyWithAKnownSpot() {
        PosterSpots.put("https://image.tmdb.org/t/p/w342/fly.jpg", Rect(0f, 0f, 100f, 150f))
        TitleFlight.open("https://image.tmdb.org/t/p/w500/fly.jpg", androidx.compose.ui.geometry.Size(1000f, 2000f))
        assertNotNull(TitleFlight.current.value)
        assertEquals(0.05f, TitleFlight.origin.pivotFractionX, 0.001f)
        TitleFlight.open("https://image.tmdb.org/t/p/w500/never-seen.jpg", androidx.compose.ui.geometry.Size(1000f, 2000f))
        assertNull(TitleFlight.current.value)
        // Closing with no page poster on screen (scrolled away): nothing flies.
        TitleFlight.target.value = null
        TitleFlight.close("https://image.tmdb.org/t/p/w342/fly.jpg")
        assertNull(TitleFlight.current.value)
    }
}
