package app.tvremote.core.search

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AirTimesTest {
    private val la = ZoneId.of("America/Los_Angeles")
    private val ny = ZoneId.of("America/New_York")
    private val sat = LocalDate.of(2026, 12, 12)

    private fun at(date: LocalDate, h: Int, m: Int, zone: ZoneId): Instant = ZonedDateTime.of(date, java.time.LocalTime.of(h, m), zone).toInstant()

    @Test fun snlIsLiveSoPacificSeesItAt829() {
        val live = AirTimes.isLive("Saturday Night Live", "Variety")
        assertEquals(at(sat, 20, 29, la), AirTimes.tvAt(sat, "23:29", "America/New_York", live, la))
    }

    @Test fun primeTimeIsTapeDelayedOutWest() {
        assertEquals(at(sat, 22, 0, la), AirTimes.tvAt(sat, "22:00", "America/New_York", live = false, local = la))
    }

    @Test fun easternViewerGetsTheListedTime() {
        assertEquals(at(sat, 22, 0, ny), AirTimes.tvAt(sat, "22:00", "America/New_York", live = false, local = ny))
    }

    @Test fun unknownTvTimeIs9pmLocal() {
        assertEquals(at(sat, 21, 0, la), AirTimes.tvAt(sat, null, null, false, la))
        assertEquals(at(sat, 21, 0, la), AirTimes.tvAt(sat, "", "America/New_York", false, la))
    }

    @Test fun paramountDropsAtMidnightEasternWhichIs9pmPacificTheNightBefore() {
        val fri = LocalDate.of(2026, 12, 11)
        assertEquals(at(fri.minusDays(1), 21, 0, la), AirTimes.streamAt(fri, "paramount", local = la))
    }

    @Test fun netflixDropsAtMidnightPacific() {
        assertEquals(at(sat, 0, 0, la), AirTimes.streamAt(sat, "netflix", local = la))
    }

    @Test fun appleIsMidnightUtcAfterTheListedEvening() {
        val thu = LocalDate.of(2026, 12, 10)
        assertEquals(Instant.parse("2026-12-11T00:00:00Z"), AirTimes.streamAt(thu, "apple", local = la))
    }

    @Test fun nextDayPartnerIs6amPacific() {
        val sun = sat.plusDays(1)
        assertEquals(at(sun, 6, 0, la), AirTimes.streamAt(sun, "peacock", nextDayGuess = true, local = la))
    }

    @Test fun sameDayStreamingStartsWithTheTvAiring() {
        val tv = at(sat, 21, 0, ny)
        assertEquals(tv, AirTimes.streamAt(sat, "hbo", tvAt = tv, local = la))
    }

    @Test fun yourTimeWinsOverEverything() {
        val fri = LocalDate.of(2026, 12, 11)
        assertEquals(at(fri.minusDays(1), 21, 0, la), AirTimes.streamAt(fri, "netflix", overrideMinutes = -180, learnedMinutes = 600, local = la))
    }

    @Test fun yourTimeIsTheClockTimeWhenTheClocksChange() {
        for (sunday in listOf(LocalDate.of(2027, 1, 3), LocalDate.of(2027, 3, 14), LocalDate.of(2027, 11, 7)))
            assertEquals(at(sunday, 17, 0, la), AirTimes.streamAt(sunday, "hbo", overrideMinutes = 17 * 60, local = la))
    }

    @Test fun learnsAConsistentDropTimeAndTakesTheEarliest() {
        val days = (0 until 4).map { LocalDate.of(2026, 11, 13).plusWeeks(it.toLong()) }
        // Seen 9:05-9:40 PM Pacific the night before each listed Friday.
        val seen = listOf(5, 20, 40, 12).mapIndexed { i, m -> days[i] to at(days[i].minusDays(1), 21, m, la) }
        assertEquals(-180, AirTimes.learn(seen, la))
    }

    @Test fun ignoresOldCatalogSightingsAndScatter() {
        val d = LocalDate.of(2026, 11, 13)
        // Seen months later (catalog added the show) and scattered times: nothing to learn.
        val seen = listOf(d to at(d.plusMonths(2), 9, 0, la), d.plusWeeks(1) to at(d.plusWeeks(1), 1, 0, la), d.plusWeeks(2) to at(d.plusWeeks(2), 9, 0, la))
        assertNull(AirTimes.learn(seen, la))
    }

    @Test fun learnedTimeOnlyEverMovesItEarlier() {
        val tue = LocalDate.of(2026, 12, 15)
        // Peacock's NBC shows: the catalog's 7:38 AM check-in is not the drop time.
        assertEquals(at(tue, 6, 0, la), AirTimes.streamAt(tue, "peacock", nextDayGuess = true, learnedMinutes = 7 * 60 + 38, local = la))
        // Learned earlier than the usual 6 AM: used.
        assertEquals(at(tue, 3, 0, la), AirTimes.streamAt(tue, "peacock", nextDayGuess = true, learnedMinutes = 180, local = la))
    }

    @Test fun learnedTimeIsOnTheHalfHour() {
        val days = (0 until 3).map { LocalDate.of(2026, 11, 17).plusWeeks(it.toLong()) }
        val seen = listOf(38, 50, 45).mapIndexed { i, m -> days[i] to at(days[i], 3, m, la) }
        assertEquals(3 * 60 + 30, AirTimes.learn(seen, la))
    }

    @Test fun labels() {
        assertEquals("9 PM the night before", AirTimes.label(-180))
        assertEquals("12 AM", AirTimes.label(0))
        assertEquals("8:30 AM", AirTimes.label(510))
    }
}
