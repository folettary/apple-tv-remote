package app.tvremote.devices

import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import app.tvremote.ui.startNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** A show you haven't watched any of starts at episode 1, not at the newest episode. */
class StartWatchingTest {
    private val disney = WatchOption("disney", "Disney+", Services.byApiId("disney"), "https://x/d", "subscription", null, true)

    private fun ep(season: Int, number: Int, daysAgo: Long, options: List<WatchOption> = listOf(disney)) =
        EpisodeItem(season, number, "Ep $number", LocalDate.now().minusDays(daysAgo), options)

    private fun status(eps: List<EpisodeItem>, watched: Int) = SeriesStatus(
        episodes = eps, latest = eps.lastOrNull { it.aired && it.playable }, nextUp = null, unwatched = emptyList(),
        upcoming = eps.firstOrNull { !it.aired }, released = true, ended = false, nextDate = null,
        watchedCount = watched, airedCount = eps.count { it.aired && it.playable }, release = null,
    )

    private val show = listOf(ep(0, 1, 900), ep(1, 1, 600), ep(1, 2, 593), ep(2, 1, 40), ep(2, 8, 5), ep(2, 9, -2))

    @Test fun notStartedStartsAtS1E1() {
        assertEquals("S1E1", status(show, watched = 0).start?.key)
    }

    @Test fun startedHasNoStart() {
        assertNull(status(show, watched = 1).start)
    }

    @Test fun firstPlayableWhenS1IsNowhere() {
        val eps = listOf(ep(1, 1, 600, options = emptyList()), ep(1, 2, 593), ep(2, 8, 5))
        assertEquals("S1E2", status(eps, watched = 0).start?.key)
    }

    @Test fun noteNamesTheNewest() {
        val st = status(show, watched = 0)
        assertEquals(true, startNote(st.start!!, st.latest).startsWith("Latest: S2 E8 · "))
    }

    @Test fun onlyOneEpisodeOutHasNoLatestLine() {
        val one = listOf(ep(1, 1, 0), ep(1, 2, -7))
        val st = status(one, watched = 0)
        assertEquals("Today", startNote(st.start!!, st.latest))
    }
}
