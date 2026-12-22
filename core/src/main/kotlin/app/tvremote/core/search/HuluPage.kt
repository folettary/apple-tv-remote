package app.tvremote.core.search

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.time.LocalDate

/** One episode as Hulu (and so Disney+) numbers it. [id] opens it in Disney+. */
@Serializable
data class HuluEpisode(val season: Int, val number: Int, val title: String, val id: String, val date: String? = null) {
    val link: String get() = "https://www.disneyplus.com/play/$id"
}

/**
 * A show's page on hulu.com, which lists every episode with the number Disney+ gives it and the id
 * Disney+ plays it by. The link catalog files Disney+'s seasons by number into TMDB's seasons, so a
 * show the two number differently ends up with links missing: Futurama is 14 seasons there and 11
 * on TMDB, and its last three had none.
 */
object HuluPage {
    private val uuid = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    private val data = Regex("""<script id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

    fun url(seriesId: String) = "https://www.hulu.com/series/$seriesId"

    /** The show's id on Hulu, when it's a Hulu show here. */
    fun seriesId(byCountry: Map<String, List<StreamingOption>>, home: String = "us"): String? {
        val here = byCountry[home].orEmpty()
        if (here.none { it.service.id == "hulu" && it.type in setOf("subscription", "free") } &&
            here.none { it.service.id == "disney" && it.type == "addon" && "hulu" in listOfNotNull(it.addon?.id, it.addon?.name).joinToString().lowercase() }) return null
        val link = DisneyLinks.titleLink(mapOf(home to here)) ?: return null
        return uuid.find(link)?.value?.lowercase()
    }

    /** The show's episodes in its page's html; empty when it isn't the page we know. */
    fun parse(html: String, seriesId: String): List<HuluEpisode> {
        val root = data.find(html)?.groupValues?.get(1)?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } ?: return emptyList()
        val out = LinkedHashMap<String, HuluEpisode>()
        fun text(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        fun walk(e: JsonElement) {
            when (e) {
                is JsonArray -> e.forEach(::walk)
                is JsonObject -> {
                    val id = text(e, "id")?.lowercase()
                    val season = (e["season"] as? JsonPrimitive)?.intOrNull
                    val number = (e["number"] as? JsonPrimitive)?.intOrNull
                    // Only this show's: the page also suggests others.
                    if (text(e, "type") == "episode" && id != null && uuid.matches(id) && season != null && number != null &&
                        text(e, "href")?.lowercase()?.contains(seriesId.lowercase()) == true
                    ) out.getOrPut(id) { HuluEpisode(season, number, text(e, "name").orEmpty(), id, text(e, "premiereDate")?.take(10)) }
                    e.values.forEach(::walk)
                }
                else -> Unit
            }
        }
        walk(root)
        return out.values.toList()
    }

    /**
     * Each of [ours] (by key, "S11E1") to the same episode on Hulu, matched by title ([EpisodeMatch]).
     * One that two of Hulu's could be is left out rather than guessed. One titled another way
     * ("30% Iron Chef", "Thirty Percent Iron Chef") is the one between its neighbours' there.
     */
    fun place(theirs: List<HuluEpisode>, ours: List<EpisodeMatch.Ep>): Map<String, HuluEpisode> {
        val found = theirs.mapNotNull { h ->
            val day = h.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            EpisodeMatch.find(EpisodeMatch.Ep(h.season, h.number, h.title, day), ours)?.let { it.key to h }
        }.groupBy({ it.first }, { it.second })
        val placed = found.filterValues { it.size == 1 }.mapValues { it.value.single() }
        val taken = found.values.flatten().mapTo(HashSet()) { it.id }
        val between = ours.filter { it.key !in found }.mapNotNull { e ->
            val before = placed["S${e.season}E${e.number - 1}"] ?: return@mapNotNull null
            val after = placed["S${e.season}E${e.number + 1}"] ?: return@mapNotNull null
            if (before.season != after.season || after.number - before.number != 2) return@mapNotNull null
            theirs.singleOrNull { it.season == before.season && it.number == before.number + 1 && it.id !in taken }?.let { e.key to it }
        }
        return placed + between
    }
}
