package app.tvremote.core.search

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchedRemapTest {
    private fun ep(s: Int, n: Int, t: String?, d: String?) = EpisodeMatch.Ep(s, n, t, d?.let { LocalDate.parse(it) })

    @Test fun sameNumberingKeepsEveryMark() {
        val old = listOf(ep(1, 1, "Pilot", "2020-01-01"), ep(1, 2, "Two", "2020-01-08"))
        val new = listOf(ep(1, 1, "Pilot", "2020-01-01"), ep(1, 2, "Two", "2020-01-09"))
        val r = WatchedRemap.remap(setOf("S1E1", "S1E2", MOVIE), old, new)
        assertEquals(setOf("S1E1", "S1E2", MOVIE), r.watched)
        assertTrue(r.moved.isEmpty()); assertTrue(r.parked.isEmpty())
    }

    @Test fun renumberedSeasonsMoveByTitle() {
        // Futurama: the 2023 revival was S11 before (TVmaze), S8 on TMDB; S11 on TMDB is 2026.
        val old = listOf(ep(11, 1, "The Impossible Stream", "2023-07-24"), ep(11, 2, "Children of a Lesser Bog", "2023-07-31"))
        val new = listOf(
            ep(8, 1, "The Impossible Stream", "2023-07-24"), ep(8, 2, "Children of a Lesser Bog", "2023-07-31"),
            ep(11, 1, "Something Else", "2026-08-03"), ep(11, 2, "Another", "2026-08-03"),
        )
        val r = WatchedRemap.remap(setOf("S11E1", "S11E2"), old, new)
        assertEquals(setOf("S8E1", "S8E2"), r.watched)
        assertEquals(mapOf("S11E1" to "S8E1", "S11E2" to "S8E2"), r.moved)
    }

    @Test fun smallSpellingDifferencesStillMatch() {
        val old = listOf(ep(2, 10, "Put Your Head On My Shoulder", null))
        val new = listOf(ep(2, 13, "Put Your Head on My Shoulders", "2000-02-13"), ep(2, 10, "The Lesser of Two Evils", "2000-03-05"))
        assertEquals(mapOf("S2E10" to "S2E13"), WatchedRemap.remap(setOf("S2E10"), old, new).moved)
    }

    @Test fun titledEpisodeNeverPlacedByDateAlone() {
        // The old list paired one catalog's title with another's date: the date points at the
        // wrong episode, so with no title match the mark is set aside, not moved.
        val old = listOf(ep(6, 1, "Bender's Big Score - Part 1", "2010-06-24"))
        val new = listOf(ep(6, 1, "Rebirth", "2010-06-24"), ep(5, 1, "Crimes of the Hot", "2002-11-10"))
        val r = WatchedRemap.remap(setOf("S6E1"), old, new)
        assertEquals(emptySet(), r.watched)
        assertEquals(mapOf("S6E1" to "Bender's Big Score - Part 1"), r.parked)
    }

    @Test fun sameEpisodeListedTwiceMerges() {
        // The old list had the revival under two numberings (S9 and S12): both are one episode.
        val old = listOf(ep(9, 3, "Zapp Gets Canceled", "2024-08-12"), ep(12, 3, "Zapp Gets Canceled", "2024-08-12"))
        val new = listOf(ep(9, 3, "Zapp Gets Cancelled", "2024-08-12"))
        val r = WatchedRemap.remap(setOf("S9E3", "S12E3"), old, new)
        assertEquals(setOf("S9E3"), r.watched)
        assertTrue(r.parked.isEmpty())
    }

    @Test fun differentEpisodesLandingOnOneAreSetAside() {
        val old = listOf(ep(1, 1, "Episode 1", "2020-01-01"), ep(1, 2, "Episode 2", "2020-01-01"))
        // Only one episode out that day in the new list and the group sizes differ: can't tell.
        val new = listOf(ep(1, 1, "Episode 1", "2020-01-02"))
        val r = WatchedRemap.remap(setOf("S1E1", "S1E2"), old, new)
        assertEquals(setOf("S1E1"), r.watched)
        assertEquals(setOf("S1E2"), r.parked.keys)
    }

    @Test fun dropShowsMatchByPositionOnTheDay() {
        val old = (1..3).map { ep(1, it, "Episode $it", "2024-05-01") }
        val new = (1..3).map { ep(1, it, "Episode $it", "2024-04-30") }
        val r = WatchedRemap.remap(setOf("S1E2"), old, new)
        assertEquals(setOf("S1E2"), r.watched)
    }

    @Test fun markWithNoRecordStaysAsItIs() {
        val r = WatchedRemap.remap(setOf("S3E4"), emptyList(), listOf(ep(3, 4, "Anything", "2020-01-01")))
        assertEquals(setOf("S3E4"), r.watched)
        assertTrue(r.parked.isEmpty())
    }

    @Test fun ambiguousTitlesWithoutTieBreakAreSetAside() {
        val old = listOf(ep(1, 5, "Pilot", null))
        val new = listOf(ep(1, 1, "Pilot", "2001-01-01"), ep(2, 1, "Pilot", "2002-01-01"), ep(1, 5, "Other", "2001-02-01"))
        val r = WatchedRemap.remap(setOf("S1E5"), old, new)
        assertEquals(mapOf("S1E5" to "Pilot"), r.parked)
    }

    @Test fun findReturnsNullForUnknownTitle() {
        assertNull(EpisodeMatch.find(ep(1, 1, "Nothing Like It", null), listOf(ep(1, 1, "Pilot", null))))
    }

    @Test fun noMarkIsEverLost() {
        // Every input mark ends up kept, moved or set aside (and set-aside ones are reported).
        val old = listOf(ep(1, 1, "A", "2020-01-01"), ep(1, 2, "B", "2020-01-08"), ep(1, 3, "Gone", "2020-01-15"))
        val new = listOf(ep(1, 1, "A", "2020-01-01"), ep(2, 1, "B", "2020-01-08"), ep(1, 3, "Different", "2020-01-15"))
        val marks = setOf("S1E1", "S1E2", "S1E3", "S4E4")
        val r = WatchedRemap.remap(marks, old, new)
        val accounted = r.same + r.moved.keys + r.parked.keys
        assertEquals(marks, accounted)
    }

    @Test fun untitledAndTitledEntriesOfOneEpisodeMerge() {
        // The old list showed one episode twice: "Episode 17" (one catalog) and its real title
        // under another season number (the other catalog), both out the same day.
        val old = listOf(ep(6, 17, "Episode 17", "2011-07-07"), ep(8, 4, "Law & Oracle", null))
        val new = listOf(ep(6, 17, "Law and Oracle", "2011-07-07"))
        val r = WatchedRemap.remap(setOf("S6E17", "S8E4"), old, new)
        assertEquals(setOf("S6E17"), r.watched)
        assertTrue(r.parked.isEmpty())
    }

    @Test fun partAndContainedTitlesMatch() {
        val new = listOf(ep(4, 3, "Anthology of Interest II", "2002-01-06"), ep(7, 13, "The Futurama Holiday Spectacular", "2010-11-21"), ep(1, 1, "Space Pilot 3000", "1999-03-28"))
        assertEquals("S4E3", EpisodeMatch.find(ep(4, 3, "Anthology of Interest, Part II", null), new)?.key)
        assertEquals("S7E13", EpisodeMatch.find(ep(7, 13, "Holiday Spectacular", null), new)?.key)
    }

    @Test fun numberedPartsNeverSwap() {
        val new = listOf(ep(5, 1, "Career Day Part 2", "2024-01-10"), ep(4, 9, "Career Day Part 1", "2024-01-03"))
        assertEquals("S4E9", EpisodeMatch.find(ep(3, 1, "Career Day Part 1", null), new)?.key)
        assertNull(EpisodeMatch.find(ep(3, 1, "Bender's Game Part 3", null), listOf(ep(6, 9, "Bender's Game Part 1", null))))
    }

    private companion object { const val MOVIE = "MOVIE" }
}
