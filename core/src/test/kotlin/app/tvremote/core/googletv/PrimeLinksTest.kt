package app.tvremote.core.googletv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PrimeLinksTest {
    private val series = "amzn1.dv.gti.242f5d02-0b3e-4f4d-a89b-22da3f65f0ec"
    private fun ep(n: Int) = "amzn1.dv.gti.00000000-0000-0000-0000-00000000000$n"

    @Test
    fun findsEpisodeById() {
        // Episodes as objects carrying their own id, with a nested object holding another id.
        val page = """{"pageTitleId":"$series","episodes":[""" +
            (1..8).joinToString(",") { n ->
                """{"titleID":"${ep(n)}","seasonNumber":1,"episodeNumber":$n,"parent":{"titleId":"$series"},"title":"Ep {$n}"}"""
            } + "]}"
        assertEquals(ep(5), PrimeLinks.episodeGti(page, 1, 5))
        assertEquals(ep(8), PrimeLinks.episodeGti(page, 1, 8))
        assertNull(PrimeLinks.episodeGti(page, 2, 5))
    }

    @Test
    fun findsEpisodeKeyedById() {
        // A map from id to details, the number before any id, HTML-escaped.
        val page = "<script>{&quot;detail&quot;:{" + (1..3).joinToString(",") { n ->
            "&quot;${ep(n)}&quot;:{&quot;episodeNumber&quot;:$n,&quot;seasonNumber&quot;:2,&quot;titleType&quot;:&quot;episode&quot;}"
        } + "}}</script>"
        assertEquals(ep(2), PrimeLinks.episodeGti(page, 2, 2))
        assertNull(PrimeLinks.episodeGti(page, 1, 2))
    }

    @Test
    fun findsOtherSeasonPage() {
        val page = """{"seasons":[{"titleId":"${ep(1)}","seasonNumber":1},{"titleId":"${ep(2)}","seasonNumber":2}],""" +
            """"episodes":[{"titleId":"${ep(7)}","seasonNumber":1,"episodeNumber":1}]}"""
        assertEquals(ep(2), PrimeLinks.seasonGti(page, 2))
        assertEquals(ep(7), PrimeLinks.episodeGti(page, 1, 1))
    }
}
