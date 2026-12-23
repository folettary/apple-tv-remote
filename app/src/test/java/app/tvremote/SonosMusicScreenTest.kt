package app.tvremote

import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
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

/** Two rooms, each a Roku TV with a Sonos: the Bedroom (active) with its TV off, the Office with Netflix on. */
class MusicApp : TvRemoteApp() {
    override fun onCreate() {
        SeededApp.seed(this)
        val p = Prefs(this)
        p.extraTvs = listOf("bed" to "Bedroom", "off" to "Office").mapIndexed { i, (id, name) -> TvEntry(id, "roku", name, "127.0.0.${i + 21}", isTv = true) }
        listOf("bed" to 21, "off" to 22).forEach { (id, n) -> p.devices(id).sonosIp = "127.0.0.$n" }
        p.activeTvId = "bed"
        super.onCreate()
    }
}

/**
 * Music on a room's Sonos (Ryan, Dec 22: "is the app capable of knowing when Spotify is playing on
 * my Sonos… App wide, it should recognize it"), against speakers that answer over the network.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = MusicApp::class)
class SonosMusicScreenTest {
    class Home : ExternalResource() {
        lateinit var bedTv: FakeRoku; lateinit var officeTv: FakeRoku; lateinit var bed: FakeSonos; lateinit var office: FakeSonos
        private val songs = listOf("Slow Tides" to "Marlow Coast", "Paper Lanterns" to "June Arcade", "Night Bus Home" to "The Low Lamps")
        override fun before() {
            bedTv = FakeRoku("127.0.0.21", on = false); officeTv = FakeRoku("127.0.0.22", on = true, app = "12" to "Netflix")
            bed = FakeSonos("127.0.0.21", songs, ::cover); office = FakeSonos("127.0.0.22", songs.reversed(), ::cover)
        }
        override fun after() { listOf(bedTv, officeTv, bed, office).forEach { it.close() } }

        private fun cover(n: Int): ByteArray {
            val b = android.graphics.Bitmap.createBitmap(300, 300, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b)
            val (sky, sea) = listOf(0xFFFF8A55 to 0xFF5C2354, 0xFF5B2170 to 0xFFFF9A3D, 0xFF123763 to 0xFF19C2A0)[n]
            c.drawColor(sky.toInt())
            val p = android.graphics.Paint(1)
            p.color = 0xFFFFF0C4.toInt(); c.drawCircle(150f, 140f, 66f, p)
            p.color = sea.toInt(); c.drawRect(0f, 175f, 300f, 300f, p)
            return java.io.ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
    }

    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val home = Home()
    @get:Rule(order = 2) val compose = createAndroidComposeRule<MainActivity>()
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub

    @Before fun atHome() { compose.mainClock.autoAdvance = false; hub.pretendAt("home", true)
        // Opening the app goes to the room whose TV is on; these start in the one with only music.
        hub.inForeground = true
        hub.switchTo("bed")
    }

    /** The record turns forever, so nothing here waits for the screen to be still. */
    private fun wait(what: String, ms: Long = 20_000, until: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            shadowOf(Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(48)
            if (until()) return
            if (System.currentTimeMillis() > end) throw AssertionError("Never happened: $what (room ${hub.activeTvId.value}, front ${hub.inForeground}, music ${hub.music.value}, front ${hub.frontMusic.value}, on ${hub.activeOn.value}, bed ${home.bed.told}, seen ${hub.glances.rooms.value})")
            Thread.sleep(15)
        }
    }
    private fun settle(ms: Long = 1500) = wait("settled") { compose.mainClock.advanceTimeBy(ms); true }
    private fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun says(t: String) = compose.onAllNodes(hasText(t, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun key(name: String) = compose.onAllNodes(hasContentDescription(name)).fetchSemanticsNodes().size
    private fun tapPad() { compose.onNodeWithTag("touchpad").performTouchInput { down(center); up() }; settle(400) }
    private fun swipePad(dx: Int) { compose.onNodeWithTag("touchpad").performTouchInput { down(center); repeat(12) { moveBy(Offset(dx.dp.toPx() / 12, 0f)) }; up() }; settle(100) }

    @Test fun theOffPadBecomesTheMusic() {
        wait("the song is on the pad") { shows("pad-music") && says("Slow Tides") }
        settle(); shot("music-pad")
        assertTrue(says("Marlow Coast")); assertTrue(says("SPOTIFY · BEDROOM"))
        assertEquals("the player's buttons, not the TV's", 1, key("Next song")); assertEquals(0, key("Home"))

        tapPad()
        wait("a tap pauses") { home.bed.told.contains("Pause") && says("PAUSED") }
        settle(); shot("music-paused")
        tapPad()
        wait("and plays") { home.bed.told.contains("Play") && !says("PAUSED") }

        home.bed.told.clear(); swipePad(-200)
        wait("pushed left: the next song") { says("Paper Lanterns") }
        assertEquals("one song, however long the swipe", listOf("Next"), home.bed.told.toList())
        settle(300); shot("music-swap"); settle()
        swipePad(200)
        wait("pushed right: back again") { home.bed.told.contains("Previous") && says("Slow Tides") }

        hub.volume(1)
        wait("volume goes to the speaker") { home.bed.level > 27 }
        hub.playPause()
        wait("Play/Pause from the notification is the music's") { !home.bed.playing }
        assertEquals("the TV was never touched", emptyList<String>(), home.bedTv.told.toList())
    }

    @Test fun theTvTakesThePadBack() {
        wait("the song is on the pad") { shows("pad-music") }
        home.bed.tv = true; home.bedTv.on = true; home.bedTv.app = "12" to "Netflix"
        hub.wake()
        wait("the pad is the TV's again") { !shows("pad-music") && hub.music.value == null }
        settle()
        assertEquals(0, key("Next song")); assertEquals(1, key("Home"))
        assertFalse("nothing left of the music", shows("music-button"))
    }

    @Test fun withTheTvOnItIsASmallButton() {
        wait("the song is on the pad") { shows("pad-music") }
        hub.switchTo("off")
        wait("the music has its button") { shows("music-button") }
        settle()
        assertFalse("the TV keeps the pad", shows("pad-music")); assertEquals(1, key("Home"))
        shot("music-tv-on")
        compose.onNodeWithTag("music-button").performClick(); settle()
        assertTrue(says("Night Bus Home"));         shot("music-sheet", sheet = true)
        assertEquals("the sheet's keys are its own", 1, key("Next song"))
        compose.onAllNodes(hasContentDescription("Next song"))[0].performClick()
        wait("its buttons work") { home.office.told.contains("Next") }
        assertEquals("a tap on the TV's pad is still the TV's", emptyList<String>(), home.officeTv.told.toList())
    }

    @Test fun radioHasNothingToSkip() {
        home.bed.radio = true
        wait("the station is on the pad") { says("RADIO · BEDROOM") }
        swipePad(-200); swipePad(200)
        assertEquals(emptyList<String>(), home.bed.told.toList())
        tapPad()
        wait("a tap stops it") { home.bed.told.toList() == listOf("Stop") }
        settle(); assertTrue("and it can come back", shows("pad-music"))
    }

    @Test fun theHouseAndTheRoundButtonKnow() {
        home.officeTv.on = false
        wait("the song is on the pad") { shows("pad-music") }
        // Netflix was on there as the app opened, and the window looked: it's asked again, as on coming back to the app.
        wait("the round window has the Office's music") { hub.glances.look(listOf("off")); hub.glances.rooms.value["off"]?.music == true }
        settle(); shot("music-porthole")
        assertTrue(shows("music-face"))
        compose.onNodeWithTag("remote-top").performTouchInput { down(center); repeat(10) { moveBy(Offset(0f, 22.dp.toPx())) }; up() }
        fun room(id: String) = compose.onNodeWithTag("room-$id").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()
        wait("the house opens") { shows("house") }
        settle(3000); shot("music-house")
        assertTrue(room("bed"), "Slow Tides" in room("bed")); assertTrue(room("off"), "Night Bus Home" in room("off"))
        assertTrue("no TV is on", says("Music in 2 rooms"))
        // Music stays on its speaker: there's no show to carry.
        assertFalse(hub.glances.rooms.value["off"]!!.hasSomething)
    }

    /** The sheet's own window. */
    private fun sheetWindow(): android.view.Window {
        val g = Class.forName("android.view.WindowManagerGlobal")
        val views = g.getDeclaredField("mViews").apply { isAccessible = true }.get(g.getMethod("getInstance").invoke(null)) as List<*>
        fun find(v: android.view.View): android.view.Window? = (v as? androidx.compose.ui.window.DialogWindowProvider)?.window
            ?: (v as? android.view.ViewGroup)?.let { p -> (0 until p.childCount).firstNotNullOfOrNull { find(p.getChildAt(it)) } }
        return views.filterIsInstance<android.view.View>().firstNotNullOf(::find)
    }

    /** Pictures for a look by eye, only when asked for (-Drobolectric.pixelCopyRenderMode=hardware). */
    private fun shot(tag: String, sheet: Boolean = false) {
        // The screen is only drawn when it's copied, and a picture's fade starts at its first drawing: the last copy counts.
        repeat(3) { copy(tag, sheet) }
    }

    private fun copy(tag: String, sheet: Boolean) {
        if (System.getProperty("robolectric.pixelCopyRenderMode") == null) return
        // Covers load over the network, on their own time.
        repeat(25) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20)); compose.mainClock.advanceTimeBy(48) }
        val w = if (sheet) sheetWindow() else compose.activity.window
        val v = w.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        val t = android.os.HandlerThread("copy").apply { start() }
        val done = java.util.concurrent.CountDownLatch(1)
        android.view.PixelCopy.request(w, b, { done.countDown() }, android.os.Handler(t.looper))
        repeat(200) { shadowOf(Looper.getMainLooper()).idle(); shadowOf(t.looper).idle(); if (done.await(10, java.util.concurrent.TimeUnit.MILLISECONDS)) return@repeat }
        java.io.File("build/music-shots").apply { mkdirs() }.resolve("$tag.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
