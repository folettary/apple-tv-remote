package app.tvremote

import app.tvremote.ui.HouseLook
import app.tvremote.ui.HouseMoment
import app.tvremote.ui.Season
import app.tvremote.ui.easter
import app.tvremote.ui.houseLook
import app.tvremote.ui.moonPhase
import app.tvremote.ui.sunTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.time.ZonedDateTime

/** Which look the house wears on which day, and where the sun is. */
class HouseCalendarTest {
    private val pacific = ZoneId.of("America/Los_Angeles")
    private fun look(y: Int, m: Int, d: Int, birthday: MonthDay? = null) = houseLook(LocalDate.of(y, m, d), birthday)

    @Test fun holidaysFallOnTheirDays() {
        assertEquals(HouseLook.CHRISTMAS, look(2026, 12, 22))
        assertEquals("the day after Thanksgiving", HouseLook.CHRISTMAS, look(2026, 11, 27))
        assertEquals(HouseLook.THANKSGIVING, look(2026, 11, 26))
        assertEquals(HouseLook.FALL, look(2026, 11, 18))
        assertEquals(HouseLook.WINTER, look(2026, 12, 27))
        assertEquals(HouseLook.NEW_YEAR, look(2026, 12, 31))
        assertEquals(HouseLook.NEW_YEAR, look(2027, 1, 1))
        assertEquals("the Super Bowl beats Valentine's when they share a day", HouseLook.GAME_DAY, look(2027, 2, 14))
        assertEquals(HouseLook.VALENTINE, look(2028, 2, 14))
        assertEquals(HouseLook.ST_PATRICK, look(2027, 3, 17))
        assertEquals(LocalDate.of(2027, 3, 28), easter(2027))
        assertEquals(LocalDate.of(2028, 4, 16), easter(2028))
        assertEquals(HouseLook.EASTER, look(2027, 3, 21))
        assertEquals(HouseLook.SPRING, look(2027, 3, 29))
        assertEquals(HouseLook.JULY_4, look(2027, 7, 4))
        assertEquals(HouseLook.SUMMER, look(2027, 7, 5))
        assertEquals(HouseLook.HALLOWEEN, look(2027, 10, 31))
        assertEquals(HouseLook.FALL, look(2027, 11, 1))
    }

    @Test fun aBirthdayWinsAndKeepsItsSeason() {
        assertEquals(HouseLook.BIRTHDAY, look(2026, 12, 25, MonthDay.of(12, 25)))
        assertEquals(HouseLook.CHRISTMAS, look(2026, 12, 24, MonthDay.of(12, 25)))
        assertEquals("a Feb 29 birthday in a plain year", HouseLook.BIRTHDAY, look(2027, 2, 28, MonthDay.of(2, 29)))
        assertEquals(Season.WINTER, HouseLook.BIRTHDAY.season(LocalDate.of(2027, 1, 9)))
        assertEquals(Season.SUMMER, HouseLook.BIRTHDAY.season(LocalDate.of(2027, 7, 9)))
    }

    @Test fun theSunRisesAndSetsAboutWhenItDoes() {
        fun near(what: String, want: Float, got: Float, by: Float = 15f) = assertTrue("$what: wanted about $want, got $got", kotlin.math.abs(want - got) < by)
        // San Francisco, Dec 22: 7:22 and 4:55. Jun 21: 5:48 and 8:35. The place is only the zone's middle.
        sunTimes(LocalDate.of(2026, 12, 22), pacific).let { (r, s) -> near("winter sunrise", 442f, r); near("winter sunset", 1015f, s) }
        sunTimes(LocalDate.of(2027, 6, 21), pacific).let { (r, s) -> near("summer sunrise", 348f, r); near("summer sunset", 1235f, s) }
        // A zone it doesn't know, and one where summer's sun barely sets.
        for (z in listOf("Europe/London", "Asia/Tokyo", "America/Anchorage")) for (m in 1..12) sunTimes(LocalDate.of(2027, m, 21), ZoneId.of(z)).let { (r, s) -> assertTrue("$z $m: $r to $s", s > r + 200) }
    }

    @Test fun dayIsLightAndNightIsDark() {
        fun at(h: Int, m: Int = 0) = HouseMoment(ZonedDateTime.of(2026, 12, 22, h, m, 0, 0, pacific), HouseLook.CHRISTMAS)
        assertEquals(1f, at(12).day, 0f); assertTrue(at(12).sunUp); assertTrue(at(12).darkWords)
        assertEquals("1:42 in the morning", 0f, at(1, 42).day, 0f); assertFalse(at(1, 42).sunUp); assertFalse(at(1, 42).darkWords)
        assertTrue("orange at sunset", at(16, 55).warm > 0.8f); assertTrue("not at noon", at(12).warm < 0.01f)
        for (h in 0..23) for (min in 0..59) at(h, min).let { assertTrue(it.way in 0f..1f && it.day in 0f..1f) }
    }

    @Test fun theMoonKeepsItsPhase() {
        assertEquals("full, Dec 24 2026", 0.5f, moonPhase(Instant.parse("2026-12-24T01:28:00Z")), 0.03f)
        val p = moonPhase(Instant.parse("2027-01-07T20:24:00Z"))
        assertTrue("new, Jan 7 2027: $p", p < 0.03f || p > 0.97f)
    }
}
