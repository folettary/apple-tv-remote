package app.tvremote.devices

import app.tvremote.core.search.Tmdb
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Test

class ParadiseLiveTest {
    @Test fun paradisePremiereMetadata() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val tmdb = Tmdb(token)
        val id = tmdb.seriesIdByTitle("Paradise", 2025) ?: error("Could not identify Paradise (2025) on TMDB")
        val http = OkHttpClient()
        val request = Request.Builder()
            .url("https://api.themoviedb.org/3/tv/$id?language=en-US&append_to_response=season/3")
            .header("Authorization", "Bearer $token")
            .build()
        val body = http.newCall(request).execute().use {
            check(it.isSuccessful) { "TMDB series request returned HTTP ${it.code}" }
            Json.parseToJsonElement(it.body!!.string()).jsonObject
        }
        val seasons = body["seasons"]?.jsonArray.orEmpty().map { it.jsonObject }
        val next = body["next_episode_to_air"]?.takeUnless { it == JsonNull }?.jsonObject
        val season = body["season/3"]?.takeUnless { it == JsonNull }?.jsonObject
        val episodes = season?.get("episodes")?.jsonArray.orEmpty().map { it.jsonObject }
        println("PARADISE tv/$id seasons=" + seasons.map { it["season_number"] to it["air_date"] })
        println("PARADISE next episode=" + next?.filterKeys { it in setOf("season_number", "episode_number", "air_date") })
        println("PARADISE season 3 air date=${season?.get("air_date")} episodes=" + episodes.map { it["episode_number"] to it["air_date"] })
        println("PARADISE app loader season 3=" + tmdb.series(id).episodes.filter { it.season == 3 }.map { it.number to it.airDate })
    }
}
