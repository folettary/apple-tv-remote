package app.tvremote.core.search

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DisneyLinksTest {
    @Test fun aHuluLinkNamesTheDisneyPage() {
        // The real pairs, a show and movies alike.
        mapOf(
            "https://www.hulu.com/series/futurama-85bf4cc1-cd8b-4469-ad87-7289217a0b74" to "85bf4cc1-cd8b-4469-ad87-7289217a0b74",
            "https://www.hulu.com/series/phony-2840c159-ed3f-4aa2-954e-7bedf79efa45?tab=episodes" to "2840c159-ed3f-4aa2-954e-7bedf79efa45",
            "https://hulu.com/series/ef31c7e1-cd0f-4e07-848d-1cbfedb50ddf" to "ef31c7e1-cd0f-4e07-848d-1cbfedb50ddf",
            "https://www.hulu.com/movie/palm-springs-f70dfd4d-dbfb-46b8-abb3-136c841bba11" to "f70dfd4d-dbfb-46b8-abb3-136c841bba11",
            "https://www.hulu.com/movie/prey-55349764-323e-4d0e-898f-a4c12c9bf615" to "55349764-323e-4d0e-898f-a4c12c9bf615",
        ).forEach { (hulu, id) -> assertEquals("https://www.disneyplus.com/browse/entity-$id", DisneyLinks.fromHulu(hulu)) }
        // An episode's id isn't its show's.
        assertNull(DisneyLinks.fromHulu("https://www.hulu.com/watch/3eaf9a60-bd1e-491a-b7c8-f8c3f1d66a48"))
        assertNull(DisneyLinks.fromHulu("https://www.hulu.com/series/futurama"))
        assertNull(DisneyLinks.fromHulu("https://example.com/series/85bf4cc1-cd8b-4469-ad87-7289217a0b74"))
        assertNull(DisneyLinks.fromHulu(""))
    }

    @Test fun aHuluEpisodeNamesTheDisneyEpisode() {
        // The catalog's own pair for Futurama's "Hell Is Other Robots".
        assertEquals("https://www.disneyplus.com/play/e67dd49e-76cd-4840-a5c1-9f39a2d39352",
            DisneyLinks.episodeFromHulu("https://www.hulu.com/watch/e67dd49e-76cd-4840-a5c1-9f39a2d39352"))
        assertNull(DisneyLinks.episodeFromHulu("https://www.hulu.com/series/futurama-85bf4cc1-cd8b-4469-ad87-7289217a0b74"))
        assertNull(DisneyLinks.episodeFromHulu(""))
    }

    /** Once it's a Disney+ title, every kind of player takes its link (Apple TV: AppleTvRoutesTest). */
    @Test fun everyPlayerTakesIt() {
        val hulu = WatchOption("disney", "Disney+", null, "https://www.hulu.com/watch/x", "subscription", null, true, viaHulu = true, throughHulu = true)
        val o = DisneyLinks.asDisney(hulu, "https://www.disneyplus.com/browse/$futurama")
        assertFalse(o.viaHulu)
        assertEquals("Disney+", o.serviceName)
        val roku = app.tvremote.core.roku.RokuLinks.fromUrl(o.serviceId, o.url, series = true)!!
        assertEquals(futurama.removePrefix("entity-") to "series", roku.contentId to roku.mediaType)
        assertTrue(roku.confirmed)
        assertEquals("movie", app.tvremote.core.roku.RokuLinks.fromUrl(o.serviceId, o.url, series = false)!!.mediaType)
        assertEquals(o.url, app.tvremote.core.googletv.GoogleTvLinks.tvLink(o.serviceId, o.url))
        assertEquals(o.url, app.tvremote.core.googletv.GoogleTvLinks.forTv(o.serviceId, o.url))
        assertTrue(o.serviceId in app.tvremote.core.firetv.FireTv.titleLinksWork)
    }

    @Test fun theHuluLinkHereBeatsOtherCountries() {
        assertEquals("https://www.disneyplus.com/browse/$futurama", DisneyLinks.titleLink(mapOf(
            "us" to listOf(opt("hulu", "https://www.hulu.com/series/futurama-85bf4cc1-cd8b-4469-ad87-7289217a0b74")),
            "ca" to listOf(opt("disney", "https://www.disneyplus.com/en-ca/browse/$other")),
        )))
    }

    private val futurama = "entity-85bf4cc1-cd8b-4469-ad87-7289217a0b74"
    private val other = "entity-8e06a8b7-d667-4e31-939d-f40a6dd78a88"

    private fun opt(service: String, link: String, type: String = "subscription", addon: String? = null) =
        StreamingOption(ServiceInfo(service, service), type, link, addon = addon?.let { Addon(it, it) })

    private val hulu = opt("hulu", "https://www.hulu.com/series/futurama")

    @Test fun huluOnlyHereUsesThePageOtherCountriesHave() {
        val link = DisneyLinks.titleLink(
            mapOf(
                "us" to listOf(hulu),
                "ca" to listOf(opt("disney", "https://www.disneyplus.com/en-ca/browse/$futurama")),
                "gb" to listOf(opt("disney", "https://www.disneyplus.com/en-gb/browse/$futurama?x=1")),
                "jp" to listOf(opt("disney", "https://www.disneyplus.com/ja-jp/browse/$other")),
            ),
        )
        assertEquals("https://www.disneyplus.com/browse/$futurama", link)
    }

    @Test fun theLinkListedHereWins() {
        val here = "https://www.disneyplus.com/browse/$other"
        assertEquals(here, DisneyLinks.titleLink(mapOf(
            "us" to listOf(hulu, opt("disney", here, "addon", "hulu")),
            "ca" to listOf(opt("disney", "https://www.disneyplus.com/browse/$futurama")),
        )))
    }

    @Test fun paidChannelsOldLinksAndOtherSitesAreNotUsed() {
        assertNull(DisneyLinks.titleLink(mapOf(
            "us" to listOf(hulu, opt("disney", "https://www.disneyplus.com/browse/$other", "addon", "paramountplusshowtime")),
            "ca" to listOf(opt("disney", "https://www.disneyplus.com/series/futurama/abc")),
            "gb" to listOf(opt("disney", "https://example.com/browse/$futurama")),
        )))
        assertNull(DisneyLinks.titleLink(emptyMap()))
        assertTrue(DisneyLinks.isDisney("https://www.disneyplus.com/x"))
        assertFalse(DisneyLinks.isDisney("https://notdisneyplus.com/x"))
        assertFalse(DisneyLinks.isDisney("https://www.hulu.com/x"))
    }

    /** The lookup asks for every country (no country in the request), without the episodes. */
    @Test fun asksForEveryCountry() = runBlocking {
        var asked = ""
        val http = OkHttpClient.Builder().addInterceptor { c ->
            asked = c.request().url.toString()
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(
                """{"id":"1","title":"Futurama","showType":"series","streamingOptions":{"ca":[
                {"service":{"id":"disney","name":"Disney+"},"type":"subscription","link":"https://www.disneyplus.com/en-ca/browse/$futurama"}]}}""".toResponseBody(),
            ).build()
        }.build()
        val show = StreamingSearch("k", http = http).everywhere("tv/615")
        assertFalse("country=" in asked)
        assertTrue("series_granularity=show" in asked)
        assertEquals("https://www.disneyplus.com/browse/$futurama", DisneyLinks.titleLink(show.streamingOptions))
    }
}
