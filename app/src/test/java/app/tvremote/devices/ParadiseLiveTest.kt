package app.tvremote.devices

import app.tvremote.core.search.Tmdb
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Test

class ParadiseLiveTest {
    @Test fun paradisePremiereMetadata() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val id = 245927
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
        for (force in listOf(false, true)) {
            val traced = http.newBuilder().addInterceptor { chain ->
                val call = chain.request()
                val sent = if (force) call.newBuilder().cacheControl(CacheControl.FORCE_NETWORK).build() else call
                chain.proceed(sent).also { reply ->
                    val payload = Json.parseToJsonElement(reply.peekBody(4_000_000).string()).jsonObject
                    val refs = payload["seasons"]?.jsonArray.orEmpty().map { it.jsonObject }
                    val upcoming = payload["next_episode_to_air"]?.takeUnless { it == JsonNull }?.jsonObject
                    val thirdSeason = payload["season/3"]?.takeUnless { it == JsonNull }?.jsonObject
                    println("PARADISE request=${call.url.query} noCache=$force age=${reply.header("Age")} cache=${reply.header("X-Cache")} " +
                        "seasons=${refs.map { it["season_number"] to it["air_date"] }} nextDate=${upcoming?.get("air_date")} " +
                        "nextSeason=${upcoming?.get("season_number")} season3=${thirdSeason?.get("air_date")}")
                }
            }.build()
            println("PARADISE app loader season 3 noCache=$force: " +
                Tmdb(token, http = traced).series(id).episodes.filter { it.season == 3 }.map { it.number to it.airDate })
        }
    }
}
