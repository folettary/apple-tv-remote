package app.tvremote

import android.os.Looper
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import app.tvremote.devices.EpisodeItem
import app.tvremote.devices.Shuffle
import app.tvremote.devices.Shuffle.Doing
import app.tvremote.ui.MainActivity
import app.tvremote.ui.jumpDetail
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Shuffling a show against a Roku that really plays: it opens a random episode, sees it end,
 * and opens another by itself. And the times it must keep its hands off the TV.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp", application = HouseApp::class)
class ShuffleTest {
    class Tv : ExternalResource() {
        lateinit var bed: FakeRoku
        /** When the episode that's on began, on this clock. */
        @Volatile var began = System.currentTimeMillis()
        override fun before() {
            // The show's art drifts across the pad for as long as it plays, so with motion on the page never goes idle.
            android.provider.Settings.Global.putFloat(ApplicationProvider.getApplicationContext<TvRemoteApp>().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            bed = FakeRoku("127.0.0.11", on = true)
            bed.at = { (System.currentTimeMillis() - began).coerceIn(0, LENGTH) to LENGTH }
            bed.onLaunch = { began = System.currentTimeMillis() }
        }
        override fun after() { bed.close() }
        /** Somebody skips to [left] ms before the end. */
        fun nearEnd(left: Long) { began = System.currentTimeMillis() - LENGTH + left }
    }

    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val tv = Tv()
    @get:Rule(order = 2) val compose = createAndroidComposeRule<MainActivity>()
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
    private val run get() = hub.shuffle.run.value
    private val launches get() = tv.bed.told.filter { it.startsWith("/launch/12") }

    private val eps = (1..12).map { n ->
        EpisodeItem(1, n, "Episode $n", LocalDate.of(2020, 1, n), listOf(WatchOption("netflix", "Netflix", Services.byApiId("netflix"), "https://www.netflix.com/watch/8000000$n", "subscription", null, true)))
    }

    @Before fun atHome() {
        hub.pretendAt("home", true)
        hub.library.pretendEpisodes("tv/66732", "Stranger Things", eps)
    }
    @After fun quiet() { hub.shuffle.end(); hub.launches.dismiss() }

    private fun wait(what: String, ms: Long = 40_000, until: () -> Boolean) =
        runCatching { compose.waitUntil(ms) { shadowOf(Looper.getMainLooper()).idle(); until() } }
            .onFailure { throw AssertionError("Never happened: $what (run $run, told ${tv.bed.told}, playing ${hub.nowPlaying.value}, jumps ${hub.shuffle.jumps.value})", it) }

    private fun startAndPlay(): EpisodeItem {
        compose.waitForIdle()
        hub.shuffle.start("tv/66732", null, "Stranger Things")
        wait("the first one plays") { run?.doing == Doing.PLAYING }
        assertEquals(1, launches.size)
        return run!!.episode
    }

    @Test fun jumpsByItselfWhenAnEpisodeEnds() {
        val watchedBefore = hub.library.byId("tv/66732")!!.watched
        val first = startAndPlay()
        tv.nearEnd(20_000)
        wait("it counts down") { run?.doing == Doing.ENDING && run?.nextIn != null }
        wait("the next one is sent") { launches.size == 2 }
        val second = run!!.episode
        assertNotEquals("another episode", first.key, second.key)
        wait("and plays") { run?.doing == Doing.PLAYING }
        val j = hub.shuffle.jumps.value.first()
        assertEquals("end", j.why)
        assertEquals(first.code, j.from); assertEquals(second.code, j.to)
        assertTrue("it says how it went: ${jumpDetail(j)}", j.tookMs != null && "Jumped by itself at" in jumpDetail(j))
        assertTrue("it cut off little: ${j.positionMs}", j.positionMs!! > LENGTH - 12_000)
        assertEquals("nothing is marked watched", watchedBefore, hub.library.byId("tv/66732")!!.watched)
        assertFalse("nothing else was pressed: ${tv.bed.told}", tv.bed.told.any { it.startsWith("/keypress") })
    }

    @Test fun theButtonOnThePadGivesAnother() {
        val first = startAndPlay()
        wait("the button is on the pad") { compose.onAllNodes(hasTestTag("next-random")).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(1300)
        compose.onNodeWithTag("next-random").performClick()
        wait("another one is sent") { launches.size == 2 }
        assertNotEquals(first.key, run!!.episode.key)
        assertEquals("pressed", hub.shuffle.jumps.value.first().why)
        assertFalse("the press wasn't also OK on the TV: ${tv.bed.told}", tv.bed.told.any { it.startsWith("/keypress") })
    }

    @Test fun aTvTurnedOffStaysOff() {
        startAndPlay()
        tv.bed.on = false
        wait("the shuffle ends") { run == null }
        Thread.sleep(3000)
        assertEquals(1, launches.size)
        assertFalse("not turned back on: ${tv.bed.told}", tv.bed.told.any { "Power" in it })
    }

    @Test fun anotherRoomIsLeftAlone() {
        startAndPlay()
        hub.switchTo("off"); compose.waitForIdle()
        assertNull("no button in another room", hub.shuffle.here)
        tv.nearEnd(3_000)
        Thread.sleep(9000)
        assertEquals("nothing sent while you're in another room", 1, launches.size)
    }

    @Test fun playingSomethingElseEndsIt() {
        startAndPlay()
        hub.watch(eps[0].options[0], "The Matrix")
        assertNull(run)
    }

    private companion object { const val LENGTH = 22 * 60_000L }
}
