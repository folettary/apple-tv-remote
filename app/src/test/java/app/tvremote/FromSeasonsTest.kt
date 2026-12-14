package app.tvremote

import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Show
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * From (tv/124364): seasons 1-3 stream on Netflix, season 4 only on MGM+ in Prime Video. Builds
 * its episode list on live TMDB data with Netflix and Prime (MGM+ ticked) and prints each season's apps.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FromSeasonsTest {
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    @Test fun fromEpisodesBySeason() {
        if (BuildConfig.TMDB_TOKEN.isBlank()) return
        org.robolectric.shadows.ShadowLog.stream = System.out
        val hub = app.hub
        hub.prefs.myServices = setOf("netflix", "prime", "youtubetv", "hbo", "apple", "disney", "paramount", "peacock")
        hub.prefs.appOrder = listOf("netflix", "prime")
        hub.prefs.primeChannels = setOf("MGM+")
        hub.myAppsChanged()
        hub.library.add(Show(id = "tv/124364", title = "From", imdbId = null, showType = "series"))
        val avail = kotlinx.coroutines.runBlocking { hub.availability("tv/124364") }
        println("FROM avail: $avail")
        val d = kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeout(90_000) { hub.library.episodes("tv/124364", null, "From") }
        }
        println("FROM streamApp=${d.streamApp} outlet=${d.outlet} channel=${d.recordChannel} notOnYourApps=${d.notOnYourApps}")
        val s1 = d.episodes.first { it.season == 1 && it.aired }
        val s4 = d.episodes.firstOrNull { it.season == 4 && it.aired }
        d.episodes.groupBy { it.season }.forEach { (s, eps) ->
            eps.take(2).plus(eps.takeLast(1)).distinct().forEach { e ->
                println("FROM S${s}E${e.number} aired=${e.aired} out=${e.outAt} pending=${e.pendingLink} options=" +
                    e.options.joinToString { "${it.serviceId}${it.channel?.let { c -> "($c)" } ?: ""}[${it.kind},inc=${it.included},url=${it.url.isNotBlank()}]" })
            }
        }
        // Seasons 1-3 on Netflix (your top app) and MGM+ in Prime Video; season 4 only on MGM+.
        org.junit.Assert.assertEquals(listOf("netflix", "prime"), s1.options.filter { it.included }.map { it.serviceId })
        if (s4 != null) org.junit.Assert.assertEquals(listOf("prime"), s4.options.filter { it.included }.map { it.serviceId })
    }
}
