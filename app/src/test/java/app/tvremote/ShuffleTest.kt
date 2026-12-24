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

    private val mix = Shuffle.Mix("mix:1", "Cartoons", listOf(Shuffle.MixShow("tv/66732", null, "Stranger Things"), Shuffle.MixShow("tv/2", null, "Made-up Show")))

    /** The other show's episodes have their own links, so what the TV was told says which show it was. */
    private fun twoShows() = hub.library.pretendEpisodes("tv/2", "Made-up Show", eps.map { e -> e.copy(title = "Other ${e.number}", options = e.options.map { it.copy(url = it.url.replace("8000000", "9000000")) }) })

    @Test fun aMixGoesAcrossShowsAndYouCanChangeWhatsNext() {
        twoShows()
        compose.waitForIdle()
        hub.shuffle.save(mix)
        hub.shuffle.start(mix)
        wait("the first one plays") { run?.doing == Doing.PLAYING }
        assertEquals("the ones flipped past aren't the one you get", 0, run!!.flipped.count { it.show == run!!.show && it.episode.key == run!!.episode.key })
        tv.nearEnd(24_000)
        wait("it says what's next") { run?.doing == Doing.ENDING && run?.next != null && compose.onAllNodes(hasTestTag("up-next")).fetchSemanticsNodes().isNotEmpty() }
        val next = run!!.next!!
        compose.onNodeWithTag("another").performClick()
        wait("another one is next") { run?.next != null && run?.next != next }
        val chosen = run!!.next!!
        wait("it's sent") { launches.size == 2 }
        assertEquals("what it said is what comes on", chosen.show to chosen.episode.key, run!!.show to run!!.episode.key)
        assertTrue("from the right show: ${launches[1]}", (if (chosen.show.id == "tv/2") "9000000" else "8000000") in launches[1])
        assertEquals(listOf(mix), hub.shuffle.mixes.value)
    }

    /** Two of the made-up show's are Christmas ones; the other show has one. */
    private fun christmas() {
        hub.library.pretendEpisodes("tv/66732", "Stranger Things", eps.map { if (it.number == 3) it.copy(title = "A Strange Christmas") else it })
        hub.library.pretendEpisodes("tv/2", "Made-up Show", eps.map { e -> e.copy(title = "Other ${e.number}", summary = "Santa is missing.".takeIf { e.number in 5..6 }, airDate = LocalDate.of(2020, 12, e.number), options = e.options.map { it.copy(url = it.url.replace("8000000", "9000000")) }) })
        hub.cartoons["tv/66732"] = true; hub.cartoons["tv/2"] = true
    }
    private fun made() = kotlinx.coroutines.runBlocking { hub.shuffle.makeChristmasMix() }

    @Test fun aChristmasMixIsMadeFromTheCartoonsInYours() {
        christmas()
        compose.waitForIdle()
        val live = Shuffle.MixShow("tv/3", null, "Not a Cartoon")
        val unknown = Shuffle.MixShow("made-up/4", null, "Who Knows")
        hub.shuffle.save(mix.copy(shows = mix.shows + live + unknown))
        hub.cartoons["tv/3"] = false
        made()
        assertEquals("not until every show is looked up", 1, hub.shuffle.mixes.value.size)
        hub.cartoons["made-up/4"] = false
        made()
        val c = hub.shuffle.mixes.value.first { it.theme == Shuffle.CHRISTMAS }
        assertEquals(mix.shows, c.shows)
        assertEquals(listOf(1, 2), kotlinx.coroutines.runBlocking { c.shows.map { hub.shuffle.count(it, c.theme) } })
        // It follows yours.
        hub.cartoons["tv/5"] = true
        val more = Shuffle.MixShow("tv/5", null, "Another Cartoon")
        hub.shuffle.save(mix.copy(shows = listOf(mix.shows[1], live, more)))
        wait("the same shows change") { hub.shuffle.mixes.value.first { it.id == c.id }.shows == listOf(mix.shows[1], more) }
        hub.shuffle.delete(c.id)
        made()
        assertTrue("deleted, it stays deleted", hub.shuffle.mixes.value.none { it.theme != null })
    }

    @Test fun onlyChristmasEpisodesComeOnAndAllOfThemBeforeOneAgain() {
        christmas()
        compose.waitForIdle()
        hub.shuffle.save(mix)
        made()
        hub.shuffle.start(hub.shuffle.mixes.value.first { it.theme == Shuffle.CHRISTMAS })
        val seen = mutableListOf<String>()
        for (n in 1..3) {
            wait("number $n plays") { launches.size == n && run?.doing == Doing.PLAYING }
            seen += run!!.show.id + run!!.episode.key
            Thread.sleep(1300)
            if (n < 3) hub.shuffle.next()
        }
        assertEquals(setOf("tv/66732S1E3", "tv/2S1E5", "tv/2S1E6"), seen.toSet())
    }

    @Test fun keepingWhatsOnLeavesItAlone() {
        startAndPlay()
        tv.nearEnd(20_000)
        wait("there's a choice") { compose.onAllNodes(hasTestTag("keep")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("keep").performClick()
        wait("it's kept") { run?.doing == Doing.KEPT }
        // The app goes on to the next one in order.
        Thread.sleep(16_000); tv.began = System.currentTimeMillis(); Thread.sleep(8_000)
        assertEquals("nothing more is sent", 1, launches.size)
        compose.onNodeWithTag("next-random").performClick()
        wait("back to random") { launches.size == 2 }
        assertFalse("no OK on the TV: ${tv.bed.told}", tv.bed.told.any { it.startsWith("/keypress") })
    }

    @Test fun aMixIsMadeAndSaved() {
        twoShows()
        compose.waitForIdle()
        app.tvremote.ui.MixMaker.open(Shuffle.Mix("show:tv/2", "Made-up Show", listOf(mix.shows[1])))
        wait("the page opens") { compose.onAllNodes(hasTestTag("mix-show-tv/66732")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("mix-show-tv/66732").performClick()
        compose.onNodeWithTag("mix-save").performClick()
        val m = hub.shuffle.mixes.value.single()
        assertEquals("Made-up Show & Stranger Things", m.name)
        assertEquals(listOf("tv/2", "tv/66732"), m.shows.map { it.id })
        assertEquals("kept for next time", listOf(m), Shuffle(hub, ApplicationProvider.getApplicationContext()).mixes.value)
        assertTrue("nothing sent to the TV by saving", launches.isEmpty())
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
