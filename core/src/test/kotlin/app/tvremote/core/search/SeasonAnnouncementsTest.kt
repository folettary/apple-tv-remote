package app.tvremote.core.search

import app.tvremote.core.search.SeasonAnnouncements.Episode
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SeasonAnnouncementsTest {
    private val today = LocalDate.of(2026, 12, 16)
    private val aired = Episode(2, 8, today.minusMonths(6), aired = true)
    private val premiere = Episode(3, 1, today.plusMonths(4), aired = false)

    @Test fun alertsOnceWhenTheNextSeasonGainsItsFirstDate() {
        val baseline = SeasonAnnouncements.check(listOf(aired), null, today)!!
        assertEquals(setOf(2), baseline.knownSeasons)
        assertNull(baseline.announcement)

        val undated = SeasonAnnouncements.check(listOf(aired, premiere.copy(date = null)), baseline.knownSeasons, today)!!
        assertNull(undated.announcement)
        val dated = SeasonAnnouncements.check(listOf(aired, premiere), undated.knownSeasons, today)!!
        assertEquals(premiere, dated.announcement)

        val missing = SeasonAnnouncements.check(listOf(aired), dated.knownSeasons, today)!!
        val rescheduled = SeasonAnnouncements.check(listOf(aired, premiere.copy(date = today.plusMonths(5))), missing.knownSeasons, today)
        assertNull(rescheduled?.announcement)
    }

    @Test fun quietlySeedsDatesAlreadyListedAndIgnoresMidseasonDates() {
        val baseline = SeasonAnnouncements.check(listOf(aired, premiere), null, today)!!
        assertEquals(setOf(2, 3), baseline.knownSeasons)
        assertNull(baseline.announcement)
        val more = SeasonAnnouncements.check(listOf(aired, premiere.copy(season = 2, number = 9)), setOf(2), today)
        assertNull(more?.announcement)
    }

    @Test fun announcesAnEpisodeDateWithoutCallingItAPremiere() {
        val episode = premiere.copy(number = 2)
        val result = SeasonAnnouncements.check(listOf(aired, premiere.copy(date = null), episode), setOf(2), today)
        assertEquals(episode, result?.announcement)
        val withPremiere = SeasonAnnouncements.check(listOf(aired, episode, premiere.copy(date = today)), setOf(2), today)
        assertEquals(1, withPremiere?.announcement?.number)
    }

    @Test fun onlyAnnouncesASeasonThatHasYetToStart() {
        assertNull(SeasonAnnouncements.check(emptyList(), setOf(2), today))
        assertNull(SeasonAnnouncements.check(listOf(premiere), emptySet(), today)?.announcement)
        assertNull(SeasonAnnouncements.check(listOf(aired, premiere.copy(aired = true)), setOf(2), today)?.announcement)
    }
}
