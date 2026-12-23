package app.tvremote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.EpisodeItem
import app.tvremote.devices.Shuffle
import app.tvremote.devices.Shuffle.Doing
import app.tvremote.ui.AppIconButton
import app.tvremote.ui.AppIcons
import app.tvremote.ui.HeroEpisode
import app.tvremote.ui.PadNowPlaying
import app.tvremote.ui.PadShuffle
import app.tvremote.ui.Palette
import app.tvremote.ui.ShuffleSheetBody
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.padRoomFor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The shuffle's buttons on the touchpad never cover what's playing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = StartingPadApp::class)
class ShuffleUiTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val option = WatchOption("hulu", "Hulu", Services.byApiId("hulu"), "https://www.hulu.com/watch/1", "subscription", null, true, viaHulu = true)
    private val ep = EpisodeItem(9, 14, "The Return of the King of the Hill Country Fair", null, listOf(option))
    private val playing = DeviceHub.NowPlaying(
        device = "Apple TV", paused = false, app = "Disney+", positionMs = 700_000, durationMs = 1_290_000,
        title = "Family Guy: The Very Long Title of a Show", subtitle = "S9 E14 · The Return of the King of the Hill Country Fair", canSeek = true,
    )
    private fun run(doing: Doing, nextIn: Int? = null, blind: Boolean = false) = Shuffle.Run("tv/1434", null, "Family Guy", "home", doing, ep, "Disney+", nextIn, 0.55f, blind)

    private fun pad(r: Shuffle.Run) {
        val hub = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
        compose.setContent {
            TvRemoteTheme { Box(Modifier.background(Palette.Background).size(371.dp, 330.dp).testTag("pad")) { PadNowPlaying(playing, touch = 0f, room = padRoomFor(r)); PadShuffle(hub, r) } }
        }
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(1500)
        shot("pad-${r.doing}")
        val button = compose.onNodeWithTag("next-random").fetchSemanticsNode().boundsInRoot
        listOf(playing.title!!, "${playing.subtitle} · Disney+", "-9:").forEach { t ->
            val words = compose.onNodeWithText(t, substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertFalse("\"$t\" is under the button: $words, $button", words.overlaps(button))
        }
    }

    /** Only with SHUFFLE_SHOTS=dir in the environment: pictures to look at. */
    private fun shot(name: String) {
        val dir = System.getenv("SHUFFLE_SHOTS") ?: return
        val v = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).let { androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).first().window.decorView }
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(b))
        java.io.File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun roundWhilePlaying() = pad(run(Doing.PLAYING))
    @Test fun countingDown() = pad(run(Doing.ENDING, nextIn = 12))
    @Test fun wideWhenItsUpToYou() = pad(run(Doing.DUE))
    @Test fun wideBackToTheShow() = pad(run(Doing.ASIDE))

    @Test fun besidePlayAndTheSheet() {
        val now = 1_797_987_866_055L
        compose.setContent {
            TvRemoteTheme {
                Column(Modifier.background(Palette.Background).width(411.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    HeroEpisode("LATEST EPISODE", ep, 0, shuffle = { AppIconButton(AppIcons.Shuffle, "Shuffle", Modifier.testTag("shuffle-start"), size = 52.dp, iconSize = 22.dp, background = Palette.SurfaceHighest) {} }) {}
                    ShuffleSheetBody(run(Doing.PLAYING), listOf(
                        Shuffle.Jump(now, "Living Room", "appletv", "S4 E2", "S9 E14", "Disney+", "Disney+", "end", 1_284_000, 1_290_000, false, 7_300),
                        Shuffle.Jump(now - 1_300_000, "Living Room", "appletv", "S12 E8", "S4 E2", "Disney+", "Disney+", "pressed", 400_000, 1_290_000, false, 6_100, 412_000),
                        Shuffle.Jump(now - 1_800_000, "Living Room", "appletv", null, "S12 E8", null, "Disney+", "start", tookMs = 9_000, neededPress = true),
                    )) {}
                }
            }
        }
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(1500)
        shot("sheet")
        val play = compose.onNodeWithText("Play on Hulu", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val shuffle = compose.onNodeWithTag("shuffle-start").fetchSemanticsNode().boundsInRoot
        assertFalse("Shuffle covers Play: $shuffle, $play", play.overlaps(shuffle))
        assertTrue("Both on one line", play.center.y in shuffle.top..shuffle.bottom)
    }
}
