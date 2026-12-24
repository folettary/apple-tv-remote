package app.tvremote

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.EpisodeAt
import app.tvremote.core.search.Show
import app.tvremote.devices.SavedTitle
import app.tvremote.ui.ShowDetail
import app.tvremote.ui.PersonPage
import app.tvremote.ui.playChoices
import app.tvremote.devices.EpisodeItem
import app.tvremote.core.search.WatchOption
import app.tvremote.ui.TitleRef
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Opens real title pages (live TMDB data, as on the phone) for saved shows and movies, the
 * way tapping them in My List does, so a crash there fails the build instead of shipping.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h8000dp")
class TitlePageSmokeTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    @Test fun savedListFromBeforeYouTubeTvStillReads() {
        // A saved title exactly as builds before 170 wrote it (no recordsOnYttv).
        val old = """[{"id":"tv/1667","title":"Saturday Night Live","isSeries":true,"watched":["S51E1"],"numbering":1}]"""
        val list = Json { ignoreUnknownKeys = true }.decodeFromString<List<SavedTitle>>(old)
        assertEquals("tv/1667", list.single().id)
        assertFalse(list.single().recordsOnYttv)
    }

    private fun open(ref: TitleRef, waitFor: String) {
        org.robolectric.shadows.ShadowLog.stream = System.out
        val hub = app.hub
        // The data first, on its own, so a failure there shows its real error.
        if (ref.isSeries) {
            val d = kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(60_000) { hub.library.episodes(ref.id, ref.imdbId, ref.title) }
            }
            println("${ref.title}: ${d.episodes.size} episodes, channel=${d.recordChannel}, app=${d.streamApp}, next=${d.episodes.firstOrNull { !it.aired }}")
        }
        compose.setContent { ShowDetail(hub, ref) {} }
        try {
            compose.waitUntil(45_000) { compose.onAllNodesWithText(waitFor, substring = true).fetchSemanticsNodes().isNotEmpty() }
        } finally {
            println(compose.onRoot(useUnmergedTree = true).printToString(maxDepth = 30))
        }
        compose.waitForIdle()
    }

    private fun save(id: String, title: String, series: Boolean) =
        app.hub.library.add(Show(id = id, title = title, imdbId = null, showType = if (series) "series" else "movie"))

    @Test fun networkShowOnYouTubeTv() {
        save("tv/1667", "Saturday Night Live", true)
        open(TitleRef("tv/1667", "Saturday Night Live", null, null, true, 1975), "Season")
    }

    @Test fun networkShowRecordedOnYouTubeTv() {
        save("tv/1667", "Saturday Night Live", true)
        app.hub.library.setRecorded("tv/1667", true)
        open(TitleRef("tv/1667", "Saturday Night Live", null, null, true, 1975), "Season")
    }

    @Test fun streamingShow() {
        save("tv/66732", "Stranger Things", true)
        open(TitleRef("tv/66732", "Stranger Things", null, null, true, 2016), "Season")
    }

    /** Opened from a holiday filter, a show's page opens on its holiday episode, not on the next or newest one. */
    @Test fun showOpenedForItsChristmasEpisode() {
        open(TitleRef("tv/2316", "The Office", null, null, true, 2005, episode = EpisodeAt(2, 10), episodeWhy = "Christmas episode"), "Christmas episode")
        assertTrue(compose.onAllNodesWithText("Christmas Party", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("Latest episode", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun broadcastShowOnHulu() {
        save("tv/125935", "Abbott Elementary", true)
        open(TitleRef("tv/125935", "Abbott Elementary", null, null, true, 2021), "Season")
    }

    @Test fun movie() {
        save("movie/603", "The Matrix", false)
        open(TitleRef("movie/603", "The Matrix", null, null, false, 1999), "Matrix")
    }

    /** Title pages list the main cast (live TMDB), for movies and for shows across every season. */
    @Test fun castRowOnMovieAndShow() {
        open(TitleRef("movie/603", "The Matrix", null, null, false, 1999), "Keanu Reeves")
        val showCast = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(60_000) { app.hub.cast("tv/66732") } }
        println("Stranger Things cast: ${showCast.map { "${it.name} as ${it.character}" }}")
        assertTrue(showCast.any { it.name == "Millie Bobby Brown" })
    }

    /** An actor's page opens with their shows and movies (live TMDB), and the tabs filter them. */
    @Test fun actorPage() {
        val hub = app.hub
        val f = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(60_000) { hub.filmography(6384) } }!!
        println("${f.person.name}: ${f.credits.size} titles, newest ${f.credits.take(5).map { it.item.title ?: it.item.name }}")
        assertTrue(f.credits.any { it.item.title == "The Matrix" })
        assertTrue(f.credits.none { it.character.contains("Himself") })
        // Ended shows say when they ended (Ozark ran 2017 to 2022).
        assertEquals("2017–2022", kotlinx.coroutines.runBlocking { hub.runYears("tv/69740") })
        compose.setContent { PersonPage(hub, f.person, onOpen = {}, onClose = {}) }
        compose.waitUntil(30_000) { compose.onAllNodesWithText("The Matrix").fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("titles", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Shows").fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        compose.waitForIdle()
    }

    /** Searching a name lists the actor above the titles, from the same search. */
    @Test fun searchFindsActors() {
        val hits = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(60_000) { app.hub.search("keanu reeves") } }
        val people = app.hub.searchPeople("keanu reeves")
        println("People: ${people.map { it.name + " " + it.knownFor }}; titles: ${hits.map { it.show.title }}")
        assertEquals("Keanu Reeves", people.firstOrNull()?.name)
    }

    /**
     * Build 170 froze: every show's episode list was built on the screen's thread, and matching a
     * long show's episodes by title takes seconds. Loading must leave the screen's thread free.
     */
    @Test fun loadingEpisodesLeavesTheScreenThreadFree() {
        val shows = listOf("tv/615" to "Futurama", "tv/1667" to "Saturday Night Live", "tv/125935" to "Abbott Elementary", "tv/2224" to "The Daily Show")
        shows.forEach { (id, t) -> save(id, t, true) }
        val screen = java.util.concurrent.Executors.newSingleThreadExecutor()
        // Like Android's own check: how long a tap would wait for the screen's thread.
        val worstWaitMs = java.util.concurrent.atomic.AtomicLong(0)
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val probe = Thread {
            while (!done.get()) {
                val asked = System.nanoTime()
                runCatching { screen.submit { }.get() }
                val waited = (System.nanoTime() - asked) / 1_000_000
                worstWaitMs.accumulateAndGet(waited) { x, y -> maxOf(x, y) }
                Thread.sleep(50)
            }
        }.apply { isDaemon = true; start() }
        val wall = System.currentTimeMillis()
        kotlinx.coroutines.runBlocking(screen.asCoroutineDispatcher()) {
            kotlinx.coroutines.withTimeout(180_000) {
                kotlinx.coroutines.coroutineScope {
                    shows.map { (id, t) -> async { app.hub.library.episodes(id, null, t, refresh = true) } }
                        .forEach { val d = it.await(); println("${d.show.title}: ${d.episodes.size} episodes") }
                }
            }
        }
        done.set(true); probe.join()
        screen.shutdown()
        println("Loaded in ${System.currentTimeMillis() - wall} ms; the screen's thread was stuck for up to ${worstWaitMs.get()} ms at a time")
        org.junit.Assert.assertTrue("The screen's thread was stuck for ${worstWaitMs.get()} ms while episodes loaded", worstWaitMs.get() < 500)
    }

    /** Turning recording on moves the next episode to its TV day in My List at once, not hours later. */
    @Test fun recordingChangeReachesMyListAtOnce() {
        save("tv/1667", "Saturday Night Live", true)
        val lib = app.hub.library
        kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeout(90_000) {
                val before = lib.episodes("tv/1667", null, "Saturday Night Live")
                val next = before.episodes.first { !it.aired && it.tvChannel != null }
                println("Before: ${next.code} out ${next.airDate}, on TV ${next.tvDate}")
                val heard = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { lib.rebuilt.first { it == "tv/1667" } }
                lib.setRecorded("tv/1667", true)
                heard.await()
                val after = lib.cached("tv/1667")!!.episodes.first { it.key == next.key }
                println("After: ${after.code} out ${after.airDate}")
                assertEquals(next.tvDate, after.airDate)
            }
        }
    }

    /**
     * Ryan, Dec 11: YouTube TV is offered only for episodes that aired since you turned recording
     * on (it records from the day you add a show); older ones play on the streaming app. Flipping
     * the switch re-dates the loaded list at once, so the title page never shows the old day.
     */
    @Test fun recordingCountsFromTheDayYouTurnItOn() {
        save("tv/1667", "Saturday Night Live", true)
        val lib = app.hub.library
        kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeout(90_000) {
                val off = lib.episodes("tv/1667", null, "Saturday Night Live")
                val next = off.episodes.first { !it.aired && it.tvChannel != null }
                println("Off: ${next.code} out ${next.airDate}, TV ${next.tvDate}, streams ${next.streamDate}")
                assertEquals(next.streamDate, next.airDate)
                lib.setRecorded("tv/1667", true)
                // At once, from what was loaded: no waiting for the rebuild.
                val on = lib.cached("tv/1667")!!.episodes
                assertEquals(next.tvDate, on.first { it.key == next.key }.airDate)
                // Aired before recording started: streaming only, no YouTube TV. An airing counts by its
                // moment, so last night's late show (11:30 PM ET) can fall on today's date in UTC: only
                // listed days before yesterday are surely before the switch was flipped.
                val older = on.filter { it.tvDate != null && it.tvDate!!.isBefore(java.time.LocalDate.now().minusDays(1)) && it.playable }
                println("Older aired episodes: ${older.size}; with YouTube TV: ${older.count { e -> e.options.any { it.serviceId == "youtubetv" } }}")
                assertTrue(older.isNotEmpty())
                assertTrue(older.none { e -> e.options.any { it.serviceId == "youtubetv" } })
                lib.setRecorded("tv/1667", false)
                assertEquals(next.streamDate, lib.cached("tv/1667")!!.episodes.first { it.key == next.key }.airDate)
            }
        }
    }

    /** A recorded episode that's streaming too: Play offers both, the preferred first; otherwise no question. */
    @Test fun recordedAndStreamingAsksWhich() {
        fun opt(id: String, name: String) = WatchOption(id, name, null, "", "subscription", null, included = true)
        val yt = opt("youtubetv", "YouTube TV"); val pea = opt("peacock", "Peacock")
        val out = java.time.LocalDate.now().minusDays(1)
        val both = EpisodeItem(52, 7, "Ep", out, listOf(yt, pea))
        assertEquals(listOf(yt, pea), playChoices(both))
        assertEquals(listOf(pea, yt), playChoices(both.copy(options = listOf(pea, yt))))
        assertEquals(emptyList<Any>(), playChoices(both.copy(options = listOf(yt))))
        assertEquals(emptyList<Any>(), playChoices(both.copy(options = listOf(pea))))
        assertEquals(emptyList<Any>(), playChoices(both.copy(airDate = out.plusDays(5))))
    }
}
