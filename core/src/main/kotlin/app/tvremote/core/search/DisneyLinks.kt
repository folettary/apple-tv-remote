package app.tvremote.core.search

/**
 * A Hulu title's own page in Disney+, which every kind of player opens like any other Disney+ title.
 * Hulu and Disney+ share title ids: hulu.com/series/futurama-<id> is disneyplus.com/browse/entity-<id>,
 * and the same goes for movies and episodes (hulu.com/watch/<id> is disneyplus.com/play/<id>). Disney+ also uses that id in every country, so a title whose US
 * listing helps with neither is found through another country's.
 */
object DisneyLinks {
    private const val UUID = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"
    private val entity = Regex("""/browse/entity-($UUID)(?=[/?#]|$)""")
    private val huluTitle = Regex("""/(?:series|movie)/(?:[^/?#]*-)?($UUID)(?=[/?#]|$)""")

    private fun onSite(url: String, site: String): Boolean =
        runCatching { java.net.URI(url.trim()).host?.lowercase() }.getOrNull()?.let { it == site || it.endsWith(".$site") } == true

    fun isDisney(url: String): Boolean = onSite(url, "disneyplus.com")

    private fun page(id: String) = "https://www.disneyplus.com/browse/entity-${id.lowercase()}"

    private val huluVideo = Regex("""/watch/($UUID)(?=[/?#]|$)""")

    /** The Disney+ link that plays a Hulu episode's link. Null for anything else. */
    fun episodeFromHulu(url: String): String? =
        if (onSite(url, "hulu.com")) huluVideo.find(url.trim())?.groupValues?.get(1)?.let { "https://www.disneyplus.com/play/${it.lowercase()}" } else null

    /** The Disney+ page for a Hulu show or movie link. Null for anything else: an episode's link (/watch/) has its own id. */
    fun fromHulu(url: String): String? =
        if (onSite(url, "hulu.com")) huluTitle.find(url.trim())?.groupValues?.get(1)?.let(::page) else null

    /**
     * The Disney+ link for a title from its listings by country: [home]'s own Disney+ link, else the
     * one its Hulu link stands for, else the page id most other countries use. Null when there's none.
     */
    fun titleLink(byCountry: Map<String, List<StreamingOption>>, home: String = "us"): String? {
        // A paid channel inside Disney+ isn't the title in Disney+; the Hulu tile is.
        fun inDisney(o: StreamingOption) = o.service.id == "disney" && isDisney(o.link) &&
            (o.type == "subscription" || (o.type == "addon" && listOfNotNull(o.addon?.id, o.addon?.name).any { "hulu" in it.lowercase() }))
        val here = byCountry[home].orEmpty()
        here.firstOrNull(::inDisney)?.let { return it.link }
        here.filter { it.service.id == "hulu" && it.type in setOf("subscription", "free") }.firstNotNullOfOrNull { fromHulu(it.link) }?.let { return it }
        val ids = byCountry.filterKeys { it != home }.values
            .flatMap { l -> l.filter(::inDisney).mapNotNull { entity.find(it.link)?.groupValues?.get(1)?.lowercase() }.distinct() }
        return ids.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key?.let(::page)
    }

    /** [o], a Hulu title, as the plain Disney+ title it is at [link]. */
    fun asDisney(o: WatchOption, link: String): WatchOption {
        val disney = Services.byApiId("disney")!!
        return o.copy(serviceId = disney.apiId, serviceName = disney.displayName, service = disney, url = link, viaHulu = false)
    }
}
