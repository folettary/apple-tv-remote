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
data class TvMazeShow(
    val id: Int,
    val name: String = "",
    /** "Running", "Ended", "To Be Determined" or "In Development". */
    val status: String? = null,
    val premiered: String? = null, // "2027-01-03", null if not announced
    val type: String? = null,
    val summary: String? = null, // HTML
    val image: TvMazeImage? = null,
    val network: TvMazeNamed? = null,
    val webChannel: TvMazeNamed? = null,
    val externals: TvMazeExternals? = null,
) {
    val poster: String? get() = image?.medium ?: image?.original
    /** Where it airs or streams, e.g. "Prime Video" or "HBO". */
    val outlet: String? get() = webChannel?.name ?: network?.name
    val imdbId: String? get() = externals?.imdb
    val plainSummary: String get() = summary.orEmpty().replace(Regex("<[^>]+>"), "").trim()
}

@Serializable
data class TvMazeImage(val medium: String? = null, val original: String? = null)

@Serializable
data class TvMazeNamed(val name: String? = null)

@Serializable
data class TvMazeExternals(val imdb: String? = null)

@Serializable
data class TvMazeHit(val score: Double = 0.0, val show: TvMazeShow)

/** A series as TVmaze knows it: its status and every episode it has listed, aired or not. */
data class TvMazeSeries(val show: TvMazeShow, val episodes: List<TvMazeEpisode>)

@Serializable
data class TvMazeEpisode(
    val id: Int = 0,
    val name: String? = null,
    val season: Int = 0,
    val number: Int? = null,
    val airdate: String? = null, // "2024-03-08"
    val summary: String? = null, // HTML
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

    /**
     * Looks a series up by IMDb id, or by exact name when TVmaze has no IMDb id for it yet
     * (common for shows that haven't premiered). Null if TVmaze doesn't know it.
     */
    suspend fun series(imdbId: String?, title: String, tvMazeId: Int? = null): TvMazeSeries? = withContext(Dispatchers.IO) {
        val show = tvMazeId?.let { id ->
            runCatching { json.decodeFromString<TvMazeShow>(get("https://api.tvmaze.com/shows/$id")) }.getOrNull()
        } ?: imdbId?.let { id ->
            runCatching { json.decodeFromString<TvMazeShow>(get("https://api.tvmaze.com/lookup/shows?imdb=$id")) }.getOrNull()
        } ?: runCatching {
            val q = java.net.URLEncoder.encode(title, "UTF-8")
            json.decodeFromString<TvMazeShow>(get("https://api.tvmaze.com/singlesearch/shows?q=$q"))
                .takeIf { it.name.equals(title, ignoreCase = true) }
        }.getOrNull()
        show ?: return@withContext null
        val eps = runCatching {
            json.decodeFromString<List<TvMazeEpisode>>(get("https://api.tvmaze.com/shows/${show.id}/episodes"))
        }.getOrDefault(emptyList())
        TvMazeSeries(show, eps)
    }

    /** Series whose name matches, best first. Includes shows that haven't premiered. */
    suspend fun search(query: String): List<TvMazeShow> = withContext(Dispatchers.IO) {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        json.decodeFromString<List<TvMazeHit>>(get("https://api.tvmaze.com/search/shows?q=$q")).map { it.show }
    }

    /** The show TVmaze has for an IMDb id, or null. */
    suspend fun byImdb(imdbId: String): TvMazeShow? = withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString<TvMazeShow>(get("https://api.tvmaze.com/lookup/shows?imdb=$imdbId")) }.getOrNull()
    }

    private fun get(url: String): String =
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("TVmaze HTTP ${resp.code}")
            resp.body!!.string()
        }
}

/** Ids of titles found only on TVmaze (not streaming yet) look like "tvmaze:12345". */
object TvMazeIds {
    const val PREFIX = "tvmaze:"
    fun of(id: String): Int? = id.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toIntOrNull()
}

/** A placeholder show for a series the streaming catalog doesn't have yet. */
fun TvMazeShow.toShow(): Show = Show(
    id = TvMazeIds.PREFIX + id,
    title = name,
    imdbId = imdbId,
    showType = "series",
    overview = plainSummary,
    firstAirYear = premiered?.take(4)?.toIntOrNull(),
    imageSet = poster?.let { ImageSet(verticalPoster = VerticalImage(w360 = it)) },
)
