package app.tvremote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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
import app.tvremote.ui.MixPage
import app.tvremote.ui.MixRow
import app.tvremote.ui.PadDeal
import app.tvremote.ui.PadShuffle
import app.tvremote.ui.PadState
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
    private val mix = Shuffle.Mix("mix:1", "Family Guy & 3 more", listOf("Family Guy", "South Park", "The Simpsons", "Futurama").mapIndexed { i, t -> Shuffle.MixShow("tv/$i", null, t) })
    private fun run(doing: Doing, nextIn: Int? = null, blind: Boolean = false) = Shuffle.Run(mix, mix.shows[0], "home", doing, ep, "Disney+", nextIn, 0.55f, blind)

    private fun pad(r: Shuffle.Run, name: String = "${r.doing}") {
        val hub = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
        compose.setContent {
            TvRemoteTheme { Box(Modifier.background(Palette.Background).size(371.dp, 330.dp).testTag("pad")) { PadNowPlaying(playing, touch = 0f, room = padRoomFor(r)); PadShuffle(hub, r) } }
        }
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(1500)
        shot("pad-$name")
        val button = compose.onNodeWithTag("next-random").fetchSemanticsNode().boundsInRoot
        listOf("Family Guy: The Very", "${playing.subtitle} · Disney+", "-9:").forEach { t ->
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

    @Test fun whatsNextLeavesTheWordsAlone() {
        pad(run(Doing.ENDING, nextIn = 12).copy(next = Shuffle.Pick(mix.shows[1], ep.copy(season = 2, number = 3, title = "Chickenlover"))), "next")
        val card = compose.onNodeWithTag("up-next").fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithText("-9:", substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertFalse("the card covers the time left", card.overlaps(bar))
    }

    @Test fun stillWatching() {
        val hub = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
        compose.mainClock.autoAdvance = false
        compose.setContent { TvRemoteTheme { Box(Modifier.background(Palette.Background).size(371.dp, 330.dp)) { PadNowPlaying(playing.copy(paused = true), touch = 0f); PadShuffle(hub, run(Doing.STILL_THERE).copy(offAt = System.currentTimeMillis() + 600_000)) } } }
        compose.mainClock.advanceTimeBy(1500)
        shot("pad-still")
        compose.onNodeWithTag("keep-going").assertExists()
        assertTrue("one way on, not two", compose.onAllNodesWithTag("next-random").fetchSemanticsNodes().isEmpty())
    }

    @Test fun staticLandsOnTheEpisode() {
        val r = run(Doing.OPENING).copy(deal = 3, flipped = mix.shows.drop(1).map { Shuffle.Pick(it, ep.copy(title = "Another")) })
        compose.mainClock.autoAdvance = false
        compose.setContent { TvRemoteTheme { Box(Modifier.background(Palette.Background).size(371.dp, 330.dp)) { PadDeal(PadState.Deal(r, "Opening in Disney+…"), 0f, false, padRoomFor(r)) } } }
        compose.mainClock.advanceTimeBy(700)
        shot("deal-1")
        assertTrue("still flipping", compose.onAllNodesWithText("Family Guy", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        compose.mainClock.advanceTimeBy(3000)
        shot("deal-2")
        compose.onNodeWithText("Family Guy", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Opening in Disney+", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test fun theMixPageAndTheRow() = mixPage(1f)
    @Test fun theMixPageWithTheLargestText() = mixPage(2f)

    private fun mixPage(scale: Float) {
        val hub = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
        mix.shows.forEachIndexed { i, s -> hub.library.pretendEpisodes(s.id, s.title, (1..(if (i == 3) 0 else 120 * (i + 1))).map { n -> ep.copy(season = 1 + n / 20, number = n % 20 + 1, airDate = java.time.LocalDate.of(2020, 1, 1), options = listOf(option.copy(viaHulu = false, url = "https://www.disneyplus.com/play/$n", serviceId = "disney"))) }) }
        hub.shuffle.save(mix)
        compose.setContent { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(3f, scale)) { TvRemoteTheme { Column(Modifier.background(Palette.Background)) { Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) { MixRow(hub) }; MixPage(hub, mix) } } } }
        compose.waitUntil(10_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); compose.onAllNodesWithText("Shuffle 720 episodes").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        shot("mix-$scale")
        if (scale == 1f) compose.onNodeWithText("Not on this TV").assertExists()
        compose.onNodeWithTag("mix-new").assertExists()
        if (scale > 1f) hub.shuffle.delete(mix.id).also { compose.waitForIdle(); shot("mix-none"); compose.onNodeWithText("Random episodes of the shows you pick").assertExists() }
    }

    @Test fun aChristmasMix() {
        val hub = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
        val disney = option.copy(viaHulu = false, url = "https://www.disneyplus.com/play/1", serviceId = "disney")
        mix.shows.forEachIndexed { i, s -> hub.library.pretendEpisodes(s.id, s.title, (1..20).map { n -> ep.copy(season = 1, number = n, title = if (n <= i) "Christmas $n" else "Other $n", airDate = java.time.LocalDate.of(2020, 1, 1), options = listOf(disney)) }) }
        val c = Shuffle.Mix("mix:christmas", "Christmas cartoons", mix.shows, theme = Shuffle.CHRISTMAS, from = mix.id)
        hub.shuffle.save(mix); hub.shuffle.save(c)
        compose.setContent { TvRemoteTheme { Column(Modifier.background(Palette.Background)) { Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) { MixRow(hub) }; MixPage(hub, c) } } }
        compose.waitUntil(10_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); compose.onAllNodesWithText("Shuffle 6 episodes").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        shot("christmas-1")
        compose.onNodeWithText("None to play").assertExists()
        compose.onNodeWithText("1 episode").assertExists()
        compose.onNodeWithTag("mix-choices").performScrollToNode(androidx.compose.ui.test.hasText("Christmas ones"))
        compose.waitForIdle()
        shot("christmas-2")
        compose.onNodeWithText("All of them").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Shuffle 80 episodes").fetchSemanticsNodes().isNotEmpty() }
    }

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
