package app.tvremote

import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.data.TvEntry
import app.tvremote.ui.MainActivity
import app.tvremote.ui.RoomDrawer
import app.tvremote.ui.roomDrawerWords
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The round button off the Remote (Ryan, Dec 23: the same as on the Remote): tap for the next room, hold for the house. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = HouseApp::class)
class RoomDrawerTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val tvs = RoomHouseTest.Tvs()
    @get:Rule(order = 2) val compose = createAndroidComposeRule<MainActivity>()
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
    private val active get() = hub.activeTvId.value

    @Before fun browsing() {
        hub.pretendAt("home", true)
        compose.waitForIdle()
        compose.onNodeWithTag("peek").performClick(); compose.waitForIdle()
        assertTrue("on My List", shows("room-button"))
    }
    @After fun away() { RoomDrawer.open.value = false }

    private fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun reads(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun wait(what: String, until: () -> Boolean) =
        runCatching { compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); until() } }.onFailure { throw AssertionError("Never happened: $what (active $active)", it) }
    private fun hold() { compose.onNodeWithTag("room-button").performTouchInput { longClick() }; compose.waitForIdle(); assertTrue("the house is up", shows("room-drawer")) }
    private fun tapRoom(id: String) { compose.onNodeWithTag("ask-room-$id").performTouchInput { down(Offset(width / 2f, height * 0.7f)); up() }; compose.waitForIdle() }
    private fun stillBrowsing() { assertFalse(shows("room-drawer")); assertTrue("the page stays", shows("room-button")); assertFalse(shows("peek")) }

    private fun shot(name: String) = System.getenv("DRAWER_SHOTS")?.let { dir ->
        val v = compose.activity.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        java.io.FileOutputStream(java.io.File(dir, "$name.png")).use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun aTapGoesToTheNextRoomAndThePageStays() {
        assertEquals("bed", active)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("room-button").performClick()
        compose.mainClock.advanceTimeBy(600)
        assertEquals("off", active)
        assertTrue("the room's name stands under the button", reads("Office"))
        shot("tapped")
        compose.mainClock.autoAdvance = true
        wait("then the house's again") { reads("Home") && !reads("Office") }
        val visited = List(3) { compose.onNodeWithTag("room-button").performClick(); compose.waitForIdle(); active }
        assertEquals(listOf("up", "bed", "off"), visited)
        stillBrowsing()
        assertEquals("no TV was told a thing", emptyList<String>(), tvs.bed.told + tvs.office.told + tvs.up.told)
    }

    @Test fun holdingShowsTheHouseAndATapPicks() {
        hold()
        assertEquals("holding changes nothing", "bed", active)
        assertTrue(reads("Play in Bedroom") && reads("Tap a room to change it"))
        wait("Upstairs says it's off") { compose.onAllNodes(hasContentDescription("Upstairs, Off")).fetchSemanticsNodes().isNotEmpty() }
        wait("the Office says what's on") { compose.onAllNodes(hasContentDescription("Office, Netflix")).fetchSemanticsNodes().isNotEmpty() }
        shot("house")
        // Nothing is set up in the Living Room, so Play can't go there.
        tapRoom("living")
        assertEquals("bed", active); assertTrue(shows("room-drawer"))
        tapRoom("up")
        wait("the drawer goes") { !shows("room-drawer") }
        assertEquals("up", active)
        stillBrowsing()
    }

    @Test fun everyWayOutChangesNothing() {
        fun gone(how: String) { wait("$how puts it away") { !shows("room-drawer") }; assertEquals("bed", active); stillBrowsing() }
        hold(); compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }; gone("Back")
        hold(); compose.onNodeWithTag("room-drawer").performTouchInput { down(Offset(width / 2f, 50.dp.toPx())); up() }; gone("a tap outside")
        hold(); compose.onNodeWithTag("ask-room-off").performTouchInput { down(center); repeat(12) { moveBy(Offset(0f, 20.dp.toPx())) }; up() }; gone("a swipe down")
        hold(); tapRoom("bed"); gone("the room you're in")
    }

    @Test fun anotherHouseIsOneTapAway() {
        val dads = hub.addHouse("Tom House")
        hub.prefs.extraTvs = hub.prefs.extraTvs + TvEntry("den", "roku", "Den", "127.0.0.14", isTv = true, house = dads)
        compose.waitForIdle()
        hold(); shot("two-houses")
        val right = compose.onNodeWithTag("room-drawer").fetchSemanticsNode().boundsInRoot.right
        val settings = compose.onNode(hasContentDescription("Settings") and hasClickAction() and hasAnyAncestor(hasTestTag("room-drawer"))).fetchSemanticsNode()
        // Laid out whole, not only its visible part, on this phone and, being centered, on one 50 dp narrower.
        assertTrue("Settings isn't off the edge", settings.positionInRoot.x + settings.size.width < right - 25 * compose.density.density)
        compose.onNode(hasText("Tom House") and hasClickAction()).performClick(); compose.waitForIdle()
        assertTrue("his rooms, not yours", shows("ask-room-den") && !shows("ask-room-bed"))
        assertTrue(reads("Not on this Wi-Fi")); shot("other-house")
        compose.onNode(hasText("Home") and hasClickAction() and hasAnyAncestor(hasTestTag("room-drawer"))).performClick(); compose.waitForIdle()
        assertTrue(shows("ask-room-bed"))
        assertEquals("only looking", "bed", active)
    }

    /** The app's own look for the house starts with the app, and on a slow machine can end after the test said where it is. */
    @Test fun aLateHouseCheckDoesNotMoveTheTest() {
        kotlinx.coroutines.runBlocking { hub.findHouseHere() }
        assertEquals("home", hub.hereHouse.value)
        assertEquals(true, hub.playReady.value)
    }

    @Test fun words() {
        fun w(room: String?, rooms: Int, away: Boolean = false, ok: Boolean = true) = roomDrawerWords("Home", room, rooms, away, ok).let { it.title to it.line }
        assertEquals("Play upstairs" to "Tap a room to change it", w("Upstairs", 4))
        assertEquals("Play in Den" to "The only room here", w("Den", 1))
        assertEquals("Home" to "Tap a room to play there", w(null, 2))
        assertEquals("Home" to "No rooms here yet", w(null, 0))
        assertEquals("Home" to "Not on this Wi-Fi", w(null, 2, away = true))
        assertEquals("Play in Den" to "Can't reach your devices", w("Den", 2, ok = false))
    }
}
