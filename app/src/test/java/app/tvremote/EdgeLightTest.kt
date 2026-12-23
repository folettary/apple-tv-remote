package app.tvremote

import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.tvremote.data.Prefs
import app.tvremote.data.TvEntry
import app.tvremote.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** One room of each kind: a Google TV, a Google TV stick whose level never moves, a Roku TV, a Roku TV with a Sonos, and one that's gone. */
class VolumeRoomsApp : TvRemoteApp() {
    override fun onCreate() {
        SeededApp.seed(this)
        val p = Prefs(this)
        p.extraTvs = listOf(
            TvEntry("goog", "googletv", "Bedroom", "127.0.0.31"), TvEntry("stick", "googletv", "Guest room", "127.0.0.32"),
            TvEntry("roku", "roku", "Office", "127.0.0.33", isTv = true), TvEntry("son", "roku", "Den", "127.0.0.34", isTv = true),
            TvEntry("gone", "roku", "Attic", "127.0.0.35", isTv = true),
        )
        p.devices("son").sonosIp = "127.0.0.36"
        p.activeTvId = "goog"
        super.onCreate()
    }
}

/**
 * The volume as light at the edge of the screen, in every kind of room, against devices that really
 * answer: a level only where the room says one, steps where it doesn't (Ryan, Dec 23: "better versions
 * that work across devices").
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// The pretend Google TV needs Java's own TLS on both ends.
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = VolumeRoomsApp::class)
class EdgeLightTest {
    class Home : ExternalResource() {
        lateinit var goog: FakeGoogleTv; lateinit var stick: FakeGoogleTv; lateinit var roku: FakeRoku; lateinit var den: FakeRoku; lateinit var sonos: FakeSonos
        override fun before() {
            goog = FakeGoogleTv("127.0.0.31", 24, "com.disney.disneyplus"); stick = FakeGoogleTv("127.0.0.32", 60, "com.netflix.ninja", fixed = true)
            roku = FakeRoku("127.0.0.33", on = true, app = "12" to "Netflix"); den = FakeRoku("127.0.0.34", on = true)
            sonos = FakeSonos("127.0.0.36", listOf("Song" to "Singer")).apply { tv = true }
        }
        override fun after() { listOf(goog, stick, roku, den, sonos).forEach { it.close() } }
    }

    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val home = Home()
    @get:Rule(order = 2) val compose = createAndroidComposeRule<MainActivity>()
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub

    @Before fun atHome() { compose.mainClock.autoAdvance = false; hub.pretendAt("home", true); hub.inForeground = true }

    private fun wait(what: String, ms: Long = 15_000, until: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            shadowOf(Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(32)
            if (until()) return
            if (System.currentTimeMillis() > end) throw AssertionError("Never happened: $what (room ${hub.activeTvId.value}, volume ${hub.roomVolume.value}, move ${hub.volumeMove.value}, gtv ${hub.googleTv.lastError} ${hub.googleTv.status.value} fake ${home.goog.trouble}, goog ${home.goog.level} ${home.goog.keys}, roku ${home.roku.told})")
            Thread.sleep(10)
        }
    }
    private fun pass(ms: Long) = repeat((ms / 40).toInt()) { compose.mainClock.advanceTimeBy(40); shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(2) }
    private fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun says(t: String) = compose.onAllNodes(hasText(t), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun reads(t: String) = compose.onAllNodes(hasContentDescription(t), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun phoneKey(code: Int) = compose.runOnUiThread { assertTrue("the phone's own volume stays put", compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))) }
    private fun go(room: String, ready: () -> Boolean) { hub.switchTo(room); wait("in $room") { hub.activeTvId.value == room && ready() }; pass(600) }

    @Test fun aGoogleTvShowsItsOwnLevel() {
        go("goog") { hub.roomVolume.value?.level == 24 }
        assertFalse("nothing until you press", shows("edge-light"))
        assertTrue("the level is on the volume button too", shows("volume-glass"))
        repeat(3) { phoneKey(KeyEvent.KEYCODE_VOLUME_UP) }
        wait("up three") { reads("Volume 27") }
        assertEquals(listOf(24, 24, 24), home.goog.keys.toList())
        pass(300); shot("google")
        pass(2_600); wait("then it's gone") { !shows("edge-light") }
        hub.toggleMute()
        wait("muted") { says("Muted") }
        pass(300); shot("google-muted")
        phoneKey(KeyEvent.KEYCODE_VOLUME_UP)
        wait("turning it up unmutes") { !says("Muted") && reads("Volume 28") }
    }

    @Test fun draggingTheLightTakesTheTvThereAndNeverPastIt() {
        go("goog") { hub.roomVolume.value?.level == 24 }
        phoneKey(KeyEvent.KEYCODE_VOLUME_UP)
        wait("up") { reads("Volume 25") && shows("edge-grab") }
        val grab = compose.onNodeWithTag("edge-grab")
        grab.performTouchInput { down(Offset(centerX, height * 0.7f)) }
        pass(2_400)
        assertTrue("stays while it's held", shows("edge-light")); assertEquals("holding moves nothing", 25, home.goog.level)
        grab.performTouchInput { repeat(8) { moveBy(Offset(0f, -height * 0.025f)) } }
        pass(200)
        assertTrue("shows where you're going", reads("Volume 45")); shot("google-drag")
        grab.performTouchInput { up() }
        wait("the TV gets there") { home.goog.level == 45 && hub.roomVolume.value?.level == 45 }
        pass(1_500)
        assertEquals(45, home.goog.level); assertEquals("never louder than asked", 45, home.goog.loudest)
    }

    @Test fun aRokuCountsStepsAndNeverMakesUpALevel() {
        go("roku") { hub.activeOn.value == true }
        assertFalse(shows("volume-glass"))
        repeat(2) { phoneKey(KeyEvent.KEYCODE_VOLUME_UP) }
        wait("two up") { says("+2") }
        assertFalse(shows("edge-level")); assertFalse("nothing to take hold of", shows("edge-grab"))
        pass(160); shot("roku")
        phoneKey(KeyEvent.KEYCODE_VOLUME_DOWN)
        wait("back one") { says("+1") }
        wait("the TV heard all three") { home.roku.told.count { it.startsWith("/keypress/Volume") } == 3 }
        Thread.sleep(1_700); phoneKey(KeyEvent.KEYCODE_VOLUME_DOWN)
        wait("a new count after a while") { says("−1") }
        hub.toggleMute()
        wait("only that it was told") { says("Mute") && !says("Muted") }
    }

    @Test fun aLevelThatNeverMovesIsntShown() {
        go("stick") { hub.roomVolume.value?.level == 60 }
        phoneKey(KeyEvent.KEYCODE_VOLUME_DOWN)
        wait("not believed any more") { hub.roomVolume.value == null }
        phoneKey(KeyEvent.KEYCODE_VOLUME_DOWN)
        wait("steps instead") { shows("edge-steps") && !shows("edge-level") }
        // Another room isn't affected, and coming back doesn't bring the false level back.
        go("goog") { hub.roomVolume.value?.level == 24 }
        go("stick") { hub.activeOn.value == true }
        assertEquals(null, hub.roomVolume.value)
    }

    @Test fun aSonosShowsItsLevelWithARokuToo() {
        go("son") { hub.roomVolume.value?.level == 27 }
        phoneKey(KeyEvent.KEYCODE_VOLUME_UP)
        val to = 27 + hub.prefs.volumeStep
        wait("up") { reads("Volume $to") && home.sonos.level == to }
        assertTrue("not the TV's", home.den.told.none { it.startsWith("/keypress/Volume") })
        pass(200); shot("sonos")
    }

    @Test fun aMissedPressTurnsRedAndSaysSo() {
        go("gone") { true }
        phoneKey(KeyEvent.KEYCODE_VOLUME_UP)
        wait("says so") { says("Didn't work") }
        pass(250); shot("missed")
        go("roku") { hub.activeOn.value == true }
        assertFalse("another room's miss isn't this one's", says("Didn't work"))
    }

    @Test fun itWorksOverMyListToo() {
        go("goog") { hub.roomVolume.value?.level == 24 }
        compose.runOnUiThread { org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(compose.activity, "onNewIntent", org.robolectric.util.ReflectionHelpers.ClassParameter.from(android.content.Intent::class.java, android.content.Intent().putExtra(MainActivity.EXTRA_TAB, 4))) }
        pass(1_500)
        repeat(2) { phoneKey(KeyEvent.KEYCODE_VOLUME_DOWN) }
        wait("down two") { reads("Volume 22") }
        pass(300); shot("mylist")
    }

    /** Only with EDGE_SHOTS=dir in the environment: pictures to look at. */
    private fun shot(name: String) {
        val dir = System.getenv("EDGE_SHOTS") ?: return
        compose.runOnUiThread {
            val v = compose.activity.window.decorView
            val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(b))
            java.io.File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
