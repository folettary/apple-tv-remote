package app.tvremote

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.atv.AtvNowPlaying
import app.tvremote.data.TvEntry
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.LinkStatus
import app.tvremote.ui.PadKind
import app.tvremote.ui.PadNowPlaying
import app.tvremote.ui.PadState
import app.tvremote.ui.Palette
import app.tvremote.ui.RemoteScreen
import app.tvremote.ui.Scrub
import app.tvremote.ui.Touchpad
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.jumpWords
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Jumping deep into a movie from the pad (Ryan, Dec 31: "there wasn't a good way to do it that I could
 * tell"): the progress bar on the pad drags, everything else on the pad still goes to the TV, and a TV
 * that stops answering doesn't take the bar away while the Apple TV plays.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = HouseApp::class)
class ScrubTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
    private var roku: FakeRoku? = null
    @After fun close() { roku?.close() }

    private val hour = 3_600_000L
    /** Paused, so the time stands still: 20 minutes into two hours. */
    private val movie = DeviceHub.NowPlaying(
        device = "Apple TV", paused = true, app = "HBO Max", positionMs = hour / 3, durationMs = 2 * hour, title = "Dune", canSeek = true,
    )
    private val jumps = mutableListOf<Long>()

    private fun pad(n: DeviceHub.NowPlaying = movie) {
        compose.mainClock.autoAdvance = false
        val scrub = Scrub()
        compose.setContent { TvRemoteTheme { Box(Modifier.size(371.dp, 408.dp)) { PadNowPlaying(n, 0f, scrub = scrub, onSeek = { jumps += it }) } } }
        compose.mainClock.advanceTimeBy(600)
    }
    private fun bar(what: TouchInjectionScope.() -> Unit) {
        compose.onNodeWithTag("scrub-bar", useUnmergedTree = true).performTouchInput(what)
        compose.runOnIdle { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(400)
    }
    private fun has(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun TouchInjectionScope.at(f: Float) = Offset(width * f, 14.dp.toPx())
    private fun near(want: Long, got: Long) = assertTrue("wanted about ${want / 60000} min, got ${got / 60000.0}", kotlin.math.abs(want - got) < 60_000)

    @Test fun draggingJumpsOnlyWhenYouLetGoAndCanGoBack() {
        pad()
        bar { down(at(0.17f)); moveTo(at(0.3f)); moveTo(at(0.75f)) }
        assertTrue("Nothing moves while dragging", jumps.isEmpty())
        assertTrue("The time, big", has("1:30:00"))
        assertTrue("How far that is", has("+1 hr 10 min"))
        bar { up() }
        near(hour * 3 / 2, jumps.single())
        compose.onNodeWithTag("scrub-back", useUnmergedTree = true).performClick()
        compose.mainClock.advanceTimeBy(600)
        assertEquals("Back to where it was", hour / 3, jumps.last())
        assertTrue(compose.onAllNodesWithTag("scrub-back", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun slidingUpTakesFinerSteps() {
        pad()
        bar { down(at(0.4f)); moveTo(at(0.5f)); moveBy(Offset(0f, -250.dp.toPx())); moveBy(Offset(width * 0.2f, 0f)) }
        assertTrue(has("Finest steps"))
        bar { up() }
        near(hour + (2 * hour * 0.2 * 0.1).toLong(), jumps.single())
    }

    @Test fun lettingGoWhereItWasDoesNothing() {
        pad()
        bar { down(at(0.3f)); moveTo(at(0.5f)); moveTo(at(0.17f)); }
        assertTrue(has("Stay here"))
        bar { up() }
        assertTrue(jumps.isEmpty())
    }

    @Test fun neverQuiteTheEnd() {
        pad()
        bar { down(at(0.5f)); moveTo(at(1f)); moveTo(at(1.2f)); up() }
        assertEquals(2 * hour - 5_000, jumps.single())
    }

    @Test fun onlyWhereATimeCanBeSet() {
        pad(movie.copy(device = "Bedroom", canSeek = false))
        assertTrue(compose.onAllNodesWithTag("scrub-bar", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun jumpWordsAreShort() {
        assertEquals(listOf("+49 min", "-2 min", "+40 sec", "+1 hr", "Stay here"), listOf(49 * 60_000L, -125_000L, 40_000L, hour, 0L).map { jumpWords(hour * 3, hour * 3 + it) })
    }

    /** The whole pad, on a Roku that writes down what it's told: only a sideways drag on the bar is the bar's. */
    @Test fun theRestOfThePadStillGoesToTheTv() {
        val r = FakeRoku("127.0.0.11", on = true).also { roku = it }
        runBlocking { hub.refreshActivePower() }
        compose.mainClock.autoAdvance = false
        compose.setContent { TvRemoteTheme { Box(Modifier.size(371.dp, 408.dp)) { Touchpad(hub, PadKind.REMOTE, Modifier.fillMaxSize(), state = PadState.Playing(movie)) } } }
        compose.mainClock.advanceTimeBy(600)
        fun keys(): List<String> {
            val end = System.currentTimeMillis() + 1500
            while (System.currentTimeMillis() < end && r.told.none { it.startsWith("/keypress") }) Thread.sleep(20)
            Thread.sleep(150)
            return r.told.filter { it.startsWith("/keypress") }.map { it.substringAfterLast('/') }.also { r.told.clear() }
        }
        bar { down(at(0.4f)); up() }
        assertEquals("A tap on the bar is the pad's lower edge, as before", listOf("Down"), keys())
        bar { down(at(0.4f)); repeat(8) { moveBy(Offset(0f, -10.dp.toPx())) }; up() }
        assertEquals("A swipe up from the bar", listOf("Up"), keys())
        bar { down(at(0.4f)); repeat(8) { moveBy(Offset(12.dp.toPx(), 0f)) } }
        assertTrue(compose.onAllNodesWithTag("scrub-time", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        bar { up() }
        assertEquals("Dragging the bar presses nothing", emptyList<String>(), keys())
        bar { down(at(0.4f)) }
        compose.mainClock.advanceTimeBy(1200)
        bar { up() }
        assertEquals("Holding the bar isn't holding OK", emptyList<String>(), keys())
        compose.onNodeWithTag("touchpad").performTouchInput { down(Offset(width * 0.3f, height * 0.4f)); repeat(8) { moveBy(Offset(10.dp.toPx(), 0f)) }; up() }
        compose.mainClock.advanceTimeBy(400)
        assertEquals("A swipe anywhere else", listOf("Right"), keys())
    }

    // ------------------------------------------------------- a TV that stops answering

    @Suppress("UNCHECKED_CAST")
    private fun <T> set(owner: Any, field: String, v: T) {
        (owner.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(owner) as MutableStateFlow<T>).value = v
    }

    /** An Apple TV room whose Samsung is at an address nothing answers at, an Apple TV playing in it. */
    private fun livingRoom() {
        hub.prefs.devices("lr").apply { tvIp = "127.0.0.97"; tvMac = "aa:bb:cc:dd:ee:01"; atvCredentials = "none" }
        hub.prefs.extraTvs = listOf(TvEntry("lr", "room", "Living Room", ""))
        hub.switchTo("lr"); Thread.sleep(300)
        runBlocking { hub.tv.refreshPower() }
        set(hub.appleTv, "_awake", true)
        set(hub.appleTv, "_status", LinkStatus.CONNECTED)
        val now = System.currentTimeMillis()
        set(hub.airplay, "_nowPlaying", AtvNowPlaying(
            app = "HBO Max", bundleId = "com.wbd.stream", title = "Dune", series = null, season = null, episode = null, playing = true,
            durationS = 9_300.0, elapsedS = 1_390.0, elapsedAtMs = now, stateAtMs = now, rate = 1.0, artwork = null, artworkUrl = null,
        ))
    }

    @Test fun aQuietTvDoesntHideTheMovie() {
        livingRoom()
        assertEquals("The TV isn't answering", false, hub.tv.isOn.value)
        val n = runBlocking { hub.playingNow() }
        assertNotNull("The Apple TV still says what's on", n)
        assertTrue(n!!.canSeek)
        hub.dp.tvSaidOff = true
        assertNull("A TV that said it's off: nothing's on", runBlocking { hub.playingNow() })
    }

    /** Pictures for a person to look at, only when asked for (SCRUB_SHOTS a folder, SCRUB_ART a picture). */
    @Test fun pictures() {
        val dir = System.getenv("SCRUB_SHOTS"); assumeTrue(dir != null)
        livingRoom()
        val n = hub.let { runBlocking { it.playingNow() } }!!.copy(wideArtUrl = System.getenv("SCRUB_ART")?.let { "file://$it" })
        val shown = MutableStateFlow(n)
        DeviceHub::class.java.getDeclaredField("nowPlaying").apply { isAccessible = true }.set(hub, shown)
        compose.mainClock.autoAdvance = false
        compose.setContent { TvRemoteTheme { Box(Modifier.fillMaxSize().background(Palette.Background).statusBarsPadding()) { RemoteScreen(hub) } } }
        fun shot(name: String) {
            val v = compose.activity.window.decorView
            val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
            repeat(12) {
                Thread.sleep(40); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(100)
                compose.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
            }
            java.io.File(dir!!, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        compose.mainClock.advanceTimeBy(3000)
        shot("1-playing"); shot("1-playing") // The picture loads and fades in on its own time.
        bar { down(at(0.16f)); moveTo(at(0.3f)); moveTo(at(0.62f)) }
        shot("2-drag")
        bar { moveBy(Offset(0f, -140.dp.toPx())); moveBy(Offset(30.dp.toPx(), 0f)) }
        shot("3-fine")
        bar { up() }
        shown.value = n.copy(positionMs = 5_980_000, positionAtMs = System.currentTimeMillis())
        shot("4-back")
    }
}
