package app.tvremote

import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Show
import app.tvremote.core.search.Tmdb
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Temporary probe: SpongeBob (tv/387) providers by season on live TMDB, and what the title page builds. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpongeBobSeasonsProbe {
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    @Test fun probe() {
        if (BuildConfig.TMDB_TOKEN.isBlank()) return
        val t = Tmdb(BuildConfig.TMDB_TOKEN)
        kotlinx.coroutines.runBlocking {
            println("SPONGE show: " + t.providers("tv/387").joinToString { "${it.first.name}[${it.second}]" })
            val s = t.series(387)
            println("SPONGE networks=${s.networks} status=${s.status}")
            s.episodes.groupBy { it.season }.forEach { (n, eps) ->
                val p = runCatching { t.seasonProviders("tv/387", n) }.getOrElse { listOf() }
                println("SPONGE S$n eps=${eps.size} first=${eps.first().airDate} last=${eps.last().airDate} providers=" + p.joinToString { "${it.first.name}[${it.second}]" })
            }
        }
        val hub = app.hub
        hub.prefs.myServices = setOf("netflix", "prime", "youtubetv", "hbo", "apple", "disney", "paramount", "peacock")
        hub.myAppsChanged()
        hub.library.add(Show(id = "tv/387", title = "SpongeBob SquarePants", imdbId = null, showType = "series"))
        val avail = kotlinx.coroutines.runBlocking { hub.availability("tv/387") }
        println("SPONGE avail: $avail")
        val d = kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeout(120_000) { hub.library.episodes("tv/387", null, "SpongeBob SquarePants") }
        }
        println("SPONGE streamApp=${d.streamApp} outlet=${d.outlet} notOnYourApps=${d.notOnYourApps}")
        d.episodes.filter { it.season >= 13 }.groupBy { it.season }.forEach { (s, eps) ->
            eps.take(1).plus(eps.filter { it.aired }.takeLast(1)).distinct().forEach { e ->
                println("SPONGE S${s}E${e.number} aired=${e.aired} pending=${e.pendingLink} options=" +
                    e.options.joinToString { "${it.serviceId}[${it.kind},inc=${it.included},url=${it.url.isNotBlank()}]" })
            }
        }
    }
}
