package app.tvremote.core.roku

import app.tvremote.core.search.StreamingService
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A Roku deep link: open [appId] at [contentId], which is a [mediaType] (movie, series, episode). */
data class RokuDeepLink(val appId: String, val contentId: String, val mediaType: String, val confirmed: Boolean)

/**
 * How the streaming services map onto Roku. Roku links need each app's own title id; for
 * Netflix and Disney+ that's the same id as in their web links. For the others it's the
 * best guess from the web link, and the app offers its search if the guess doesn't land.
 */
object RokuLinks {
    /** Roku channel ids for the services, by Streaming Availability id. */
    val channelIds = mapOf(
        "netflix" to "12",
        "hbo" to "61322",
        "disney" to "291097",
        "hulu" to "2285",
        "apple" to "551012",
        "peacock" to "593099",
        "prime" to "13",
        "youtubetv" to "195316",
        "youtube" to "837",
        "paramount" to "31440",
    )

    /** Services whose Roku app is known to take the id from its web link. */
    private val confirmed = setOf("netflix", "disney")

    /** Finds the service's Roku app in what's installed: by known id first, then by name. */
    fun resolveApp(service: StreamingService, installed: Map<String, String>): String? {
        channelIds[service.apiId]?.takeIf { installed.isEmpty() || it in installed }?.let { return it }
        val lowered = installed.mapValues { it.value.lowercase() }
        for (hint in service.nameHints + service.displayName.lowercase()) {
            lowered.entries.firstOrNull { it.value == hint }?.let { return it.key }
        }
        for (hint in service.nameHints) {
            lowered.entries.firstOrNull { it.value.contains(hint) }?.let { return it.key }
        }
        return null
    }

    /**
     * Turns a service's web link into a Roku deep link. [series] says whether the title is a
     * show (null when unknown); [episode] is true for a link to one episode.
     */
    fun fromUrl(serviceId: String, url: String, series: Boolean?, episode: Boolean = false): RokuDeepLink? {
        val appId = channelIds[serviceId] ?: return null
        val u = url.toHttpUrlOrNull() ?: return null
        val segs = u.pathSegments.filter { it.isNotBlank() }
        val id: String? = when (serviceId) {
            "netflix" -> segs.zipWithNext().firstOrNull { it.first in setOf("title", "watch") }?.second?.takeIf { it.all(Char::isDigit) }
            "disney" -> segs.lastOrNull()?.removePrefix("entity-")
                ?.takeIf { Regex("[0-9a-fA-F-]{20,}").matches(it) }
                ?: segs.lastOrNull()
            "prime" -> u.queryParameter("asin") ?: u.queryParameter("gti")
                ?: segs.zipWithNext().firstOrNull { it.first in setOf("detail", "dp", "product") }?.second
                ?: segs.lastOrNull()
            "hbo" -> segs.lastOrNull { it.startsWith("urn:") } ?: segs.lastOrNull()
            "youtube" -> u.queryParameter("v") ?: segs.lastOrNull()
            else -> segs.lastOrNull()
        }
        if (id.isNullOrBlank()) return null
        val isWatch = serviceId == "netflix" && segs.firstOrNull() == "watch"
        val mediaType = when {
            // Netflix on Roku plays a /watch/ id (movie or episode) only as "movie"; "episode" left it
            // on a loading spinner on Ryan's Rokus (Dec 20). Its /title/ ids open as "series" or "movie".
            isWatch -> "movie"
            serviceId == "netflix" && episode -> "movie"
            episode -> "episode"
            series == false -> "movie"
            series == true -> "series"
            else -> "series"
        }
        return RokuDeepLink(appId, id, mediaType, serviceId in confirmed)
    }
}
