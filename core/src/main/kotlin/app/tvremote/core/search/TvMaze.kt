package app.tvremote.core.search

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

@Serializable
data class TvMazeShow(val id: Int, val name: String = "")

@Serializable
data class TvMazeEpisode(
    val id: Int = 0,
    val name: String? = null,
    val season: Int = 0,
    val number: Int? = null,
    val airdate: String? = null, // "2024-03-08"
    val runtime: Int? = null,
)

/**
 * Episode air dates from TVmaze (https://www.tvmaze.com/api), a free public API with no key.
 * The streaming API only knows the year an episode aired; this fills in the exact day.
 */
class TvMaze(private val http: OkHttpClient = LanHttp.client) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    suspend fun episodesByImdb(imdbId: String): List<TvMazeEpisode> = withContext(Dispatchers.IO) {
        val show = json.decodeFromString<TvMazeShow>(get("https://api.tvmaze.com/lookup/shows?imdb=$imdbId"))
        json.decodeFromString<List<TvMazeEpisode>>(get("https://api.tvmaze.com/shows/${show.id}/episodes"))
    }

    private fun get(url: String): String =
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("TVmaze HTTP ${resp.code}")
            resp.body!!.string()
        }
}
