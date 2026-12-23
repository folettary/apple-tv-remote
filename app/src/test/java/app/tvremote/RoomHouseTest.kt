package app.tvremote

import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import app.tvremote.data.Prefs
import app.tvremote.data.TvEntry
import app.tvremote.ui.MainActivity
import org.junit.After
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

/** Three rooms with a Roku TV each (Bedroom active, Office, Upstairs), besides an empty Living Room. */
class HouseApp : TvRemoteApp() {
    override fun onCreate() {
        SeededApp.seed(this)
        val p = Prefs(this)
        p.extraTvs = listOf("bed" to "Bedroom", "off" to "Office", "up" to "Upstairs").mapIndexed { i, (id, name) -> TvEntry(id, "roku", name, "127.0.0.${i + 11}", isTv = true) }
        p.activeTvId = "bed"
        super.onCreate()
    }
}

/**
 * Switching rooms by the house and the round button, and carrying a show from one TV to another,
 * against Rokus that really answer: what each was told is what the app would do to yours.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp", application = HouseApp::class)
class RoomHouseTest {
    /** The TVs are on the network before the app opens. */
    class Tvs : ExternalResource() {
        lateinit var bed: FakeRoku; lateinit var office: FakeRoku; lateinit var up: FakeRoku
        override fun before() {
            bed = FakeRoku("127.0.0.11", on = true); office = FakeRoku("127.0.0.12", on = true, app = "12" to "Netflix"); up = FakeRoku("127.0.0.13", on = false)
        }
        override fun after() { bed.close(); office.close(); up.close() }
    }

    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val tvs = Tvs()
    @get:Rule(order = 2) val compose = createAndroidComposeRule<MainActivity>()
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
    private val active get() = hub.activeTvId.value

    @Before fun atHome() { hub.pretendAt("home", true) }
    @After fun quiet() { hub.launches.dismiss() }

    private fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun says(room: String) = compose.onNodeWithTag("room-$room").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()
    private fun wait(what: String, ms: Long = 20_000, until: () -> Boolean) =
        runCatching { compose.waitUntil(ms) { shadowOf(Looper.getMainLooper()).idle(); until() } }.onFailure { throw AssertionError("Never happened: $what (active $active, bed ${tvs.bed.told}, office ${tvs.office.told}, up ${tvs.up.told}, seen ${hub.glances.rooms.value})", it) }

    private fun pullDown(dp: Int) {
        compose.onNodeWithTag("remote-top").performTouchInput {
            down(center); repeat(10) { moveBy(Offset(0f, dp.dp.toPx() / 10)) }
            repeat(20) { moveBy(Offset(0f, if (it % 2 == 0) 0.5f else -0.5f)) }
            up()
        }
        compose.waitForIdle()
    }

    private fun carry(from: String, to: Offset?) {
        val a = compose.onNodeWithTag("room-$from").fetchSemanticsNode().boundsInRoot.center
        compose.onNodeWithTag("house").performTouchInput { down(a); moveBy(Offset(0f, -30.dp.toPx())) }
        assertTrue("the picture is in your hand", shows("carried"))
        compose.onNodeWithTag("house").performTouchInput { if (to != null) moveTo(to) else moveTo(Offset(width / 2f, 60.dp.toPx())); up() }
        compose.waitForIdle()
    }

    /** Where a finger holds a card so the card is over [room]. */
    private fun over(room: String) = compose.onNodeWithTag("room-$room").fetchSemanticsNode().boundsInRoot.let { Offset(it.center.x, it.center.y + it.height * 0.15f + 54 * compose.density.density) }

    @Test fun pullDownThenTapARoom() {
        compose.waitForIdle()
        pullDown(45)
        assertFalse("too short a pull settles back", shows("house"))
        pullDown(180)
        assertTrue("the house shows", shows("house"))
        wait("the Office says what's on") { "Netflix" in says("off") }
        wait("Upstairs says it's off") { "Off" in says("up") }
        assertTrue("an empty room says so: ${says("living")}", "Nothing set up" in says("living"))
        assertEquals("looking changes nothing", emptyList<String>(), tvs.office.told + tvs.up.told + tvs.bed.told)
        val b = compose.onNodeWithTag("room-off").fetchSemanticsNode().boundsInRoot.center
        compose.onNodeWithTag("house").performTouchInput { down(b); up() }
        compose.waitForIdle()
        assertEquals("off", active)
        assertFalse("in the room, the house is behind you", shows("house"))
    }

    @Test fun theRoundButtonGoesAroundEveryRoomHere() {
        // A room at another house isn't on the way, and neither is the Living Room with nothing in it.
        val dads = hub.addHouse("Dad's")
        hub.prefs.extraTvs = hub.prefs.extraTvs + TvEntry("dad", "roku", "Den", "127.0.0.14", isTv = true, house = dads)
        compose.waitForIdle()
        val visited = List(6) { compose.onNodeWithTag("porthole").performClick(); compose.waitForIdle(); active }
        assertEquals(listOf("off", "up", "bed", "off", "up", "bed"), visited)
        // However you got to a room, the way on from it is the same.
        hub.switchTo("up"); hub.switchTo("off"); compose.waitForIdle()
        compose.onNodeWithTag("porthole").performClick(); compose.waitForIdle()
        assertEquals("up", active)
        hub.switchTo("off"); compose.waitForIdle()
        compose.onNodeWithTag("porthole").performTouchInput { longClick() }; compose.waitForIdle()
        assertTrue("held: every room", shows("house"))
        assertEquals("off", active)
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle()
        assertFalse("Back goes back in", shows("house"))
    }

    @Test fun carryingBetweenTwoOtherRoomsAndUndo() {
        compose.waitForIdle()
        // The Office plays what Play sent there; the remote is on the Bedroom.
        val url = "https://www.netflix.com/title/80057281"
        hub.switchTo("off")
        hub.watch(WatchOption("netflix", "Netflix", Services.byApiId("netflix"), url, "subscription", null, true), "Stranger Things", series = true)
        wait("Netflix opens in the Office") { tvs.office.told.any { it.startsWith("/launch/12") } }
        hub.launches.dismiss(); hub.switchTo("bed"); compose.waitForIdle()
        tvs.office.told.clear(); tvs.bed.told.clear()
        pullDown(180)
        wait("both rooms have answered") { "Netflix" in says("off") || "Stranger Things" in says("off") }
        wait("Upstairs is known to be off") { "Off" in says("up") }

        carry("off", null)
        assertEquals("dropped in the sky, nothing moves", emptyList<String>(), tvs.office.told + tvs.up.told)
        assertEquals("bed", active)

        carry("off", over("up"))
        wait("it opens upstairs") { active == "up" && tvs.up.told.any { it.startsWith("/launch/12") && "80057281" in it } }
        assertTrue("the Office paused first: ${tvs.office.told}", tvs.office.told.indexOf("/keypress/Play").let { it >= 0 && it < tvs.office.told.indexOf("/keypress/PowerOff") })
        assertFalse("and is off", tvs.office.on)
        assertEquals("the Bedroom wasn't touched", emptyList<String>(), tvs.bed.told.toList())
        wait("the camera is in the new room") { !shows("house") }

        tvs.office.told.clear()
        wait("Undo is offered") { compose.onAllNodes(hasText("Undo") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Undo") and hasClickAction()).performClick()
        wait("it's back in the Office") { active == "off" && tvs.office.told.any { it.startsWith("/launch/12") && "80057281" in it } }
        assertFalse("and Upstairs is off again, as it was", tvs.up.on)
    }

    /** Something plays in the Bedroom, so the pad has a picture and its handle; Upstairs answers as off. */
    private fun playingHere() {
        tvs.bed.app = "12" to "Netflix"
        compose.waitForIdle()
        wait("the handle is on the pad") { shows("carry-handle") }
        compose.waitForIdle(); tvs.bed.told.clear()
    }

    @Test fun upOnTheHandleIsTheTvs() {
        playingHere()
        compose.onNodeWithTag("carry-handle").performTouchInput { click() }
        wait("a tap there is Up") { tvs.bed.told.contains("/keypress/Up") }
        assertFalse("and the house stays shut", shows("house"))

        tvs.bed.told.clear()
        compose.onNodeWithTag("carry-handle").performTouchInput { down(center); repeat(8) { moveBy(Offset(0f, -8.dp.toPx())) }; up() }
        wait("a swipe up from there is Up") { tvs.bed.told.contains("/keypress/Up") }
        assertFalse("and nothing is picked up", shows("house") || shows("carried"))

        // Even one that ends slowly: once it's a swipe, resting doesn't turn it into a hold.
        tvs.bed.told.clear()
        compose.onNodeWithTag("carry-handle").performTouchInput { down(center); repeat(8) { moveBy(Offset(0f, 8.dp.toPx())) }; advanceEventTime(900); move(); up() }
        wait("a swipe down from there is Down") { tvs.bed.told.contains("/keypress/Down") }
        assertFalse(shows("house") || shows("carried"))
        assertEquals("bed", active)
    }

    @Test fun holdingTheHandlePicksTheShowUp() {
        playingHere()
        // Held and let go on the spot: picked up, put back, and the TV isn't told a thing.
        compose.onNodeWithTag("carry-handle").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1500); compose.waitForIdle()
        assertTrue("the picture is in your hand", shows("carried"))
        compose.onNodeWithTag("touchpad").performTouchInput { up() }
        wait("back on the pad") { !shows("house") && !shows("carried") }
        assertEquals("bed", active)
        assertEquals("no Up, and no held OK", emptyList<String>(), tvs.bed.told.toList())
        assertEquals(emptyList<String>(), tvs.up.told + tvs.office.told)

        // Held, then taken upstairs without letting go.
        compose.onNodeWithTag("carry-handle").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1500); compose.waitForIdle()
        assertTrue("the house opens around it", shows("house") && shows("carried"))
        val to = over("up") - compose.onNodeWithTag("touchpad").fetchSemanticsNode().boundsInRoot.topLeft
        compose.onNodeWithTag("touchpad").performTouchInput { moveTo(to); up() }
        compose.waitForIdle()
        // A Roku names no show, so the app may ask which; either way it's the move, not a button press.
        wait("the move starts") { active == "up" || tvs.up.told.isNotEmpty() || compose.onAllNodes(hasText("Something else", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertFalse("OK wasn't held on the way", tvs.bed.told.any { "Select" in it })
    }
}
