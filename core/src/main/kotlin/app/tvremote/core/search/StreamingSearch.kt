package app.tvremote.core.search

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** A streaming service the app knows how to open on the Apple TV. */
data class StreamingService(
    /** Id used by the Streaming Availability API. */
    val apiId: String,
    val displayName: String,
    /** Known tvOS bundle ids, tried in order. */
    val bundleIds: List<String>,
    /** Words used to find the app in the Apple TV's own app list if the bundle id changed. */
    val nameHints: List<String>,
    val colorHex: String,
)

object Services {
    val all = listOf(
        StreamingService("netflix", "Netflix", listOf("com.netflix.Netflix"), listOf("netflix"), "#E50914"),
        StreamingService("hbo", "HBO Max", listOf("com.wbd.stream", "com.hbo.hbonow"), listOf("hbo max", "max"), "#002BE7"),
        StreamingService("apple", "Apple TV", listOf("com.apple.TVWatchList"), listOf("tv", "apple tv"), "#000000"),
        StreamingService("disney", "Disney+", listOf("com.disney.disneyplus"), listOf("disney+", "disney"), "#113CCF"),
        StreamingService("paramount", "Paramount+", listOf("com.cbsvideo.app", "com.cbsi.cbsaccess"), listOf("paramount+", "paramount"), "#0064FF"),
        StreamingService("peacock", "Peacock", listOf("com.peacocktv.peacock", "com.peacocktv.peacocktvapp"), listOf("peacock"), "#000000"),
        StreamingService("prime", "Prime Video", listOf("com.amazon.aiv.AIVApp"), listOf("prime video", "amazon"), "#00A8E1"),
        StreamingService("youtubetv", "YouTube TV", listOf("com.google.ios.youtubeunplugged"), listOf("youtube tv"), "#FF0000"),
        StreamingService("youtube", "YouTube", listOf("com.google.ios.youtube"), listOf("youtube"), "#FF0000"),
        StreamingService("hulu", "Hulu", listOf("com.hulu.plus"), listOf("hulu"), "#1CE783"),
    )

    fun byApiId(id: String) = all.firstOrNull { it.apiId == id }

    /**
     * Finds the installed app for [service] in the Apple TV's app list (bundle id -> name),
     * preferring a known bundle id and falling back to matching the app's name.
     */
    fun resolveBundle(service: StreamingService, installed: Map<String, String>): String? {
        service.bundleIds.firstOrNull { it in installed }?.let { return it }
        val lowered = installed.mapValues { it.value.lowercase() }
        for (hint in service.nameHints) {
            lowered.entries.firstOrNull { it.value == hint }?.let { return it.key }
        }
        for (hint in service.nameHints) {
            lowered.entries.firstOrNull { it.value.contains(hint) }?.let { return it.key }
        }
        return null
    }
}

@Serializable
data class ServiceInfo(val id: String, val name: String)

@Serializable
data class StreamingOption(
    val service: ServiceInfo,
    val type: String,
    val link: String,
    val videoLink: String? = null,
    val quality: String? = null,
)

@Serializable
data class VerticalImage(val w240: String? = null, val w360: String? = null, val w480: String? = null)

@Serializable
data class ImageSet(val verticalPoster: VerticalImage? = null)

@Serializable
data class Show(
    val id: String,
    val title: String,
    val showType: String,
    val overview: String = "",
    val releaseYear: Int? = null,
    val firstAirYear: Int? = null,
    val imageSet: ImageSet? = null,
    val streamingOptions: Map<String, List<StreamingOption>> = emptyMap(),
) {
    val year: Int? get() = releaseYear ?: firstAirYear
    val poster: String? get() = imageSet?.verticalPoster?.let { it.w360 ?: it.w240 ?: it.w480 }
}

/** One way to watch a show, on a service the user has. */
data class WatchOption(val service: StreamingService, val url: String, val kind: String)

data class SearchHit(val show: Show, val options: List<WatchOption>)

/**
 * Title search across streaming services using the Streaming Availability API
 * (https://www.movieofthenight.com/about/api). Needs a free API key, either a RapidAPI
 * key or a "motn-key-..." key from movieofthenight.com.
 */
class StreamingSearch(
    private val apiKey: String,
    private val country: String = "us",
    private val http: OkHttpClient = LanHttp.client,
) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    suspend fun search(title: String, myServices: Set<String>): List<SearchHit> = withContext(Dispatchers.IO) {
        val direct = apiKey.startsWith("motn-key-")
        val base = if (direct) "https://api.movieofthenight.com/v4" else "https://streaming-availability.p.rapidapi.com"
        val url = "$base/shows/search/title".toHttpUrl().newBuilder()
            .addQueryParameter("title", title)
            .addQueryParameter("country", country)
            .addQueryParameter("series_granularity", "show")
            .addQueryParameter("output_language", "en")
            .build()
        val req = Request.Builder().url(url).apply {
            if (direct) header("X-API-Key", apiKey)
            else header("X-RapidAPI-Key", apiKey).header("X-RapidAPI-Host", "streaming-availability.p.rapidapi.com")
        }.build()
        val body = try {
            http.newCall(req).execute().use { resp ->
                when (resp.code) {
                    401, 403 -> throw IOException("The search API key was rejected. Check it in Settings.")
                    429 -> throw IOException("Search limit reached for today on the free plan.")
                }
                if (!resp.isSuccessful) throw IOException("Search failed (HTTP ${resp.code})")
                resp.body!!.string()
            }
        } catch (e: IOException) {
            throw e
        }
        parse(body, myServices)
    }

    internal fun parse(body: String, myServices: Set<String>): List<SearchHit> {
        val shows = json.decodeFromString<List<Show>>(body)
        return shows.map { show -> SearchHit(show, optionsFor(show, myServices)) }
            .sortedByDescending { it.options.isNotEmpty() }
    }

    private fun optionsFor(show: Show, myServices: Set<String>): List<WatchOption> {
        val opts = show.streamingOptions[country].orEmpty()
        val rank = mapOf("subscription" to 0, "free" to 1, "addon" to 2, "rent" to 3, "buy" to 4)
        return opts
            .filter { it.service.id in myServices && (it.type == "subscription" || it.type == "free" || it.type == "addon") }
            .sortedBy { rank[it.type] ?: 9 }
            .distinctBy { it.service.id }
            .mapNotNull { o ->
                val svc = Services.byApiId(o.service.id) ?: return@mapNotNull null
                WatchOption(svc, o.videoLink ?: o.link, o.type)
            }
    }
}
