package app.tvremote.core.search

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    /** When the catalog first saw this option (Unix seconds); for an episode, soon after it dropped. */
    val availableSince: Long? = null,
)

@Serializable
data class VerticalImage(
    val w240: String? = null,
    val w360: String? = null,
    val w480: String? = null,
    val w600: String? = null,
    val w720: String? = null,
)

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
    val lastAirYear: Int? = null,
    /** Average of online ratings, 0-100. */
    val rating: Int? = null,
    val seasonCount: Int? = null,
    val imageSet: ImageSet? = null,
    val streamingOptions: Map<String, List<StreamingOption>> = emptyMap(),
    val seasons: List<Season>? = null,
    /** Where a series was made, from TMDB ("US", "GB"); null when unknown. */
    val country: String? = null,
    /** What sort of movie it is in a word or two ("Adventure", "Rom-com"), from TMDB's genres; see [Tmdb.movieKind]. */
    val kind: String? = null,
    /** The day a series first aired ("2026-11-04"), from TMDB. */
    val premiered: String? = null,
    /** Its wide picture, from TMDB. */
    val wide: String? = null,
    /** How long a movie runs, in minutes, from TMDB. */
    val minutes: Int? = null,
) {
    val year: Int? get() = releaseYear ?: firstAirYear
    val poster: String? get() = imageSet?.verticalPoster?.let { it.w360 ?: it.w480 ?: it.w240 ?: it.w600 ?: it.w720 }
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
    /** The same title's page in the Apple TV app, if it's listed there; a fallback for apps that ignore links. */
    val appleTvUrl: String? = null,
    /** Set when [url] is still unknown (where-to-watch came from TMDB): the title to look the link up for. */
    val showId: String? = null,
    /** A channel sold inside the app (MGM+ in Prime Video). The title still plays in the app itself. */
    val channel: String? = null,
    /** Your YouTube TV recording of it: placed by the recording rules, never moved by your app order. */
    val recording: Boolean = false,
    /** Reached through the Hulu tile in Disney+: comes after a title's own app, whatever your order. */
    val throughHulu: Boolean = false,
    /** The title's own page, where [url] may start a video (a show's first episode) instead. */
    val page: String? = null,
) {
    /** Stands in for an episode that's out with no app known to have it: there's nothing to play. */
    val unlisted: Boolean get() = serviceId.isBlank()

    val label: String
        get() = when (kind) {
            "rent" -> "Rent${price?.let { " $it" } ?: ""}"
            "buy" -> "Buy${price?.let { " $it" } ?: ""}"
            "addon" -> if (channel != null) "$channel add-on" else "Add-on"
            "free" -> "Free"
            else -> when {
                viaHulu -> "Hulu in Disney+"
                channel != null -> "$channel channel"
                included -> "Included"
                else -> "Subscription"
            }
        }
}

/**
 * [season]: on Coming soon, the new season of a running series that premieres on [releaseDate]
 * (null for a brand-new show or a movie). [pay]: how a movie can be paid for before it's on one of
 * your apps ([PayWay]), when that was already looked up with the list. [theaters]: [releaseDate] is the
 * day it opens in theaters, not a day you can watch it at home. [episode]: listed for this one episode
 * (its Christmas one).
 */
data class SearchHit(val show: Show, val options: List<WatchOption>, val releaseDate: String? = null, val season: Int? = null, val pay: PayWay? = null, val theaters: Boolean = false, val episode: EpisodeAt? = null) {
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

    /**
     * Title search, ranked so the likely pick comes first: how well the title matches,
     * how popular it has been this past year, its rating, how recent it is, and whether
     * it's on your services. Popularity comes from a second, parallel query; if that one
     * fails the search still works on the other signals.
     */
    suspend fun search(title: String, myServices: MyApps): List<SearchHit> = withContext(Dispatchers.IO) {
        coroutineScope {
            val byTitle = async {
                val url = "$base/shows/search/title".toHttpUrl().newBuilder()
                    .addQueryParameter("title", title)
                    .addQueryParameter("country", country)
                    .addQueryParameter("series_granularity", "show")
                    .addQueryParameter("output_language", "en")
                    .build()
                json.decodeFromString<List<Show>>(get(url))
            }
            val popular = async {
                runCatching {
                    val url = "$base/shows/search/filters".toHttpUrl().newBuilder()
                        .addQueryParameter("country", country)
                        .addQueryParameter("keyword", title)
                        .addQueryParameter("order_by", "popularity_1year")
                        .addQueryParameter("order_direction", "desc")
                        .addQueryParameter("series_granularity", "show")
                        .addQueryParameter("output_language", "en")
                        .build()
                    json.decodeFromString<FilterPage>(get(url)).shows
                }.getOrDefault(emptyList())
            }
            rank(title, byTitle.await(), popular.await(), myServices)
        }
    }

    @Serializable
    internal data class FilterPage(val shows: List<Show> = emptyList())

    private fun get(url: okhttp3.HttpUrl): String {
        val req = Request.Builder().url(url).apply {
            if (direct) header("X-API-Key", apiKey)
            else header("X-RapidAPI-Key", apiKey).header("X-RapidAPI-Host", "streaming-availability.p.rapidapi.com")
        }.build()
        return http.newCall(req).execute().use { resp ->
                when (resp.code) {
                    401, 403 -> throw IOException("The search API key was rejected. Check it in Settings.")
                    429 -> throw IOException("The streaming-links API is out of free requests for this month.")
                }
                if (!resp.isSuccessful) throw IOException("Search failed (HTTP ${resp.code})")
                resp.body!!.string()
            }
    }

    internal fun parse(body: String, myServices: Set<String>, query: String = ""): List<SearchHit> = parse(body, MyApps(myServices), query)

    internal fun parse(body: String, myServices: MyApps, query: String = ""): List<SearchHit> =
        rank(query, json.decodeFromString<List<Show>>(body), emptyList(), myServices)

    internal fun rank(query: String, byTitle: List<Show>, popular: List<Show>, myServices: MyApps): List<SearchHit> {
        val popRank = popular.withIndex().associate { (i, s) -> s.id to i }
        // Popular titles whose name matches but that the title search missed.
        val extra = popular.filter { p -> byTitle.none { it.id == p.id } && Ranking.match(query, p.title) >= 40 }
        val nowYear = java.time.Year.now().value
        return (byTitle + extra).distinctBy { it.id }
            .map { show -> SearchHit(show, options(show.streamingOptions, myServices)) }
            .withIndex()
            .sortedByDescending { (apiOrder, hit) ->
                val show = hit.show
                var score = if (query.isBlank()) 0.0 else Ranking.match(query, show.title).toDouble()
                popRank[show.id]?.let { score += maxOf(12.0, 45.0 - it * 2.0) }
                score += ((show.rating ?: 55) - 55) * 0.35
                val year = show.lastAirYear ?: show.year
                if (year != null) score += when {
                    year > nowYear -> 6.0
                    year >= nowYear - 2 -> 12.0
                    year >= nowYear - 10 -> 5.0
                    else -> 0.0
                }
                if (hit.included.isNotEmpty()) score += 10.0 else if (hit.options.isNotEmpty()) score += 4.0
                score - apiOrder * 0.5 // the API's own order breaks ties
            }
            .map { it.value }
    }

    /** Full details of a series, with every season and episode and where each one streams. */
    suspend fun details(showId: String): Show = parseShow(detailsJson(showId))

    /** The raw reply for [details], so the app can keep it on disk and not ask again. */
    suspend fun detailsJson(showId: String): String = withContext(Dispatchers.IO) {
        val url = "$base/shows/$showId".toHttpUrl().newBuilder()
            .addQueryParameter("country", country)
            .addQueryParameter("series_granularity", "episode")
            .addQueryParameter("output_language", "en")
            .build()
        get(url)
    }

    /** A title with where it streams in every country (one request, no episodes). */
    suspend fun everywhere(showId: String): Show = withContext(Dispatchers.IO) {
        val url = "$base/shows/$showId".toHttpUrl().newBuilder()
            .addQueryParameter("series_granularity", "show")
            .addQueryParameter("output_language", "en")
            .build()
        parseShow(get(url))
    }

    fun parseShow(body: String): Show = json.decodeFromString<Show>(body)

    /** Title search only (one request), for when there's no TMDB key. */
    suspend fun searchTitle(title: String, myServices: MyApps): List<SearchHit> = withContext(Dispatchers.IO) {
        val url = "$base/shows/search/title".toHttpUrl().newBuilder()
            .addQueryParameter("title", title)
            .addQueryParameter("country", country)
            .addQueryParameter("series_granularity", "show")
            .addQueryParameter("output_language", "en")
            .build()
        rank(title, json.decodeFromString<List<Show>>(get(url)), emptyList(), myServices)
    }

    /** Every way to watch, sorted: included with your services first, then add-ons, rent, buy (cheapest first). */
    fun options(byCountry: Map<String, List<StreamingOption>>, myServices: Set<String>): List<WatchOption> =
        options(byCountry, MyApps(myServices))

    /**
     * Every way to watch, sorted: your apps first in your order, then add-ons, rent, buy (cheapest
     * first). A Prime Video channel you get ([MyApps.primeChannels], like MGM+) counts as yours.
     */
    fun options(byCountry: Map<String, List<StreamingOption>>, apps: MyApps): List<WatchOption> {
        val myServices = apps.services
        val rank = mapOf("subscription" to 0, "free" to 0, "addon" to 2, "rent" to 3, "buy" to 4)
        val raw = byCountry[country].orEmpty()
        // Hulu titles inside Disney+ are listed as a Disney+ "add-on" (the Hulu tile). With Disney+
        // that's a normal Disney+ title with its own Disney+ link, so it counts as included.
        // Only the Hulu add-on: other Disney+ add-ons (like Paramount+ with Showtime through Hulu)
        // are separate paid subscriptions and must not be treated as Disney+ titles.
        fun isHuluAddon(a: Addon?) = a == null || listOfNotNull(a.id, a.name).any { "hulu" in it.lowercase() }
        fun disneyHulu(o: StreamingOption) = o.service.id == "disney" && o.type == "addon" && isHuluAddon(o.addon) && ("disney" in myServices || "hulu" in myServices)
        // A channel inside Prime Video (MGM+): its name, and whether it's one you get.
        fun primeChannel(o: StreamingOption) = if (o.service.id == "prime" && o.type == "addon") (o.addon?.name ?: o.addon?.id)?.let(MyApps::displayName) else null
        fun yourChannel(o: StreamingOption) = primeChannel(o)?.let { apps.hasPrimeChannel(it) || o.addon?.id?.let(apps::hasPrimeChannel) == true } == true
        val hasDisney = raw.any { it.service.id == "disney" && (it.type == "subscription" || disneyHulu(it)) }
        val huluAddonUrls = raw.filter { disneyHulu(it) }.map { it.videoLink ?: it.link }.toSet()
        val appleTvUrl = raw.firstOrNull { it.service.id == "apple" && it.link.contains("tv.apple.com") }?.link
        return raw
            .mapNotNull { o ->
                // Hulu titles are watched inside Disney+ when the user has Disney+ (the Hulu tile in Disney+).
                // A Hulu add-on is a paid channel inside Hulu (Paramount+ with Showtime for Dexter:
                // Resurrection), not a Hulu title: it stays a paid add-on, never "Play on Disney+".
                val huluInDisney = o.service.id == "hulu" && (o.type == "subscription" || o.type == "free") && ("disney" in myServices || "hulu" in myServices)
                if (huluInDisney && hasDisney) return@mapNotNull null // Disney+ already lists it directly
                val serviceId = if (huluInDisney) "disney" else o.service.id
                val channelMine = yourChannel(o)
                val included = o.type == "free" || (o.type == "subscription" && serviceId in myServices) || disneyHulu(o) || huluInDisney || channelMine
                WatchOption(
                    serviceId = serviceId,
                    serviceName = Services.byApiId(serviceId)?.displayName ?: o.service.name,
                    service = Services.byApiId(serviceId),
                    url = o.videoLink ?: o.link,
                    page = o.link,
                    kind = if (disneyHulu(o) || huluInDisney || channelMine) "subscription" else o.type,
                    price = o.price?.formatted,
                    included = included,
                    viaHulu = huluInDisney,
                    appleTvUrl = appleTvUrl,
                    channel = primeChannel(o),
                    throughHulu = huluInDisney || disneyHulu(o) || (o.videoLink ?: o.link) in huluAddonUrls,
                )
            }
            .distinctBy { Triple(it.serviceId, it.kind, it.channel) }
            .let(::oneEachApp)
            .sortedWith(
                compareBy<WatchOption> { if (it.included) 0 else 1 }
                    // A title's own app beats reaching it through Hulu in Disney+.
                    .thenBy { if (it.viaHulu || it.throughHulu) 1 else 0 }
                    // Your apps in your order.
                    .thenBy { if (it.included) apps.rank(it.serviceId) else 0 }
                    // In the same app, the plain app before a channel inside it.
                    .thenBy { if (it.channel != null) 1 else 0 }
                    .thenBy { rank[it.kind] ?: 9 }
                    .thenBy { it.price?.filter { c -> c.isDigit() || c == '.' }?.toDoubleOrNull() ?: 0.0 },
            )
    }
}

/** How well a title matches what was typed, 0-100. */
object Ranking {
    private val small = setOf("of", "the", "and", "a", "an", "in", "on", "to", "for", "at", "with")

    /** Lowercase words with punctuation gone, "&" read as "and", and a leading "the"/"a" dropped. */
    internal fun norm(s: String) = s.lowercase().replace("&", " and ").replace("+", " plus ")
        .replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        .removePrefix("the ").removePrefix("a ")

    /** Under four letters: most likely the start of a word still being typed ("sev", "th"). */
    fun isPartial(query: String) = norm(query).replace(" ", "").length < 4 && query.trim().length < 4

    /**
     * How well [query] names [title], 0-100: exact 100, abbreviation of it ("SVU" for "Law & Order:
     * Special Victims Unit", "GOT", "HIMYM") 80, start of it 75, the title with a typo or two 70,
     * every typed word found (as a word start, a typo of one or an abbreviation of a run of words)
     * 55, or 50 when a typo was needed, a piece of it 45, else 10.
     */
    fun match(query: String, title: String): Int {
        val q = norm(query)
        val t = norm(title)
        if (q.isEmpty()) return 0
        val words = t.split(' ')
        val qWords = q.split(' ')
        return when {
            t == q -> 100
            q.length >= 3 && ' ' !in q && isAbbreviation(q, title) -> 80
            t.startsWith(q) -> 75
            q.length >= 5 && close(q, t, if (q.length >= 8) 2 else 1) -> 70
            qWords.all { qw -> words.any { it.startsWith(qw) } || initialsOfRun(qw, words) } -> 55
            qWords.all { qw -> words.any { it.startsWith(qw) || typo(qw, it) } || initialsOfRun(qw, words) } -> 50
            t.contains(q) -> 45
            else -> 10
        }
    }

    /** [q] is the initials of the whole title, or of the part before or after a colon or dash. */
    private fun isAbbreviation(q: String, title: String): Boolean {
        if (q.length > 8) return false
        val parts = listOf(title) + title.split(':', '-', '\u2013', '\u2014').let { if (it.size > 1) it else emptyList() }
        return parts.any { part ->
            // Here a leading "the" counts: "TWD" is The Walking Dead.
            val w = part.lowercase().replace("&", " and ").replace(Regex("[^a-z0-9 ]"), " ").split(' ').filter { it.isNotEmpty() }
            if (w.size < 2) return@any false
            val all = w.joinToString("") { it.take(1) }
            val big = w.filter { it !in small }.joinToString("") { it.take(1) }
            q == all || q == big || (w.first() == "the" && q == all.drop(1))
        }
    }

    /** [qw] spells the first letters of 2+ title words in a row ("svu" in "law and order special victims unit"). */
    private fun initialsOfRun(qw: String, words: List<String>): Boolean {
        if (qw.length < 3 || qw.length > 6 || qw.any { it.isDigit() }) return false
        val firsts = words.joinToString("") { it.take(1) }
        return words.size >= qw.length && firsts.contains(qw)
    }

    /** One wrong, missing, extra or swapped letter in a word of 4+ letters (two from 8). */
    private fun typo(qw: String, word: String): Boolean {
        if (qw.length < 4) return false
        val max = if (qw.length >= 8) 2 else 1
        // The word may still be being typed: compare with the start of the title word too.
        return close(qw, word, max) || (word.length > qw.length && close(qw, word.take(qw.length), max))
    }

    /** Damerau-Levenshtein distance of [a] and [b] is at most [max]. */
    internal fun close(a: String, b: String, max: Int): Boolean {
        if (kotlin.math.abs(a.length - b.length) > max) return false
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length] <= max
    }

    /**
     * Abbreviations people type that TMDB doesn't know: what to search for instead (as well).
     * Ones TMDB finds on its own, or that are a title's initials (SVU, TWD, HIMYM, LOTR), need no entry.
     */
    private val aliases = mapOf(
        "got" to "game of thrones", "hotd" to "house of the dragon", "tlou" to "the last of us",
        "bcs" to "better call saul", "iasip" to "always sunny in philadelphia", "oitnb" to "orange is the new black",
        "ahs" to "american horror story", "tbbt" to "the big bang theory", "snl" to "saturday night live",
        "gbbo" to "great british bake off", "rop" to "the rings of power", "aot" to "attack on titan",
        "tng" to "star trek the next generation", "ds9" to "star trek deep space nine", "b99" to "brooklyn nine-nine",
        "hp" to "harry potter", "sw" to "star wars", "mcu" to "marvel",
    )

    /** What [query] is short for, if it's a known abbreviation ("got" is "game of thrones"). */
    fun alias(query: String): String? = aliases[norm(query).replace(" ", "")]

    /**
     * A second, looser search to try when the first found nothing that matches well: "&" for
     * "and", without a trailing abbreviation or the word most likely mistyped. Null when there's
     * nothing looser to try.
     */
    fun loosen(query: String): String? {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val out = when {
            words.size >= 3 && words.last().length <= 5 -> words.dropLast(1)
            // Two or more words: drop the longest (the later one on a tie), where a typo most likely is.
            words.size >= 2 -> words.toMutableList().also { it.removeAt(it.indices.last { i -> it[i].length == it.maxOf { w -> w.length } }) }
            // One word: its start, where typos are rare (TMDB matches the start of a word).
            words.size == 1 && words[0].length >= 5 -> listOf(words[0].take(maxOf(4, (words[0].length * 3 + 4) / 5)))
            else -> return null
        }.joinToString(" ") { if (it.equals("and", true)) "&" else it }
        return out.takeIf { it.length >= 2 && !it.equals(query.trim(), true) }
    }
}

/** How paying is a way to watch a title that none of your apps has yet. */
enum class PayWay {
    /** It isn't, or there's no need: one of your apps has it. */
    NONE,
    /** Out to rent now (and usually to buy). */
    RENT,
    /** Out to buy now, not to rent. */
    BUY,
    /** Not out yet, and coming only to rent or buy. */
    LATER,
    /** Another way that costs extra, such as an add-on channel. */
    OTHER;

    companion object {
        /** From the ways out now, none of them on your apps. */
        fun of(options: List<WatchOption>): PayWay = when {
            options.isEmpty() || options.any { it.included } -> NONE
            options.any { it.kind == "rent" } -> RENT
            options.any { it.kind == "buy" } -> BUY
            else -> OTHER
        }
    }
}
