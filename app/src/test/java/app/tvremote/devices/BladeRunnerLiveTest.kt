package app.tvremote.devices

import app.tvremote.core.search.Tmdb
import kotlinx.coroutines.runBlocking
import org.junit.Test

class BladeRunnerLiveTest {
    /** Live: what TMDB lists for Blade Runner 2099. Runs only where TMDB_TOKEN is set (CI). */
    @Test fun bladeRunner2099Live() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val hit = t.search("Blade Runner 2099").firstOrNull { it.mediaType == "tv" } ?: return@runBlocking println("BR2099 not found")
        val id = "tv/${hit.id}"
        println("BR2099 $id show: " + t.providers(id).joinToString { "${it.first.name}(${it.second})" })
        println("BR2099 $id season 1: " + runCatching { t.seasonProviders(id, 1) }.getOrDefault(emptyList()).joinToString { "${it.first.name}(${it.second})" })
    }
}
