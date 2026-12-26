package app.tvremote.core.search

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Finding a title's page in the Apple TV app (Dexter: Resurrection opened a search instead, Dec 26). */
class ApplePagesTest {
    private fun item(type: String, title: String, year: Int, id: String) =
        """{"type":"$type","title":"$title","releaseDate":${java.time.LocalDate.of(year, 7, 11).toEpochDay() * 86_400_000L},"url":"https://tv.apple.com/us/${type.lowercase()}/x/umc.cmc.$id"}"""
    private fun search(vararg items: String) = """{"data":{"canvas":{"shelves":[{"id":"TR","items":[${items.joinToString()}]},{"id":"empty"}]}}}"""
    private fun page(id: String, kind: String = "show") = "https://tv.apple.com/us/$kind/x/umc.cmc.$id"

    private val dexter = search(
        item("Show", "Dexter: Resurrection", 2025, "res"), item("Show", "Dexter", 2006, "dex"),
        item("Show", "Dexter: New Blood", 2021, "blood"), item("Movie", "Dexter", 2006, "film"),
    )

    @Test fun theSameTitleKindAndYear() {
        assertEquals(page("res"), ApplePages.pick(dexter, "Dexter: Resurrection", 2025, true))
        assertEquals(page("dex"), ApplePages.pick(dexter, "Dexter", 2006, true))
        assertEquals(page("film", "movie"), ApplePages.pick(dexter, "Dexter", 2006, false))
        assertNull(ApplePages.pick(dexter, "Dexter: Original Sin", 2024, true))
    }

    @Test fun twoShowsOfOneName() {
        val office = search(item("Show", "The Office", 2005, "us"), item("Show", "The Office", 2002, "uk"))
        assertEquals(page("us"), ApplePages.pick(office, "The Office", 2005, true))
        assertEquals(page("uk"), ApplePages.pick(office, "The Office", 2001, true))
        assertNull(ApplePages.pick(office, "The Office", null, true), "can't tell which")
        assertNull(ApplePages.pick(office, "The Office", 2019, true))
    }

    /** 20 seasons of 15, served 10 at a time like Apple does. */
    private class Long {
        val asked = mutableListOf<String>()
        val pages = ApplePages { url ->
            asked += url
            val from = Regex("nextToken=(\\d+):").find(url)!!.groupValues[1].toInt()
            val eps = (from until minOf(from + ApplePages.PAGE, 300)).joinToString { i ->
                """{"seasonNumber":${i / 15 + 1},"episodeNumber":${i % 15 + 1},"title":"Name ${'A' + i % 26} number $i","url":"https://tv.apple.com/us/episode/x/umc.cmc.e$i?showId=umc.cmc.s"}"""
            }
            """{"data":{"totalEpisodeCount":300,"episodes":[$eps]}}"""
        }
        fun find(season: Int, number: Int, name: String?) = runBlocking { pages.episodePage("https://tv.apple.com/us/show/x/umc.cmc.s", season, number, name) }
    }

    @Test fun everyEpisodeOfALongShowInAFewAsks() = (0 until 300).forEach { i ->
        val l = Long()
        assertEquals("https://tv.apple.com/us/episode/x/umc.cmc.e$i?showId=umc.cmc.s", l.find(i / 15 + 1, i % 15 + 1, "Name ${'A' + i % 26} number $i"))
        assertTrue(l.asked.size <= 7, "${l.asked.size} asks for $i")
    }

    @Test fun neverAnotherEpisode() {
        assertNull(Long().find(2, 1, "Something else"), "numbered differently there")
        assertNull(Long().find(2, 1, null), "no name to check")
        assertNull(Long().find(21, 1, "Name"))
        assertNull(Long().find(3, 16, "Name"))
    }

    @Test fun appleNotAnswering() = runBlocking {
        listOf<String?>(null, "", "<html>", "{}", """{"data":{}}""").forEach { r ->
            val p = ApplePages { r }
            assertNull(p.titlePage("Dexter", 2006, true))
            assertNull(p.episodePage(page("s"), 1, 1, "x"))
        }
    }
}
