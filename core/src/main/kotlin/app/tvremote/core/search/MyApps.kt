package app.tvremote.core.search

/**
 * Your apps in your order, and the channels you pay for inside Prime Video (MGM+ and the like).
 * [order] holds service ids, best first; apps you have that it doesn't name come after it, in the
 * app's usual order. [primeChannels] holds channel names as you ticked them ("MGM+").
 */
data class MyApps(
    val services: Set<String>,
    val order: List<String> = emptyList(),
    val primeChannels: Set<String> = emptySet(),
) {
    /** Your apps, best first. Hulu is never one of them on its own (its titles open in Disney+). */
    val ranked: List<String> by lazy { rankedOrder(services, order) }

    /** Where an app sits in your order: 0 is your first app; apps you don't have come last. */
    fun rank(serviceId: String): Int = ranked.indexOf(serviceId).let { if (it < 0) 99 else it }

    /**
     * [options] in your order: your apps by rank (Hulu-in-Disney+ after a title's own app), then
     * the rest as they were (add-ons, rent, buy). A YouTube TV recording keeps its place: the
     * recording rules put it there, not your order.
     */
    fun arrange(options: List<WatchOption>): List<WatchOption> {
        if (options.size < 2) return options
        val sorted = options.filterNot { it.recording }.sortedWith(
            compareBy<WatchOption> { if (it.included) 0 else 1 }
                .thenBy { if (it.included && (it.viaHulu || it.throughHulu)) 1 else 0 }
                .thenBy { if (it.included) rank(it.serviceId) else 0 },
        ).iterator()
        return options.map { if (it.recording) it else sorted.next() }
    }

    private val channelKeys: Set<String> by lazy { primeChannels.map(::channelKey).toSet() }

    /** True when [channel] (any spelling: "MGM+", "MGM Plus", "mgmplus") is one you get through Prime Video. */
    fun hasPrimeChannel(channel: String?): Boolean =
        channel != null && "prime" in services && channelKey(channel) in channelKeys

    companion object {
        /** Your apps in your order: [order] first (only apps you have), then the rest in [Services.all]'s order. */
        fun rankedOrder(services: Set<String>, order: List<String>): List<String> {
            val known = Services.all.map { it.apiId }.filter { it != "hulu" }
            val mine = services.filter { it != "hulu" }
            val first = order.distinct().filter { it in mine }
            return first + known.filter { it in mine && it !in first } + mine.filter { it !in known && it !in first }.sorted()
        }

        /** One spelling for a channel name, so "MGM+", "MGM Plus" and "mgmplus" all match. */
        fun channelKey(name: String): String = name.lowercase()
            .replace("+", " plus ")
            .replace(Regex("\\b(amazon|prime video)\\s+channels?\\b"), " ")
            .replace(Regex("[^a-z0-9]"), "")

        /**
         * The channel's name when a TMDB provider is a channel sold inside Prime Video ("MGM Plus
         * Amazon Channel" is "MGM+"), else null.
         */
        fun primeChannelName(providerName: String): String? {
            val m = Regex("^(.+?)\\s+(amazon channel|prime video channel)s?$", RegexOption.IGNORE_CASE).find(providerName.trim()) ?: return null
            return displayName(m.groupValues[1])
        }

        /** "MGM Plus" reads as "MGM+", the way the channel spells itself. */
        fun displayName(raw: String): String = raw.trim()
            .replace(Regex("\\s+Plus\\b", RegexOption.IGNORE_CASE), "+")
            .replace(Regex("\\s+"), " ")
    }
}

/**
 * One Play per app: two ways into the same app of yours (Prime Video and "Prime Video with Ads",
 * or a subscription and a free listing of the same title) are one button. The one with a link
 * is kept, in the place of the first. A channel inside the app (MGM+ in Prime Video), a Hulu title
 * in Disney+, a YouTube TV recording and anything you'd pay for stay separate, since they're
 * labelled differently. Shows, movies and episodes alike.
 */
fun oneEachApp(options: List<WatchOption>): List<WatchOption> {
    if (options.size < 2) return options
    fun key(o: WatchOption) = Triple(o.serviceId, o.channel, o.viaHulu || o.throughHulu)
    val mine = options.filter { it.included && !it.recording }
    if (mine.distinctBy(::key).size == mine.size) return options
    val best = mine.groupBy(::key).mapValues { (_, l) -> l.firstOrNull { it.url.isNotBlank() } ?: l.first() }
    val seen = HashSet<Triple<String, String?, Boolean>>()
    return options.mapNotNull { o ->
        if (!o.included || o.recording) o
        else if (seen.add(key(o))) best.getValue(key(o)) else null
    }
}
