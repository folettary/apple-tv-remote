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
    /** iPhone bundle ids, used only to look up the app icon when they differ from tvOS. */
    val iconBundleIds: List<String> = emptyList(),
)

object Services {
    val all = listOf(
        StreamingService("netflix", "Netflix", listOf("com.netflix.Netflix"), listOf("netflix"), "#E50914"),
        StreamingService("hbo", "HBO Max", listOf("com.wbd.stream", "com.hbo.hbonow"), listOf("hbo max", "max"), "#002BE7"),
        StreamingService("apple", "Apple TV", listOf("com.apple.TVWatchList"), listOf("tv", "apple tv"), "#000000", listOf("com.apple.tv")),
        StreamingService("disney", "Disney+", listOf("com.disney.disneyplus"), listOf("disney+", "disney"), "#113CCF"),
        StreamingService("paramount", "Paramount+", listOf("com.cbsvideo.app", "com.cbsi.cbsaccess"), listOf("paramount+", "paramount"), "#0064FF"),
        StreamingService("peacock", "Peacock", listOf("com.peacocktv.peacock", "com.peacocktv.peacocktvapp"), listOf("peacock"), "#000000", listOf("com.peacocktv.peacocktvapp")),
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
data class Price(val formatted: String? = null)

@Serializable
data class Addon(val id: String? = null, val name: String? = null)

@Serializable
data class StreamingOption(
    val service: ServiceInfo,
    val type: String,
    val link: String,
    val videoLink: String? = null,
    val quality: String? = null,
    val price: Price? = null,
    val addon: Addon? = null,
)

@Serializable
data class VerticalImage(val w240: String? = null, val w360: String? = null, val w480: String? = null)

@Serializable
data class ImageSet(val verticalPoster: VerticalImage? = null)

@Serializable
data class Episode(
    val title: String = "",
    val overview: String? = null,
    val airYear: Int? = null,
    val streamingOptions: Map<String, List<StreamingOption>> = emptyMap(),
)

@Serializable
data class Season(
    val title: String = "",
    val firstAirYear: Int? = null,
    val episodes: List<Episode>? = null,
    val streamingOptions: Map<String, List<StreamingOption>> = emptyMap(),
)

@Serializable
data class Show(
    val id: String,
    val title: String,
    val imdbId: String? = null,
    val showType: String,
    val overview: String = "",
    val releaseYear: Int? = null,
    val firstAirYear: Int? = null,
    val imageSet: ImageSet? = null,
    val streamingOptions: Map<String, List<StreamingOption>> = emptyMap(),
    val seasons: List<Season>? = null,
) {
    val year: Int? get() = releaseYear ?: firstAirYear
    val poster: String? get() = imageSet?.verticalPoster?.let { it.w360 ?: it.w240 ?: it.w480 }
    val isSeries: Boolean get() = showType == "series"
}

/**
 * One way to watch something. [included] means it costs nothing extra: a service you
 * subscribe to, or a free service. [service] is null for services the app has no Apple TV
 * mapping for; those still open through their link.
 */
data class WatchOption(
    val serviceId: String,
    val serviceName: String,
    val service: StreamingService?,
    val url: String,
    val kind: String, // subscription, free, addon, rent, buy
    val price: String?,
    val included: Boolean,
    /** A Hulu title that will be opened in Disney+. */
    val viaHulu: Boolean = false,
) {
    val label: String
        get() = when (kind) {
            "rent" -> "Rent${price?.let { " $it" } ?: ""}"
            "buy" -> "Buy${price?.let { " $it" } ?: ""}"
            "addon" -> "Add-on"
            "free" -> "Free"
            else -> when {
                viaHulu -> "Hulu in Disney+"
                included -> "Included"
                else -> "Subscription"
            }
        }
}

data class SearchHit(val show: Show, val options: List<WatchOption>) {
    val included: List<WatchOption> get() = options.filter { it.included }
    val other: List<WatchOption> get() = options.filterNot { it.included }
}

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

    private val direct = apiKey.startsWith("motn-key-")
    private val base = if (direct) "https://api.movieofthenight.com/v4" else "https://streaming-availability.p.rapidapi.com"

    suspend fun search(title: String, myServices: Set<String>): List<SearchHit> = withContext(Dispatchers.IO) {
        val url = "$base/shows/search/title".toHttpUrl().newBuilder()
            .addQueryParameter("title", title)
            .addQueryParameter("country", country)
            .addQueryParameter("series_granularity", "show")
            .addQueryParameter("output_language", "en")
            .build()
        parse(get(url), myServices)
    }

    private fun get(url: okhttp3.HttpUrl): String {
        val req = Request.Builder().url(url).apply {
            if (direct) header("X-API-Key", apiKey)
            else header("X-RapidAPI-Key", apiKey).header("X-RapidAPI-Host", "streaming-availability.p.rapidapi.com")
        }.build()
        return http.newCall(req).execute().use { resp ->
                when (resp.code) {
                    401, 403 -> throw IOException("The search API key was rejected. Check it in Settings.")
                    429 -> throw IOException("Search limit reached for today on the free plan.")
                }
                if (!resp.isSuccessful) throw IOException("Search failed (HTTP ${resp.code})")
                resp.body!!.string()
            }
    }

    internal fun parse(body: String, myServices: Set<String>): List<SearchHit> {
        val shows = json.decodeFromString<List<Show>>(body)
        return shows.map { show -> SearchHit(show, options(show.streamingOptions, myServices)) }
            .sortedWith(compareByDescending<SearchHit> { it.included.isNotEmpty() }.thenByDescending { it.options.isNotEmpty() })
    }

    /** Full details of a series, with every season and episode and where each one streams. */
    suspend fun details(showId: String): Show = withContext(Dispatchers.IO) {
        val url = "$base/shows/$showId".toHttpUrl().newBuilder()
            .addQueryParameter("country", country)
            .addQueryParameter("series_granularity", "episode")
            .addQueryParameter("output_language", "en")
            .build()
        json.decodeFromString<Show>(get(url))
    }

    /** Every way to watch, sorted: included with your services first, then add-ons, rent, buy (cheapest first). */
    fun options(byCountry: Map<String, List<StreamingOption>>, myServices: Set<String>): List<WatchOption> {
        val rank = mapOf("subscription" to 0, "free" to 0, "addon" to 2, "rent" to 3, "buy" to 4)
        val raw = byCountry[country].orEmpty()
        val hasDisney = raw.any { it.service.id == "disney" && it.type == "subscription" }
        return raw
            .mapNotNull { o ->
                // Hulu titles are watched inside Disney+ when the user has Disney+ (the Hulu tile in Disney+).
                val huluInDisney = o.service.id == "hulu" && o.type == "subscription" && "disney" in myServices && "hulu" !in myServices
                if (huluInDisney && hasDisney) return@mapNotNull null // Disney+ already lists it directly
                val serviceId = if (huluInDisney) "disney" else o.service.id
                val included = o.type == "free" || (o.type == "subscription" && serviceId in myServices)
                WatchOption(
                    serviceId = serviceId,
                    serviceName = Services.byApiId(serviceId)?.displayName ?: o.service.name,
                    service = Services.byApiId(serviceId),
                    url = o.videoLink ?: o.link,
                    kind = o.type,
                    price = o.price?.formatted,
                    included = included,
                    viaHulu = huluInDisney,
                )
            }
            .distinctBy { it.serviceId to it.kind }
            .sortedWith(
                compareBy<WatchOption> { if (it.included) 0 else 1 }
                    .thenBy { rank[it.kind] ?: 9 }
                    .thenBy { it.price?.filter { c -> c.isDigit() || c == '.' }?.toDoubleOrNull() ?: 0.0 },
            )
    }
}
