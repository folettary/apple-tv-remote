package app.tvremote

import app.tvremote.devices.BackgroundWork
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Test
import app.tvremote.core.search.TvMaze
import app.tvremote.core.search.TmdbSeries
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Diagnostic only (not for merge): how long each piece of a title page takes, cold, live TMDB/TVmaze. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TitleTimingTest {
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    private suspend fun <T> time(label: String, block: suspend () -> T): T {
        val t0 = System.nanoTime()
        val r = runCatching { block() }
        println("TIMING $label ${(System.nanoTime() - t0) / 1_000_000}ms${r.exceptionOrNull()?.let { " ERR ${it.message}" } ?: ""}")
        return r.getOrNull() as T
    }

    @Test fun timings() = runBlocking {
        if (System.getenv("TMDB_TOKEN").isNullOrBlank()) return@runBlocking
        val hub = app.hub
        val maze = TvMaze()
        // Warm-up (connection setup, DNS) so the first number isn't all TLS.
        time("warmup titleInfo") { hub.titleInfo("tv/1399") }

        // Each step alone, cold.
        for ((id, name) in listOf("tv/2734" to "Law & Order: Special Victims Unit", "tv/1667" to "Saturday Night Live", "tv/124364" to "From", "tv/136315" to "The Bear")) {
            time("$name step titleInfo") { hub.titleInfo(id) }
            time("$name step cast") { hub.cast(id) }
            val s: TmdbSeries? = time("$name step tmdbSeries(all episodes)") { hub.tmdbSeries(id) }
            println("TIMING $name seasons=${s?.episodes?.map { it.season }?.distinct()?.size} eps=${s?.episodes?.size}")
            time("$name step availability") { hub.availability(id, null) }
            val seasons = s?.episodes?.map { it.season }?.filter { it > 0 }?.distinct().orEmpty()
            time("$name step seasonApps(${seasons.size})") { hub.seasonApps(id, seasons) }
            time("$name step tvmaze series") { maze.series(s?.imdbId, name) }
        }

        // The whole show build, cold (other shows), as a Discover tap does it.
        for ((id, name) in listOf("tv/59941" to "The Tonight Show Starring Jimmy Fallon", "tv/125935" to "Abbott Elementary", "tv/66732" to "Stranger Things", "tv/615" to "Futurama", "tv/95396" to "Severance")) {
            coroutineScope {
                val c = async { time("$name parallel cast") { hub.cast(id) } }
                val i = async { time("$name parallel titleInfo") { hub.titleInfo(id) } }
                time("$name FULL episodes()") { hub.library.episodes(id, null, name) }
                c.await(); i.await()
            }
        }

        // Movies, cold.
        for ((id, name) in listOf("movie/603" to "The Matrix", "movie/1022789" to "Inside Out 2", "movie/120" to "Fellowship")) {
            coroutineScope {
                val c = async { time("$name movie cast") { hub.cast(id) } }
                time("$name movie availability") { hub.availability(id, null) }
                c.await()
            }
        }

        // A title page opened while My List re-checks a dozen shows in the background.
        coroutineScope {
            val bg = listOf("tv/107113", "tv/117488", "tv/157741", "tv/83867", "tv/2224", "tv/1396", "tv/1100", "tv/60625", "tv/94997", "tv/100088", "tv/84958", "tv/76479")
                .map { id -> async(BackgroundWork) { runCatching { hub.library.episodes(id, null, "", allowPaid = false, announce = false) } } }
            kotlinx.coroutines.delay(300)
            coroutineScope {
                val m = async { time("BUSY tvmaze Breaking Bad (page lane)") { maze.series("tt0903747", "Breaking Bad") } }
                val sr = async { time("BUSY tmdbSeries Lost") { hub.tmdbSeries("tv/4607") } }
                val av = async { time("BUSY availability Lost") { hub.availability("tv/4607", null) } }
                m.await(); sr.await(); av.await()
            }
            coroutineScope {
                val c = async { time("BUSY Yellowstone cast") { hub.cast("tv/73586") } }
                time("BUSY Yellowstone FULL episodes()") { hub.library.episodes("tv/73586", null, "Yellowstone") }
                c.await()
            }
            time("BUSY background 12 shows done") { bg.awaitAll() }
        }
        // The same show again: cached.
        time("cached Yellowstone episodes()") { hub.library.episodes("tv/73586", null, "Yellowstone") }

        // Warmed ahead (poster on screen), then opened.
        hub.warmTitle("tv/1418", true); hub.warmTitle("movie/550", false)
        kotlinx.coroutines.delay(2500)
        coroutineScope {
            val c = async { time("WARMED Big Bang cast") { hub.cast("tv/1418") } }
            time("WARMED Big Bang FULL episodes()") { hub.library.episodes("tv/1418", null, "The Big Bang Theory") }
            c.await()
        }
        time("WARMED Fight Club cast") { hub.cast("movie/550") }
        time("WARMED Fight Club availability") { hub.availability("movie/550", null) }

        // Pictures: a poster and a cast headshot straight from TMDB's image server.
        for (u in listOf("https://image.tmdb.org/t/p/w342/ggFHVNu6YYI5L9pCfOacjizRGt.jpg", "https://image.tmdb.org/t/p/w185/rweIrveL43TaxUN0akQEaAXL6x0.jpg")) {
            time("image GET ${u.takeLast(12)}") { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { java.net.URL(u).openStream().use { it.readBytes().size } } }
        }
    }
}
