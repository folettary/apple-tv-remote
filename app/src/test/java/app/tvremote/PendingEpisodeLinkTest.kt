package app.tvremote

import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.WatchOption
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Futurama S11 E1 (build 508): the catalog has no link for the newest season, so the episode
 * offered Disney+ with no link and no title id, and Play fell to the search card on every try.
 * An episode like that opens its show's own page, on any app. The listing is the real one, saved
 * on the phone, so only the whole-list test asks the network (TMDB).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PendingEpisodeLinkTest {
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
    private val page = "https://www.disneyplus.com/browse/entity-85bf4cc1-cd8b-4469-ad87-7289217a0b74"
    private val disney = """{"service":{"id":"disney","name":"Disney+"},"type":"addon","addon":{"id":"hulu","name":"Hulu"},
        "link":"$page","videoLink":"https://www.disneyplus.com/play/f7af321b-5762-4028-9c53-adb387c8eb70"}"""
    private val hulu = """{"service":{"id":"hulu","name":"Hulu"},"type":"subscription",
        "link":"https://www.hulu.com/series/futurama-85bf4cc1-cd8b-4469-ad87-7289217a0b74","videoLink":"https://www.hulu.com/watch/c3728d56-fbfc-4509-a16d-19857f8b1daa"}"""

    private fun saveListing(id: String, vararg options: String) {
        hub.prefs.searchApiKey = "test-key"
        hub.prefs.myServices = setOf("disney", "netflix")
        val dir = File(ApplicationProvider.getApplicationContext<TvRemoteApp>().filesDir, "links").apply { mkdirs() }
        File(dir, id.replace("/", "_") + ".json").writeText(
            """{"id":"1","title":"Futurama","showType":"series","streamingOptions":{"us":[${options.joinToString()}]}}""",
        )
    }

    /** The stand-in an episode without a link gets: its app, nothing else. */
    private fun pending(service: String, viaHulu: Boolean = false) = WatchOption(service, service, null, "", "subscription", null, true, viaHulu)
    private fun ready(o: WatchOption, id: String?) = runBlocking { hub.readyToPlay(o, id, 11 to 1) }

    @Test fun opensTheShowsDisneyPage() {
        saveListing("tv/615", hulu, disney)
        val o = ready(pending("disney"), "tv/615")
        assertEquals(page, o.url)
        assertFalse(o.viaHulu)
    }

    /** The whole list (live TMDB episodes): "Beef" is S11 E1 here, and plays and says Disney+'s S14 E1. */
    @Test fun theListPlaysTheEpisodeItselfOnceHulusPageIsRead() {
        saveListing("tv/615", hulu, disney)
        val app = ApplicationProvider.getApplicationContext<TvRemoteApp>()
        File(File(app.filesDir, "hulu").apply { mkdirs() }, "85bf4cc1-cd8b-4469-ad87-7289217a0b74.json").writeText(
            """{"at":${System.currentTimeMillis()},"episodes":[{"season":14,"number":1,"title":"Beef","id":"f7af321b-5762-4028-9c53-adb387c8eb70","date":"2026-08-03"}]}""",
        )
        val list = runBlocking { kotlinx.coroutines.withTimeout(60_000) { hub.library.episodes("tv/615", null, "Futurama") } }.episodes
        val beef = list.first { it.key == "S11E1" }
        assertEquals("https://www.disneyplus.com/play/f7af321b-5762-4028-9c53-adb387c8eb70", beef.options.first().url)
        assertFalse(beef.pendingLink)
        assertEquals("S14 E1 in Disney+", beef.appNote)
        // Not on the page we have: as before.
        assertEquals(null, list.first { it.key == "S11E2" }.appNote)
    }

    @Test fun alsoWhenOnlyHuluIsListed() {
        saveListing("tv/616", hulu)
        listOf(false, true).forEach { via ->
            val o = ready(pending("disney", via), "tv/616")
            assertEquals(page, o.url)
            assertFalse(o.viaHulu)
        }
    }

    @Test fun everyAppOpensThePageNotItsVideo() {
        saveListing("tv/617", """{"service":{"id":"netflix","name":"Netflix"},"type":"subscription","link":"https://www.netflix.com/title/1","videoLink":"https://www.netflix.com/watch/2"}""")
        assertEquals("https://www.netflix.com/title/1", ready(pending("netflix"), "tv/617").url)
    }

    @Test fun aHuluEpisodePlaysInDisney() {
        val o = ready(pending("disney", viaHulu = true).copy(url = "https://www.hulu.com/watch/e67dd49e-76cd-4840-a5c1-9f39a2d39352"), "tv/615")
        assertEquals("https://www.disneyplus.com/play/e67dd49e-76cd-4840-a5c1-9f39a2d39352", o.url)
        assertFalse(o.viaHulu)
    }

    @Test fun episodesWithTheirOwnLinkAreUntouched() {
        val o = pending("disney").copy(url = "https://www.disneyplus.com/play/x")
        assertEquals(o, ready(o, "tv/615"))
        val rec = pending("youtubetv")
        assertEquals(rec, ready(rec, "tv/615"))
    }
}
