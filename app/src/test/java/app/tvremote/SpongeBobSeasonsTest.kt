package app.tvremote

import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Show
import app.tvremote.core.search.Tmdb
import app.tvremote.ui.notOnYourAppsNote
import app.tvremote.ui.priceText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * SpongeBob (tv/387): seasons 1-16 on Paramount+, season 17 only on YouTube TV on demand, and
 * season 18 (Dec 2026) only to buy. A season TMDB lists only to buy must never offer one of your
 * apps (it offered Paramount+ or "Buy" with no word on why). Live TMDB data; prints what it built.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpongeBobSeasonsTest {
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    @Test fun pricesAndNote() {
        assertEquals("$2.99", priceText("2.99 USD"))
        assertEquals("€3,99", priceText("€3,99"))
        val buy = app.tvremote.core.search.WatchOption("prime", "Prime Video", null, "", "buy", "2.99 USD", included = false)
        assertEquals("Not on any of your apps right now. Only to buy.", notOnYourAppsNote(listOf(buy)))
        assertEquals("Not on any of your apps right now. Only to rent or buy.", notOnYourAppsNote(listOf(buy, buy.copy(kind = "rent"))))
    }

    @Test fun newestSeasonOnlyToBuy() {
        if (BuildConfig.TMDB_TOKEN.isBlank()) return
        org.robolectric.shadows.ShadowLog.stream = System.out
        val hub = app.hub
        hub.prefs.myServices = setOf("netflix", "prime", "youtubetv", "hbo", "apple", "disney", "paramount", "peacock")
        // Paramount+ first: before the fix, season 18 then showed "Play on Paramount+".
        hub.prefs.appOrder = listOf("paramount", "prime", "youtubetv")
        hub.myAppsChanged()
        val ways = kotlinx.coroutines.runBlocking { hub.seasonApps("tv/387", (1..18).toList()) }
        ways.toSortedMap().forEach { (s, l) -> println("SPONGE S$s ways=" + l.joinToString { "${it.serviceId}[${it.kind},inc=${it.included}]" }) }
        hub.library.add(Show(id = "tv/387", title = "SpongeBob SquarePants", imdbId = null, showType = "series"))
        val d = kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeout(120_000) { hub.library.episodes("tv/387", null, "SpongeBob SquarePants") }
        }
        d.episodes.filter { it.season >= 15 }.groupBy { it.season }.forEach { (s, eps) ->
            eps.take(1).plus(eps.filter { it.aired }.takeLast(1)).distinct().forEach { e ->
                println("SPONGE S${s}E${e.number} aired=${e.aired} pending=${e.pendingLink} options=" +
                    e.options.joinToString { "${it.serviceId}[${it.kind},inc=${it.included}]" })
            }
        }
        // Season 16 is on Paramount+ (TMDB): still offered there.
        val s16 = d.episodes.first { it.season == 16 && it.aired }
        assertEquals("paramount", s16.options.first().serviceId)
        // While TMDB lists the newest season only to buy, its episodes offer only paid ways.
        val newest = ways.keys.maxOrNull() ?: return
        val l = ways[newest].orEmpty()
        if (l.isNotEmpty() && l.none { it.included }) {
            val aired = d.episodes.filter { it.season == newest && it.aired }
            aired.forEach { e -> assertTrue("${e.code} offers ${e.options}", e.options.none { it.included && !it.recording }) }
        }
    }
}
