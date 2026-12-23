package app.tvremote

import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.RoomGlance
import app.tvremote.ui.Guard
import app.tvremote.ui.MainActivity
import app.tvremote.ui.askPlan
import app.tvremote.ui.playWords
import app.tvremote.ui.stopWords
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The house asking before a TV is turned on, taken over or turned off, against Rokus that note what they're told. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp", application = HouseApp::class)
class HouseDrawerTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val tvs = RoomHouseTest.Tvs()
    @get:Rule(order = 2) val compose = createAndroidComposeRule<MainActivity>()
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub

    @Before fun atHome() { hub.pretendAt("home", true) }
    @After fun quiet() { Guard.pending.value = null; hub.launches.dismiss() }

    private fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(what: String, until: () -> Boolean) =
        runCatching { compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); until() } }.onFailure { throw AssertionError("Never happened: $what (active ${hub.activeTvId.value}, bed ${tvs.bed.told}, office ${tvs.office.told}, up ${tvs.up.told})", it) }
    private fun reads(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun press(label: String) = compose.onNode(hasText(label) and hasClickAction()).performClick()
    private fun told() = tvs.bed.told + tvs.office.told + tvs.up.told

    private val netflix = WatchOption("netflix", "Netflix", Services.byApiId("netflix"), "https://www.netflix.com/title/80057281", "subscription", null, true)
    private fun pressPlay() {
        compose.runOnUiThread { Guard.play(hub, "Play Dune", null as String?) { hub.watch(netflix, "Dune") } }
        wait("it asks") { shows("house-drawer") }
        compose.waitForIdle()
    }

    private fun bedroomOff() {
        tvs.bed.on = false
        compose.waitForIdle()
        wait("the Bedroom is known to be off") { hub.activeOn.value == false }
        tvs.bed.told.clear()
    }

    @Test fun turnsOnWhereYouAre() {
        bedroomOff()
        pressPlay()
        assertTrue(reads("Bedroom TV is off") && reads("It'll turn on and play Dune."))
        press("Turn on & play")
        wait("Netflix opens in the Bedroom") { tvs.bed.told.any { it.startsWith("/launch/12") } }
        wait("the house steps aside") { !shows("house-drawer") }
        assertEquals("bed", hub.activeTvId.value)
        assertEquals("only there", emptyList<String>(), tvs.office.told + tvs.up.told)
        assertEquals("once", 1, tvs.bed.told.count { it.startsWith("/launch/12") })
    }

    @Test fun anotherRoomIsOnlyChosenUntilYouSaySo() {
        bedroomOff()
        pressPlay()
        wait("Upstairs is known to be off") { compose.onNodeWithTag("ask-room-up").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty().contains("Off") }
        compose.onNodeWithTag("ask-room-up").performTouchInput { down(Offset(width / 2f, height * 0.7f)); up() }
        compose.waitForIdle()
        assertTrue("the words follow", reads("Upstairs TV is off"))
        assertEquals(true, compose.onNodeWithTag("ask-room-up").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        assertEquals("but you're still in the Bedroom", "bed", hub.activeTvId.value)
        assertEquals("and nothing was told a thing", emptyList<String>(), told())
        // Nothing is set up in the Living Room.
        compose.onNodeWithTag("ask-room-living").performTouchInput { down(center); up() }
        compose.waitForIdle()
        assertTrue("an empty room can't have it", reads("Upstairs TV is off"))
        press("Turn on & play")
        wait("it opens Upstairs") { tvs.up.told.any { it.startsWith("/launch/12") && "80057281" in it } }
        assertEquals("up", hub.activeTvId.value)
        assertEquals("and only there", emptyList<String>(), tvs.office.told + tvs.bed.told)
        wait("the house steps aside") { !shows("house-drawer") }
    }

    @Test fun everyWayOutChangesNothing() {
        bedroomOff()
        fun gone(how: String) {
            wait("$how puts it away") { !shows("house-drawer") }
            assertNull(Guard.pending.value)
            assertEquals("bed", hub.activeTvId.value)
            assertEquals(how, emptyList<String>(), told())
        }
        pressPlay()
        compose.onNodeWithTag("ask-room-up").performTouchInput { down(Offset(width / 2f, height * 0.7f)); up() }
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        gone("Back")
        pressPlay()
        compose.onNodeWithTag("house-drawer").performTouchInput { down(Offset(width / 2f, 50.dp.toPx())); up() }
        gone("a tap outside")
        pressPlay()
        compose.onNodeWithTag("ask-room-living").performTouchInput { down(center); repeat(12) { moveBy(Offset(0f, 20.dp.toPx())) }; up() }
        gone("a swipe down, even from a room")
        pressPlay()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Close") and hasClickAction()).performClick()
        gone("the X")
    }

    @Test fun somethingPlayingSaysWhatItInterrupts() {
        tvs.bed.app = "12" to "Netflix"
        compose.waitForIdle()
        wait("it's known") { hub.nowPlaying.value != null }
        tvs.bed.told.clear()
        pressPlay()
        assertTrue(reads("Netflix is playing") && reads("10:00 of 50:00 in Bedroom") && reads("Dune would replace it"))
        press("Keep watching")
        wait("it's left alone") { !shows("house-drawer") }
        assertEquals(emptyList<String>(), told())

        compose.runOnUiThread { Guard.check(hub, "Turn off", Guard.Kind.OFF) { hub.allOff() } }
        wait("turning off asks too") { shows("house-drawer") }
        assertTrue(reads("Turn it off anyway?"))
        assertFalse("about this room only", shows("ask-room-up"))
        press("Turn off")
        wait("the Bedroom goes off") { !tvs.bed.on }
        wait("the house steps aside") { !shows("house-drawer") }
        assertEquals("the others weren't touched", emptyList<String>(), tvs.office.told + tvs.up.told)
    }

    @Test fun theWordsFitWhatIsOn() {
        fun ask(now: DeviceHub.NowPlaying?, action: String = "Play Dune") = Guard.Pending(now, action, Guard.Kind.PLAY) {}
        val from = DeviceHub.NowPlaying("Apple TV", paused = false, app = "HBO Max", title = "The Pitt")
        playWords(ask(null, "Shuffle Cartoons"), "Office", true, RoomGlance(on = false), "Office").let {
            assertEquals("Office TV is off", it.title); assertEquals("It'll turn on and shuffle Cartoons.", it.line); assertEquals("Turn on & shuffle", it.primary)
        }
        playWords(ask(from), "Bedroom", true, RoomGlance(on = true, playing = from), "Bedroom").let {
            assertEquals("The Pitt (HBO Max) is playing", it.title); assertEquals("In Bedroom. Dune would replace it.", it.line); assertEquals("Keep watching", it.secondary)
        }
        playWords(ask(from), "Upstairs", false, RoomGlance(on = false), "Bedroom").let {
            assertEquals("It'll turn on and play Dune. The Pitt keeps playing in Bedroom.", it.line); assertNull(it.secondary)
        }
        playWords(ask(null), "Upstairs", false, RoomGlance(on = true, playing = from.copy(paused = true)), "Bedroom").let {
            assertEquals("The Pitt (HBO Max) is paused", it.title); assertEquals("Play here", it.primary)
        }
        // A stick that can't tell, or a room that didn't answer: no claim either way.
        assertEquals("Play upstairs", playWords(ask(null), "Upstairs", false, RoomGlance(on = null), "Bedroom").title)
        assertEquals("Play in Office", playWords(ask(null), "Office", false, null, "Bedroom").title)
        assertEquals("In Bedroom. This would take its place.", stopWords(Guard.Pending(from, "Switch to HDMI 2") {}, "Bedroom").line)
    }

    /** From one room to eight, on small and big phones, with either kind of navigation bar and long words. */
    @Test fun theHouseFitsBetweenItsWordsAndButtons() {
        val names = listOf("Living Room", "Bedroom", "Office", "Upstairs", "Kitchen", "Guest Room", "Garage", "Den")
        val u = 2.75f
        for (n in 1..8) for ((w, h) in listOf(360 to 640, 360 to 740, 411 to 860, 480 to 1000)) for (nav in listOf(16, 48)) for (words in listOf(92, 130)) {
            val at = "$n rooms on ${w}x$h, nav $nav, words $words"
            val foot = (nav + 86) * u
            val p = askPlan(names.take(n).map { it to it }, w * u, h * u, 28 * u, words * u, foot, u)
            assertEquals("$at: every room", n, p.house.rooms.size)
            assertTrue("$at: under the status bar", p.height <= (h - 28) * u)
            assertEquals("$at: buttons clear of the house", p.height - foot, p.house.ground, 1f)
            assertTrue("$at: the roof is under the words", p.house.ridge.y >= words * u - 1)
            for (r in p.house.rooms) {
                assertTrue("$at: ${r.name}'s TV is in its room", r.tv.height > 0 && r.room.inflate(1f).let { a: Rect -> a.contains(r.tv.topLeft) && a.contains(Offset(r.tv.right, r.tv.bottom)) })
                assertEquals("$at: a tap on ${r.name}'s TV picks it", r.id, p.house.at(r.tv.center)?.id)
            }
        }
    }
}
