package app.tvremote.devices

import app.tvremote.core.search.Services
import app.tvremote.core.search.Tmdb
import app.tvremote.core.search.WatchOption
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * A show on one of your apps for only some seasons (From: seasons 1-3 on Netflix, season 4 only
 * on MGM+ in Prime Video). The streaming catalog's episode links can leave such an app out.
 */
class SeasonAppsTest {
    private fun opt(id: String, url: String = "https://x/$id", included: Boolean = true, channel: String? = null) =
        WatchOption(id, Services.byApiId(id)?.displayName ?: id, Services.byApiId(id), url, "subscription", null, included, channel = channel)

    private val mgmInPrime = opt("prime", channel = "MGM+")
    private val netflix = opt("netflix", url = "")

    private fun ep(season: Int, aired: Boolean = true, options: List<WatchOption> = listOf(mgmInPrime)) =
        EpisodeItem(season, 1, "Ep", LocalDate.now().plusDays(if (aired) -30 else 30), options)

    @Test fun seasonOnNetflixGetsNetflixWithoutALink() {
        val e = ep(1).withSeasonApps(listOf(netflix, mgmInPrime))
        assertEquals(listOf("prime", "netflix"), e.options.map { it.serviceId })
        assertEquals("", e.options.last().url)
    }

    @Test fun seasonNotOnNetflixStaysAsItIs() {
        val e = ep(4)
        assertEquals(e, e.withSeasonApps(listOf(mgmInPrime)))
        assertEquals(e, e.withSeasonApps(emptyList()))
        assertEquals(e, e.withSeasonApps(null))
    }

    @Test fun comingEpisodeNeverGetsAnAppEarly() {
        val e = ep(1, aired = false)
        assertEquals(e, e.withSeasonApps(listOf(netflix)))
    }

    @Test fun alreadyListedAppIsNotAddedTwice() {
        val e = ep(1, options = listOf(opt("netflix"), mgmInPrime))
        assertEquals(e, e.withSeasonApps(listOf(netflix)))
    }

    @Test fun anAppYouDontHaveIsNeverAdded() {
        val e = ep(1)
        assertEquals(e, e.withSeasonApps(listOf(netflix.copy(included = false))))
    }

    @Test fun youTubeTvIsLeftToTheRecordingRules() {
        val e = ep(1)
        assertEquals(e, e.withSeasonApps(listOf(opt("youtubetv", url = ""))))
    }

    /** Live: what TMDB says about From by season. Runs only where TMDB_TOKEN is set (CI). */
    @Test fun fromLiveSeasonProviders() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val hit = t.search("From").firstOrNull { it.mediaType == "tv" && it.name.equals("From", ignoreCase = true) && it.firstAirDate?.startsWith("2022") == true }
            ?: return@runBlocking println("SEASON-APPS From not found on TMDB")
        val id = "tv/${hit.id}"
        println("SEASON-APPS $id show: " + t.providers(id).joinToString { "${it.first.name}(${it.second})" })
        val seasons = t.series(hit.id).episodes.map { it.season }.filter { it > 0 }.distinct()
        val bySeason = seasons.associateWith { n -> runCatching { t.seasonProviders(id, n) }.getOrDefault(emptyList()) }
        bySeason.forEach { (n, l) -> println("SEASON-APPS $id season $n: " + l.joinToString { "${it.first.name}(${it.second})" }) }
        assertTrue("TMDB lists Netflix for From season 1", bySeason[1].orEmpty().any { Tmdb.serviceId(it.first.name) == "netflix" })
    }
}
