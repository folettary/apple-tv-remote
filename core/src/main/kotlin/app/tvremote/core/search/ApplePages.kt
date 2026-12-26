package app.tvremote.core.search

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * A title's page in the Apple TV app, from Apple's own search (the one behind tv.apple.com): free,
 * no key, no monthly quota. For the apps that only play through that page (Paramount+, Peacock)
 * when the streaming catalog lists none. [get] fetches a URL's text, null when it can't.
 *
 * It answers only when it's sure: the same title, the same kind and about the same year, and for
 * an episode the same number and the same name. A wrong page would be worse than none.
 */
class ApplePages(private val get: suspend (String) -> String?) {

    /** The show's or movie's page, or null when Apple lists no such title. */
    suspend fun titlePage(title: String, year: Int?, series: Boolean): String? =
        get(searchUrl(title))?.let { pick(it, title, year, series) }

    /**
     * One episode's own page. Apple lists a show's episodes in order, a few at a time, so a long
     * show's is found by halving the list. [name]: the episode's title, which must agree.
     */
    suspend fun episodePage(showPage: String, season: Int, number: Int, name: String?): String? {
        val show = idOf(showPage) ?: return null
        var low = 0
        var high = Int.MAX_VALUE
        // The start of the list first (it also says how long the list is), then the middle of what's left.
        var at = 0
        repeat(MAX_PAGES) {
            val page = get(episodesUrl(show, at))?.let(::episodes) ?: return null
            val first = page.list.firstOrNull() ?: return null
            page.list.firstOrNull { it.season == season && it.number == number }?.let { return it.url.takeIf { _ -> sameName(name, it.title) } }
            high = minOf(high, page.total)
            val last = page.list.last()
            when {
                before(season, number, first) -> high = at
                before(season, number, last) -> return null // It would be on this page.
                else -> low = at + page.list.size
            }
            if (low >= high) return null
            at = ((low + high - PAGE) / 2).coerceAtLeast(low)
        }
        return null
    }

    companion object {
        internal const val PAGE = 10
        private const val MAX_PAGES = 8
        private const val BASE = "https://uts-api.itunes.apple.com/uts/v3"
        /** What tv.apple.com itself sends: the US store, in English, and its fixed public client values. */
        private const val CLIENT = "caller=web&sf=143441&v=90&pfm=appletv&locale=en-US&utscf=OjAAAAAAAAA~" +
            "&utsk=6e3013c6d6fae3c2%3A%3A%3A%3A%3A%3A235656c069bb0efb"
        private val json = Json { ignoreUnknownKeys = true }

        fun searchUrl(title: String) = "$BASE/search?$CLIENT&searchTerm=" + URLEncoder.encode(title, "UTF-8").replace("+", "%20")
        fun episodesUrl(showId: String, from: Int) = "$BASE/shows/$showId/episodes?$CLIENT&nextToken=$from:$PAGE"

        /** "umc.cmc.…" in a tv.apple.com link. */
        fun idOf(page: String): String? = Regex("/(umc\\.cmc\\.[a-z0-9]+)").find(page)?.groupValues?.get(1)

        /** A show's page, not one episode's. */
        fun isShowPage(url: String) = "tv.apple.com" in url && "/show/" in url

        internal fun pick(body: String, title: String, year: Int?, series: Boolean): String? {
            val shelves = data(body)?.obj("canvas")?.get("shelves") as? JsonArray ?: return null
            val kind = if (series) "Show" else "Movie"
            val same = shelves.flatMap { (it as? JsonObject)?.get("items") as? JsonArray ?: emptyList() }
                .filterIsInstance<JsonObject>()
                .filter { it.text("type") == kind && Ranking.norm(it.text("title").orEmpty()) == Ranking.norm(title) }
                .mapNotNull { o -> o.text("url")?.takeIf { "tv.apple.com" in it }?.let { it to yearOf(o) } }
                .distinct()
            if (year == null) return same.map { it.first }.singleOrNull()
            return same.filter { it.second == null || abs(it.second!! - year) <= 1 }
                .minByOrNull { abs((it.second ?: (year + 1)) - year) }?.first
        }

        internal class Ep(val season: Int, val number: Int, val title: String, val url: String)
        internal class EpPage(val list: List<Ep>, val total: Int)

        internal fun episodes(body: String): EpPage? {
            val d = data(body) ?: return null
            val list = (d["episodes"] as? JsonArray)?.filterIsInstance<JsonObject>()?.mapNotNull { o ->
                Ep(o.int("seasonNumber") ?: return@mapNotNull null, o.int("episodeNumber") ?: return@mapNotNull null,
                    o.text("title").orEmpty(), o.text("url")?.takeIf { "tv.apple.com" in it } ?: return@mapNotNull null)
            } ?: return null
            return EpPage(list, d.int("totalEpisodeCount") ?: list.size)
        }

        private fun before(season: Int, number: Int, e: Ep) = season < e.season || (season == e.season && number < e.number)

        /** Shows can be numbered differently there: the names must agree too, unless either has no real one. */
        private fun sameName(mine: String?, apples: String) = mine != null &&
            (EpisodeMatch.generic(mine) || EpisodeMatch.generic(apples) || EpisodeMatch.similarity(mine, apples) >= EpisodeMatch.TITLE_MATCH)

        private fun data(body: String) = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()?.obj("data")
        private fun JsonObject.obj(k: String) = get(k) as? JsonObject
        private fun JsonObject.text(k: String) = runCatching { get(k)?.jsonPrimitive?.contentOrNull }.getOrNull()
        private fun JsonObject.int(k: String) = runCatching { get(k)?.jsonPrimitive?.intOrNull }.getOrNull()
        private fun yearOf(o: JsonObject) = runCatching { o["releaseDate"]?.jsonPrimitive?.longOrNull }.getOrNull()
            ?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).year }
    }
}
