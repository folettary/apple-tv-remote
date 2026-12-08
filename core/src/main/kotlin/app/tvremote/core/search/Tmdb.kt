package app.tvremote.core.search

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** One movie or series from TMDB. */
@Serializable
data class TmdbItem(
    val id: Int,
    @SerialName("media_type") val mediaType: String? = null,
    val title: String? = null,
    val name: String? = null,
    val overview: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    val popularity: Double = 0.0,
    @SerialName("vote_average") val voteAverage: Double = 0.0,
    @SerialName("vote_count") val voteCount: Int = 0,
) {
    fun isSeries(fallbackType: String? = null) = (mediaType ?: fallbackType) == "tv"

    /**
     * As a catalog [Show]. Its id is TMDB's ("tv/1399", "movie/603"), which the Streaming
     * Availability API also accepts, so where-to-watch links can be looked up later.
     */
    fun toShow(fallbackType: String? = null): Show {
        val series = isSeries(fallbackType)
        val year = (if (series) firstAirDate else releaseDate)?.take(4)?.toIntOrNull()
        val img = posterPath?.let { p ->
            VerticalImage(
                w240 = "https://image.tmdb.org/t/p/w185$p", w360 = "https://image.tmdb.org/t/p/w342$p",
                w480 = "https://image.tmdb.org/t/p/w500$p", w600 = "https://image.tmdb.org/t/p/w500$p",
                w720 = "https://image.tmdb.org/t/p/w780$p",
            )
        }
        return Show(
            id = "${if (series) "tv" else "movie"}/$id",
            title = (if (series) name else title) ?: name ?: title ?: "",
            showType = if (series) "series" else "movie",
            overview = overview.orEmpty(),
            releaseYear = if (series) null else year,
            firstAirYear = if (series) year else null,
            rating = if (voteCount >= 20) (voteAverage * 10).toInt() else null,
            imageSet = img?.let { ImageSet(it) },
        )
    }
}

@Serializable
internal data class TmdbPage(val results: List<TmdbItem> = emptyList())

@Serializable
data class TmdbProvider(
    @SerialName("provider_id") val id: Int,
    @SerialName("provider_name") val name: String,
)

@Serializable
internal data class TmdbRegionProviders(
    val flatrate: List<TmdbProvider> = emptyList(),
    val free: List<TmdbProvider> = emptyList(),
    val ads: List<TmdbProvider> = emptyList(),
    val rent: List<TmdbProvider> = emptyList(),
    val buy: List<TmdbProvider> = emptyList(),
)

@Serializable
internal data class TmdbProviders(val results: Map<String, TmdbRegionProviders> = emptyMap())

@Serializable
internal data class TmdbExternalIds(@SerialName("imdb_id") val imdbId: String? = null)

/**
 * The Movie Database (themoviedb.org): free search, trending and where-to-watch lists
 * (from JustWatch), with no monthly cap. Needs a free "API Read Access Token".
 */
class Tmdb(
    private val token: String,
    private val country: String = "US",
    private val http: OkHttpClient = LanHttp.client,
) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val base = "https://api.themoviedb.org/3"

    private fun get(path: String, params: Map<String, String> = emptyMap()): String {
        val url = "$base/$path".toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").header("accept", "application/json").build()
        return http.newCall(req).execute().use { resp ->
            when (resp.code) {
                401 -> throw IOException("The TMDB key was rejected.")
                429 -> throw IOException("Too many searches at once. Try again in a moment.")
            }
            if (!resp.isSuccessful) throw IOException("Search failed (HTTP ${resp.code})")
            resp.body!!.string()
        }
    }

    /** Movies and series whose title matches, most relevant first. */
    suspend fun search(query: String): List<TmdbItem> = withContext(Dispatchers.IO) {
        json.decodeFromString<TmdbPage>(
            get("search/multi", mapOf("query" to query, "include_adult" to "false", "language" to "en-US", "page" to "1")),
        ).results.filter { it.mediaType == "tv" || it.mediaType == "movie" }
    }

    /** What's trending this week: [type] is "all", "tv" or "movie". */
    suspend fun trending(type: String, page: Int = 1): List<TmdbItem> = withContext(Dispatchers.IO) {
        json.decodeFromString<TmdbPage>(get("trending/$type/week", mapOf("language" to "en-US", "page" to "$page")))
            .results.map { if (it.mediaType == null) it.copy(mediaType = type) else it }
            .filter { it.mediaType == "tv" || it.mediaType == "movie" }
    }

    /** Where a title streams in the country: (provider, kind) with kind subscription, free, rent or buy. */
    suspend fun providers(showId: String): List<Pair<TmdbProvider, String>> = withContext(Dispatchers.IO) {
        val r = json.decodeFromString<TmdbProviders>(get("$showId/watch/providers")).results[country] ?: return@withContext emptyList()
        r.flatrate.map { it to "subscription" } + r.free.map { it to "free" } + r.ads.map { it to "free" } +
            r.rent.map { it to "rent" } + r.buy.map { it to "buy" }
    }

    /** The IMDb id for a TMDB title id like "tv/1399". */
    suspend fun imdbId(showId: String): String? = withContext(Dispatchers.IO) {
        json.decodeFromString<TmdbExternalIds>(get("$showId/external_ids")).imdbId?.takeIf { it.startsWith("tt") }
    }

    companion object {
        /** Our service id for a TMDB provider name, or null for services the app doesn't open. */
        fun serviceId(providerName: String): String? {
            val n = providerName.lowercase().trim()
            if ("channel" in n || "cinemax" in n) return null
            return when {
                n.startsWith("netflix") -> "netflix"
                n == "max" || n.startsWith("hbo max") || n == "hbo" -> "hbo"
                n.startsWith("apple tv") -> "apple"
                n.startsWith("disney") -> "disney"
                n.startsWith("paramount") -> "paramount"
                n.startsWith("peacock") -> "peacock"
                n.startsWith("amazon prime") || n == "amazon video" || n.startsWith("prime video") -> "prime"
                n.startsWith("hulu") -> "hulu"
                n.startsWith("youtube tv") -> "youtubetv"
                n == "youtube" || n.startsWith("youtube premium") -> "youtube"
                else -> null
            }
        }

        /**
         * Ranks title-search results: how well the title matches what was typed, how popular it is
         * right now, its rating and how recent it is.
         */
        fun rank(query: String, items: List<TmdbItem>): List<TmdbItem> {
            val nowYear = java.time.Year.now().value
            return items.withIndex().sortedByDescending { (i, it) ->
                val title = it.name ?: it.title ?: ""
                var score = Ranking.match(query, title).toDouble()
                score += minOf(40.0, kotlin.math.ln(1 + it.popularity) * 7.0)
                if (it.voteCount >= 20) score += (it.voteAverage - 6.0) * 3.0
                val year = (it.firstAirDate ?: it.releaseDate)?.take(4)?.toIntOrNull()
                if (year != null) score += when {
                    year > nowYear -> 4.0
                    year >= nowYear - 2 -> 8.0
                    year >= nowYear - 10 -> 3.0
                    else -> 0.0
                }
                score - i * 0.5
            }.map { it.value }
        }
    }
}
