package app.tvremote

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.devices.NowPlayingName
import app.tvremote.ui.AWAKE
import app.tvremote.ui.DeviceState
import app.tvremote.ui.PadOff
import app.tvremote.ui.PadProblem
import app.tvremote.ui.PadState
import app.tvremote.ui.Palette
import app.tvremote.ui.RoomOff
import app.tvremote.ui.Tone
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.leftText
import app.tvremote.ui.phrase
import app.tvremote.ui.roomOff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The off remote (Ryan, Dec 21: "polish the Off TV state"; build 453 showed a flat card with
 * "The Apple TV is asleep"). When the whole room is off the pad speaks for the room, says which
 * devices a tap turns on, shows what last played there with Turn on & resume, and while things
 * turn on it ticks off each device. Pictures go to build/clip-guard and the log (IMG lines).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = StartingPadApp::class)
class OffPadTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    private val standby = DeviceState(Tone.ASLEEP, "Standby")
    private val asleep = DeviceState(Tone.ASLEEP, "Asleep")
    private val waking = DeviceState(Tone.BUSY, "Waking…")
    private val on = DeviceState(Tone.ON, "On", "HDMI 1")

    private fun show(s: PadState.Off, tag: String) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TvRemoteTheme { Box(Modifier.size(371.dp, 560.dp).testTag("pad")) { PadOff(app.hub, s, touch = 0f, compact = false) } }
        }
        compose.mainClock.advanceTimeBy(1500)
        shot(tag)
    }

    private fun hasText(t: String) = compose.onAllNodesWithText(t, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun wholeRoomOffSpeaksForTheRoom() {
        val s = PadState.Off("Apple TV", asleep, busy = false, room = RoomOff("Living Room", listOf("TV" to standby, "Apple TV" to asleep)))
        assertTrue(s.roomOff)
        show(s, "off-room")
        assertTrue("Title names the room", hasText("Living Room is off"))
        assertTrue("Says what a tap turns on", hasText("Hold anywhere to turn on the TV and Apple TV."))
        assertTrue("Kicker", hasText("ALL ASLEEP"))
        assertFalse("Not just the Apple TV any more", hasText("The Apple TV is asleep"))
        assertTrue("The power button", compose.onAllNodesWithTag("off-orb", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun oneDeviceAsleepKeepsItsOwnWords() {
        val s = PadState.Off("Apple TV", asleep, busy = false)
        assertFalse("Only the Apple TV: the buttons stay", s.roomOff)
        show(s, "off-device")
        assertTrue(hasText("The Apple TV is asleep"))
    }

    @Test fun lastWatchedHereOffersResumeOnlyFromMyList() {
        val last = NowPlayingName(
            device = "Apple TV", app = "Apple TV+", title = "A Show Not In My List", subtitle = "S2 E7 · Chikhai Bardo",
            durationMs = 50 * 60_000L, artworkUrl = null, wideArtUrl = null, savedAt = System.currentTimeMillis(), positionMs = 32 * 60_000L,
        )
        show(PadState.Off("Apple TV", asleep, busy = false, room = RoomOff("Living Room", listOf("TV" to standby, "Apple TV" to asleep), last)), "off-last")
        assertTrue("The title", hasText("A Show Not In My List"))
        assertTrue("Episode, time left and app", hasText("S2 E7 · 18 min left · Apple TV+"))
        assertTrue("Kicker", hasText("LAST WATCHED HERE"))
        assertFalse("Not in My List: no Resume (a hold still turns it on)", hasText("Turn on & resume"))
    }

    @Test fun turningOnTicksOffEachDevice() {
        show(PadState.Off("Apple TV", waking, busy = true, room = RoomOff("Living Room", listOf("TV" to on, "Apple TV" to waking))), "off-turning-on")
        assertTrue(hasText("TURNING ON"))
        assertTrue(hasText("TV is on"))
        assertTrue(hasText("Waking the Apple TV"))
    }

    /** Told to turn off, until the devices say they are: not "is off" yet, and no Turn on & resume. */
    @Test fun turningOffSaysSoUntilItIs() {
        show(PadState.Off("Apple TV", asleep, busy = false, room = RoomOff("Living Room", listOf("TV" to on, "Apple TV" to asleep)), leaving = true), "off-leaving")
        assertTrue(hasText("TURNING OFF"))
        assertTrue(hasText("Living Room"))
        assertFalse("Not off yet", hasText("is off"))
    }

    /** A stick can say it's awake, never that its TV is on. */
    @Test fun aStickIsAwakeNotOn() {
        show(PadState.Off("Roku", waking, busy = true, room = RoomOff("Tom House", listOf("Roku" to DeviceState(Tone.ON, AWAKE)))), "off-stick")
        assertTrue(hasText("Roku is awake"))
        assertFalse(hasText("Roku is on"))
    }

    /** Not answering: look for it or turn it on; while the app looks, it says so. */
    @Test fun notAnsweringOffersLookAgainThenSaysItsLooking() {
        val flow = app.hub.javaClass.getDeclaredField("_looking").apply { isAccessible = true }.get(app.hub) as kotlinx.coroutines.flow.MutableStateFlow<Boolean>
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TvRemoteTheme {
                Box(Modifier.size(371.dp, 560.dp)) {
                    PadProblem(app.hub, PadState.Problem("Roku", "The Roku isn't answering", "The Roku didn't answer. Check that it's plugged in and on this Wi-Fi.", Palette.Amber, blocked = false, quiet = true), 0f, false, 0.dp)
                }
            }
        }
        compose.mainClock.advanceTimeBy(1500)
        shot("quiet")
        assertTrue(hasText("The Roku isn't answering") && hasText("Look again") && hasText("Turn on"))
        flow.value = true
        repeat(5) { compose.waitForIdle(); compose.mainClock.advanceTimeBy(300) }
        shot("quiet-looking")
        assertTrue(hasText("Looking for the Roku…"))
        assertFalse("One search at a time", hasText("Look again"))
        flow.value = false
    }

    /** Holding the pad charges the button: its rim fills with light before anything turns on. */
    @Test fun holdingChargesTheButton() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TvRemoteTheme {
                Box(Modifier.size(371.dp, 560.dp)) {
                    PadOff(app.hub, PadState.Off("Apple TV", asleep, busy = false, room = RoomOff("Living Room", listOf("TV" to standby, "Apple TV" to asleep))), touch = 1f, compact = false, hold = 0.6f)
                }
            }
        }
        compose.mainClock.advanceTimeBy(1000)
        shot("off-holding")
        assertTrue("The charge ring shows", compose.onAllNodesWithTag("off-hold", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun words() {
        assertEquals("the Roku", phrase(listOf("Roku")))
        assertEquals("the TV and Apple TV", phrase(listOf("TV", "Apple TV")))
        assertEquals("the TV, Vizio and Fire TV", phrase(listOf("TV", "Vizio", "Fire TV")))
        assertEquals("18 min left", leftText(18))
        assertEquals("1 h 12 min left", leftText(72))
    }

    @Test fun savedNameKnowsEpisodeAndTimeLeft() {
        val n = NowPlayingName("Apple TV", "Apple TV+", "Severance", "S2 E7 · Chikhai Bardo", 3_000_000, null, null, 1L, positionMs = 1_920_000)
        assertEquals(2 to 7, n.episode)
        assertEquals(18L, n.minutesLeft)
        assertEquals(n, NowPlayingName.decode(n.encode()))
        assertNull("A movie has no episode", n.copy(subtitle = null).episode)
        assertNull("Live has no time left", n.copy(live = true).minutesLeft)
        assertEquals(true, NowPlayingName.decode(n.copy(live = true).encode())?.live)
    }

    private fun shot(tag: String) = runCatching {
        val view = (compose as? androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>)?.activity?.window?.decorView?.rootView ?: return@runCatching
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        val small = android.graphics.Bitmap.createScaledBitmap(bmp, bmp.width / 3, bmp.height / 3, true)
        val out = java.io.ByteArrayOutputStream()
        small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out)
        java.io.File("build/clip-guard").apply { mkdirs() }.resolve("$tag.jpg").writeBytes(out.toByteArray())
        println("IMG $tag ${android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)}")
    }.onFailure { println("OFFPAD $tag: no picture ($it)") }
}
