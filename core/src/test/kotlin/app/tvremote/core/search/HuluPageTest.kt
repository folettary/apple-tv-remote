package app.tvremote.core.search

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Futurama as hulu.com's page lists it (cut down): Disney+'s numbers, which run 3 seasons ahead of TMDB's at the end. */
class HuluPageTest {
    private val show = "85bf4cc1-cd8b-4469-ad87-7289217a0b74"
    private fun item(s: Int, n: Int, name: String, id: String, day: String, of: String = show) =
        """{"id":"$id","href":"/series/futurama-$of","type":"episode","name":"$name","premiereDate":"${day}T12:00:00Z","season":$s,"number":$n}"""
    private val beef = "f7af321b-5762-4028-9c53-adb387c8eb70"
    private val stream = "34323ab1-0000-4000-8000-000000000001"
    private val html = """<html><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"layout":{"components":[{"tabs":[{"model":{"collection":{"items":[
        ${item(14, 1, "Beef", beef, "2026-08-03")},
        ${item(11, 1, "The Impossible Stream", stream, "2023-07-24")},
        ${item(11, 1, "The Impossible Stream", stream, "2023-07-24")},
        ${item(1, 1, "Pilot", "bb3b0f4e-bc30-4842-90f0-1aeef5154be3", "2026-10-01", of = "2840c159-ed3f-4aa2-954e-7bedf79efa45")},
        {"id":"x","type":"episode","season":1,"number":2}
        ]}}}]}]}}}}</script></html>"""

    @Test fun readsTheShowsOwnEpisodesOnce() {
        val l = HuluPage.parse(html, show)
        assertEquals(listOf("S14E1 Beef", "S11E1 The Impossible Stream"), l.map { "S${it.season}E${it.number} ${it.title}" })
        assertEquals("https://www.disneyplus.com/play/$beef", l[0].link)
        assertEquals(emptyList(), HuluPage.parse("<html>blocked</html>", show))
        assertEquals(emptyList(), HuluPage.parse("""<script id="__NEXT_DATA__">{oops</script>""", show))
    }

    @Test fun placesByTitleNotNumber() {
        val ours = listOf(
            EpisodeMatch.Ep(8, 1, "The Impossible Stream", LocalDate.of(2023, 7, 24)),
            EpisodeMatch.Ep(11, 1, "Beef", LocalDate.of(2026, 8, 3)),
            EpisodeMatch.Ep(11, 2, "Catfish Hunter", LocalDate.of(2026, 8, 3)),
        )
        val m = HuluPage.place(HuluPage.parse(html, show), ours)
        assertEquals(mapOf("S11E1" to beef, "S8E1" to stream), m.mapValues { it.value.id })
        assertEquals(14, m["S11E1"]?.season)
    }

    @Test fun twoForOneIsLeftOut() {
        val two = listOf(HuluEpisode(1, 1, "Hello", beef), HuluEpisode(2, 1, "Hello", stream))
        assertEquals(emptyMap(), HuluPage.place(two, listOf(EpisodeMatch.Ep(1, 1, "Hello", null))))
    }

    @Test fun anotherTitleIsPlacedBetweenItsNeighbours() {
        val names = listOf("The Route of All Evil", "Thirty Percent Iron Chef", "Where No Fan Has Gone Before")
        val theirs = names.mapIndexed { i, t -> HuluEpisode(3, 21 + i, t, "id$i") }
        val ours = listOf("The Route of All Evil", "30% Iron Chef", "Where No Fan Has Gone Before").mapIndexed { i, t -> EpisodeMatch.Ep(4, 10 + i, t, null) }
        assertEquals("id1", HuluPage.place(theirs, ours)["S4E11"]?.id)
        // A gap that isn't one episode wide proves nothing.
        assertNull(HuluPage.place(theirs.map { if (it.id == "id2") it.copy(number = 24) else it }, ours)["S4E11"])
        assertNull(HuluPage.place(theirs, ours.take(2))["S4E11"])
    }

    @Test fun onlyHuluShowsHaveAPage() {
        fun o(service: String, type: String, link: String, addon: String? = null) = StreamingOption(ServiceInfo(service, service), type, link, addon = addon?.let { Addon(it, it) })
        val page = "https://www.disneyplus.com/browse/entity-$show"
        assertEquals(show, HuluPage.seriesId(mapOf("us" to listOf(o("disney", "addon", page, "hulu")))))
        assertEquals(show, HuluPage.seriesId(mapOf("us" to listOf(o("hulu", "subscription", "https://www.hulu.com/series/futurama-$show")))))
        assertNull(HuluPage.seriesId(mapOf("us" to listOf(o("disney", "subscription", page)))))
        assertNull(HuluPage.seriesId(mapOf("us" to listOf(o("netflix", "subscription", "https://www.netflix.com/title/1")))))
        assertNull(HuluPage.seriesId(emptyMap()))
    }
}
