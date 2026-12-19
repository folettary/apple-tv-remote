package app.tvremote.devices

import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Moving what's playing to another room: reading the episode, picking the app, the My List guess. */
class RoomMoveTest {
    private fun opt(id: String, included: Boolean = true, viaHulu: Boolean = false) =
        WatchOption(id, Services.byApiId(id)?.displayName ?: id, Services.byApiId(id), "https://x/$id", "subscription", null, included, viaHulu)

    @Test fun readsTheEpisodeLine() {
        assertEquals(1 to 3, RoomMove.parseEpisode("S1 E3 · Reckoning"))
        assertEquals(12 to 10, RoomMove.parseEpisode("S12E10"))
        assertNull(RoomMove.parseEpisode("Reckoning"))
    }

    @Test fun samePlaysOnTheSameApp() {
        val o = listOf(opt("hbo"), opt("disney"))
        assertEquals("disney", RoomMove.pick(o, "disney")?.serviceId)
    }

    @Test fun otherwiseYourFirstApp() {
        val o = listOf(opt("prime", included = false), opt("peacock"))
        assertEquals("peacock", RoomMove.pick(o, "netflix")?.serviceId)
        assertEquals("peacock", RoomMove.pick(o, null)?.serviceId)
    }

    @Test fun huluTitlesCountAsDisney() {
        assertEquals(true, RoomMove.sameService(opt("hulu", viaHulu = true), "disney"))
    }

    @Test fun guessesTheLastWatchedFirst() {
        val a = SavedTitle("1", "Andor", isSeries = true, watched = setOf("S1E1"), lastWatchedAt = 100)
        val b = SavedTitle("2", "The Bear", isSeries = true, watched = setOf("S1E1"), lastWatchedAt = 300)
        val never = SavedTitle("3", "Severance", isSeries = true)
        val movie = SavedTitle("5", "Inside Out 2", lastWatchedAt = 200)
        val seenMovie = SavedTitle("4", "Dune", watched = setOf(MOVIE_KEY), lastWatchedAt = 500)
        val now = 10L * 24 * 3600_000L
        assertEquals(listOf("The Bear", "Inside Out 2", "Andor"), RoomMove.guessOrder(listOf(a, b, never, seenMovie, movie), now).map { it.title })
    }

    @Test fun aMovieJustMarkedWatchedStillCounts() {
        val now = 10L * 24 * 3600_000L
        val dune = SavedTitle("4", "Dune", watched = setOf(MOVIE_KEY), lastWatchedAt = now - 3600_000L)
        assertEquals(listOf("Dune"), RoomMove.guessOrder(listOf(dune), now).map { it.title })
    }

    @Test fun choiceDetail() {
        assertEquals("S1 E4", RoomMove.Choice("Andor", 1 to 4, true, opt("disney")).detail)
        assertEquals("Movie", RoomMove.Choice("Inside Out 2", null, false, opt("disney")).detail)
    }

    @Test fun guessIsTheNextEpisode() {
        val d = LocalDate.now().minusDays(30)
        val e1 = EpisodeItem(1, 1, "One", d, listOf(opt("disney")))
        val e2 = EpisodeItem(1, 2, "Two", d, listOf(opt("disney")))
        val st = SeriesStatus(
            episodes = listOf(e1, e2), latest = e2, nextUp = e2, unwatched = listOf(e2), upcoming = null,
            released = true, ended = false, nextDate = null, watchedCount = 1, airedCount = 2, release = null,
        )
        assertEquals("S1E2", RoomMove.guessEpisode(st)?.key)
        assertEquals("S1E2", RoomMove.guessEpisode(st.copy(nextUp = null, unwatched = emptyList(), watchedCount = 2))?.key)
    }

    @Test fun clock() {
        assertEquals("24:10", RoomMove.clock(24 * 60_000L + 10_000))
        assertEquals("1:02:03", RoomMove.clock(3723_000L))
    }
}
