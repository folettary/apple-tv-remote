package app.tvremote

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.NowPlayingName
import app.tvremote.devices.keepSavedName
import app.tvremote.ui.PadApp
import app.tvremote.ui.PadNowPlaying
import app.tvremote.ui.PadState
import app.tvremote.ui.padAppName
import app.tvremote.ui.TvRemoteTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Now Playing's art is the whole touchpad (build 414's design). Ryan, Dec 20 (build 446): after
 * updating mid-movie, HBO Max on the Apple TV showed a small square of the art and "Playing",
 * because HBO Max names the movie only when it starts and the restarted app had forgotten it.
 * The Apple TV's picture must fill the pad with or without a name, and the name must survive a
 * restart. A Roku's channel icon stays a logo.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = StartingPadApp::class)
class PadArtTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private fun png(w: Int, h: Int): ByteArray {
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bmp).drawColor(android.graphics.Color.rgb(180, 120, 60))
        return java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** A 300 x 450 thumbnail, as HBO Max sends mid-movie. */
    private val picture: ByteArray by lazy { png(300, 450) }
    /** A full-size picture. */
    private val bigPicture: ByteArray by lazy { png(1280, 720) }

    private fun appleTv(title: String?, art: ByteArray = picture) = DeviceHub.NowPlaying(
        device = "Apple TV", paused = false, app = "HBO Max", positionMs = 3_904_000, durationMs = 6_457_000,
        title = title, artwork = art, canSeek = true, contentArt = true,
    )

    private fun posters() = compose.onAllNodesWithTag("pad-poster", useUnmergedTree = true).fetchSemanticsNodes().size

    private fun show(n: DeviceHub.NowPlaying) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TvRemoteTheme { Box(Modifier.size(411.dp, 408.dp).testTag("pad")) { PadNowPlaying(n, touch = 0f) } }
        }
        compose.mainClock.advanceTimeBy(1000)
    }

    private fun sizeOf(tag: String): Pair<Float, Float> {
        val s = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().size
        return s.width / compose.density.density to s.height / compose.density.density
    }

    private fun assertArtFillsPad() {
        val (pw, ph) = sizeOf("pad")
        val (aw, ah) = sizeOf("pad-art")
        println("PADART pad=${pw}x$ph art=${aw}x$ah")
        assertTrue("The art is ${aw}x${ah}dp in a ${pw}x${ph}dp pad: it should fill it", aw >= pw - 1 && ah >= ph - 1)
        assertTrue("No small logo while the art fills the pad", compose.onAllNodesWithTag("pad-logo", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    private fun hasText(t: String) = compose.onAllNodesWithText(t, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun namedArtFillsThePad() {
        show(appleTv("Meet the Parents"))
        assertArtFillsPad()
        assertTrue("The title shows", hasText("Meet the Parents"))
        assertEquals("A named title fills the pad (its sharp art is looked up)", 0, posters())
    }

    /**
     * Ryan's screenshots: HBO Max with no name and a thumbnail. The pad is still all picture (a
     * soft blur of it), with the thumbnail crisp at its own size, never stretched.
     */
    @Test fun unnamedSmallArtFillsThePadWithACrispPoster() {
        show(appleTv(null))
        assertArtFillsPad()
        assertEquals("One crisp poster", 1, posters())
        val (w, h) = sizeOf("pad-poster")
        assertTrue("Poster ${w}x${h}dp", h in 190f..210f && w in 120f..145f)
    }

    /** A full-size picture with no name fills the pad as it is. */
    @Test fun unnamedBigArtFillsThePad() {
        show(appleTv(null, bigPicture))
        assertArtFillsPad()
        assertEquals("No poster over a full-size picture", 0, posters())
    }

    /** A Roku names only the app and sends the channel's icon: that stays a logo, not the pad. */
    @Test fun rokuChannelIconStaysALogo() {
        show(DeviceHub.NowPlaying(device = "Living Room", paused = false, app = "Netflix", positionMs = 750_000, title = "Netflix", artwork = picture))
        assertTrue("No full-pad art for a channel icon", compose.onAllNodesWithTag("pad-art", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        val (w, h) = sizeOf("pad-logo")
        assertTrue("Netflix's own wide logo, not the icon in a square: ${w}x${h}dp", w > 180f && h in 45f..60f)
    }

    /**
     * Ryan, Dec 21: a Google TV on YouTube TV left the pad blank. Whenever an app is open and
     * nothing says what's in it, the pad takes the app's color and logo, on every kind of device.
     */
    @Test fun openAppFillsThePadWithItsLogo() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TvRemoteTheme { Box(Modifier.size(411.dp, 408.dp).testTag("pad")) { PadApp(PadState.InApp("YouTube TV"), touch = 0f, compact = false) } }
        }
        compose.mainClock.advanceTimeBy(1000)
        assertTrue("The app's name shows", hasText("YouTube TV"))
        val (w, h) = sizeOf("pad-app-logo")
        assertTrue("YouTube TV's own wide logo: ${w}x${h}dp", w > 200f && h in 35f..45f)
    }

    @Test fun onlyRealAppNamesShow() {
        assertEquals("YouTube TV", padAppName("YouTube TV"))
        assertEquals("Plex", padAppName("Plex"))
        assertNull("The home screen isn't an app", padAppName("Home"))
        assertNull("A package name isn't a name", padAppName("com.example.someapp"))
        assertNull(padAppName(null)); assertNull(padAppName(" "))
    }

    // The name across a restart.

    private val saved = NowPlayingName(
        device = "Apple TV", app = "HBO Max", title = "Meet the Parents", subtitle = null, durationMs = 6_457_000,
        artworkUrl = null, wideArtUrl = "https://image.tmdb.org/t/p/w1280/x.jpg", savedAt = 1_000_000L,
    )

    @Test fun savedNameRoundTrips() {
        assertEquals(saved, NowPlayingName.decode(saved.encode()))
        assertNull(NowPlayingName.decode("not json"))
    }

    @Test fun restartMidMovieKeepsTheName() {
        val back = keepSavedName(appleTv(null), saved, now = 1_000_000L + 20 * 60_000L)
        assertNotNull(back)
        assertEquals("Meet the Parents", back!!.title)
        assertEquals(saved.wideArtUrl, back.wideArtUrl)
        assertTrue("The Apple TV's own picture stays", back.artwork === picture)
    }

    @Test fun savedNameOnlyForTheSameThing() {
        val later = 1_000_000L + 60_000L
        assertNull("Another length is another movie", keepSavedName(appleTv(null).copy(durationMs = 2_400_000), saved, later))
        assertNull("Another app", keepSavedName(appleTv(null).copy(app = "Netflix"), saved, later))
        assertNull("No length to compare", keepSavedName(appleTv(null).copy(durationMs = null), saved, later))
        assertNull("Too old", keepSavedName(appleTv(null), saved, 1_000_000L + 13 * 3600_000L))
        assertNull("A name of its own wins", keepSavedName(appleTv("Jaws"), saved, later))
        assertNull("App name only counts as no name, other app", keepSavedName(appleTv("Netflix").copy(app = "Netflix"), saved, later))
        assertNotNull("App name only counts as no name", keepSavedName(appleTv("HBO Max"), saved, later))
    }
}
