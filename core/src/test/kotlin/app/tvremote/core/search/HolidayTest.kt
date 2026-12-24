package app.tvremote.core.search

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HolidayTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test
    fun eachHolidayIsPointedOutOnItsOwnDays() {
        val days = generateSequence(d("2026-12-01")) { it.plusDays(1) }.takeWhile { it < d("2027-12-01") }.toList()
        for (day in days) assertTrue(Holiday.entries.count { day in it.season(day.year) || day in it.season(day.year - 1) } <= 1, "$day")
        val count = days.groupingBy { Holiday.near(it) }.eachCount()
        assertEquals(mapOf(null to 242, Holiday.CHRISTMAS to 31, Holiday.NEW_YEAR to 6, Holiday.VALENTINE to 14, Holiday.EASTER to 15, Holiday.JULY_4 to 11, Holiday.HALLOWEEN to 31, Holiday.THANKSGIVING to 15), count)
        // At its ends.
        assertEquals(Holiday.THANKSGIVING, Holiday.near(d("2026-11-26")))
        assertEquals(Holiday.CHRISTMAS, Holiday.near(d("2026-11-27")))
        assertEquals(Holiday.CHRISTMAS, Holiday.near(d("2026-12-26")))
        assertEquals(Holiday.NEW_YEAR, Holiday.near(d("2027-01-01")))
        assertNull(Holiday.near(d("2027-01-02")))
        assertEquals(Holiday.EASTER, Holiday.near(d("2027-03-28")))
    }

    @Test
    fun theyComeInTheOrderTheyComeRound() {
        assertEquals(listOf("christmas", "newyear", "valentine", "easter", "july4", "halloween", "thanksgiving"), Holiday.inOrder(d("2026-12-24")).map { it.id })
        assertEquals("easter", Holiday.inOrder(d("2026-02-20")).first().id)
        // Just past, and still the one that's lit.
        assertEquals("christmas", Holiday.inOrder(d("2026-12-26")).first().id)
        assertEquals("newyear", Holiday.inOrder(d("2027-01-01")).first().id)
        assertEquals(1, Holiday.CHRISTMAS.daysUntil(d("2026-12-24")))
        assertEquals(0, Holiday.HALLOWEEN.daysUntil(d("2026-10-31")))
    }

    @Test
    fun anEpisodeSaysWhichHolidayItsFor() {
        assertTrue(Holiday.HALLOWEEN.says("Treehouse of Horror V", null))
        assertTrue(Holiday.HALLOWEEN.says("Louisween", "Louis wants the kids to trick-or-treat at home."))
        assertTrue(Holiday.THANKSGIVING.says("Slapsgiving", null))
        assertTrue(Holiday.VALENTINE.says("Galentine's Day", null))
        assertTrue(Holiday.VALENTINE.says("The Stalker", "A date on Valentine's Day goes wrong."))
        assertTrue(Holiday.JULY_4.says("Summer of 4 Ft. 2", "Marge packs for the Fourth of July."))
        assertTrue(Holiday.NEW_YEAR.says("The Limo", "On New Year's Eve, Ted rents a limo."))
        assertTrue(Holiday.CHRISTMAS.says("Christmas Party", null, d("2005-12-06"), "The Office"))
        // Words that mean something else, or nothing by themselves.
        assertFalse(Holiday.EASTER.says("Easter Island", "They find an Easter egg."))
        assertFalse(Holiday.NEW_YEAR.says("Red Envelopes", "The family gets together for Chinese New Year."))
        assertFalse(Holiday.VALENTINE.says("Pilot", "Detective Valentine finds a body."))
        assertFalse(Holiday.HALLOWEEN.says("Ghosts", "A costume goes missing.", d("2010-03-01")))
        assertTrue(Holiday.HALLOWEEN.says("Ghosts", "A costume goes missing.", d("2010-10-28")))
    }

    @Test
    fun looselyTaggedTitlesAreLeftOut() {
        fun movie(id: Int, title: String, about: String) = TmdbItem(id, "movie", title, overview = about)
        assertFalse(HolidayTitles.fits(Holiday.CHRISTMAS, movie(8844, "Jumanji", "Two siblings find an enchanted board game.")))
        assertTrue(HolidayTitles.fits(Holiday.CHRISTMAS, movie(562, "Die Hard", "John McClane fights terrorists.")))
        assertTrue(HolidayTitles.fits(Holiday.CHRISTMAS, movie(1, "Something", "They meet again on Christmas Eve.")))
        assertFalse(HolidayTitles.fits(Holiday.NEW_YEAR, movie(157354, "Fruitvale Station", "On New Year's Eve in 2008...")))
        // The same number is another title among shows.
        assertFalse(HolidayTitles.fits(Holiday.CHRISTMAS, TmdbItem(562, "tv", name = "Something else", overview = "A show.")))
    }

    @Test
    fun theListOfShowsReads() {
        val shows = HolidayTitles.shows
        assertEquals(shows.size, shows.map { it.id }.toSet().size)
        assertEquals(EpisodeAt(2, 10), shows.first { it.name == "The Office" }.episodes[Holiday.CHRISTMAS])
        for (h in Holiday.entries) assertTrue(shows.count { h in it.episodes } >= 4, h.id)
    }
}
