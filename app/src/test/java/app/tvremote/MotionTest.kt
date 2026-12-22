package app.tvremote

import androidx.compose.ui.geometry.Rect
import app.tvremote.ui.PosterSpots
import app.tvremote.ui.TitleFlight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The premium motion pass: a poster's spot is found again at any TMDB size (so a title grows out of the poster tapped);
 * a title page closing with no known poster spot never starts a flight.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class MotionTest {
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
