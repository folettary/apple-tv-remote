package app.tvremote.core.search

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamingDatesTest {
    private fun ep(s: Int, n: Int, t: String?, d: String?) = EpisodeMatch.Ep(s, n, t, d?.let(LocalDate::parse))

    @Test fun streamsTwoDaysBeforeBroadcast() {
        // Dexter: Resurrection, live data Dec 11 2026: TMDB has the Showtime Sunday, TVmaze the Paramount+ Friday.
        val tmdb = listOf(ep(2, 6, "Six", "2026-12-06"), ep(2, 7, "Seven", "2026-12-13"))
        val maze = listOf(ep(2, 6, "Six", "2026-12-04"), ep(2, 7, "Seven", "2026-12-11"))
        val r = StreamingDates.earlier(tmdb, maze)
        assertEquals(LocalDate.parse("2026-12-11"), r["S2E7"])
        assertEquals(LocalDate.parse("2026-12-04"), r["S2E6"])
    }

    @Test fun neverLater() {
        val tmdb = listOf(ep(1, 1, "Pilot", "2026-12-10"))
        val maze = listOf(ep(1, 1, "Pilot", "2026-12-11"))
        assertTrue(StreamingDates.earlier(tmdb, maze).isEmpty())
    }

    @Test fun neverFarOff() {
        // Ghosts, live data: TVmaze had a date weeks off. Not a streaming lead.
        val tmdb = listOf(ep(6, 3, "A", "2027-01-28"))
        val maze = listOf(ep(6, 3, "A", "2026-12-10"))
        assertTrue(StreamingDates.earlier(tmdb, maze).isEmpty())
    }

    @Test fun differentTitlesSameNumberNotMatched() {
        val tmdb = listOf(ep(3, 2, "The Heist", "2026-12-13"))
        val maze = listOf(ep(3, 2, "Something Else", "2026-12-11"))
        assertTrue(StreamingDates.earlier(tmdb, maze).isEmpty())
    }

    @Test fun matchedByTitleWhenNumberedDifferently() {
        val tmdb = listOf(ep(8, 1, "The Futurama Holiday Spectacular", "2026-12-13"))
        val maze = listOf(ep(11, 1, "The Futurama Holiday Spectacular", "2026-12-12"))
        assertEquals(LocalDate.parse("2026-12-12"), StreamingDates.earlier(tmdb, maze)["S8E1"])
    }

    @Test fun genericTitlesMatchOnlyBySameNumber() {
        val tmdb = listOf(ep(4, 5, "Episode 5", "2026-12-20"), ep(4, 6, "TBA", "2026-12-27"))
        val maze = listOf(ep(4, 5, "TBA", "2026-12-18"))
        val r = StreamingDates.earlier(tmdb, maze)
        assertEquals(LocalDate.parse("2026-12-18"), r["S4E5"])
        // One listed episode isn't enough to project the lead onto the rest.
        assertEquals(null, r["S4E6"])
    }

    @Test fun seasonLeadCarriesToEpisodesNotListedYet() {
        val tmdb = listOf(ep(4, 1, "A", "2026-11-22"), ep(4, 2, "B", "2026-11-29"), ep(4, 3, "C", "2026-12-06"))
        val maze = listOf(ep(4, 1, "A", "2026-11-20"), ep(4, 2, "B", "2026-11-27"))
        assertEquals(LocalDate.parse("2026-12-04"), StreamingDates.earlier(tmdb, maze)["S4E3"])
    }

    @Test fun mixedLeadsNotProjected() {
        val tmdb = listOf(ep(4, 1, "A", "2026-11-22"), ep(4, 2, "B", "2026-11-29"), ep(4, 3, "C", "2026-12-06"))
        val maze = listOf(ep(4, 1, "A", "2026-11-20"), ep(4, 2, "B", "2026-11-29"))
        val r = StreamingDates.earlier(tmdb, maze)
        assertEquals(LocalDate.parse("2026-11-20"), r["S4E1"])
        assertEquals(null, r["S4E3"])
    }

    @Test fun whichShowsAreChecked() {
        assertTrue(StreamingDates.worthChecking(listOf("Paramount+ with Showtime")))
        assertTrue(StreamingDates.worthChecking(listOf("Showtime", "Paramount+ with Showtime")))
        assertTrue(StreamingDates.worthChecking(listOf("AMC")))
        assertTrue(StreamingDates.worthChecking(emptyList()))
        assertEquals(false, StreamingDates.worthChecking(listOf("Netflix")))
        assertEquals(false, StreamingDates.worthChecking(listOf("Hulu", "Disney+")))
        assertEquals(false, StreamingDates.worthChecking(listOf("Paramount+")))
    }
}
