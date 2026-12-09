package app.tvremote.core.googletv

/**
 * How the streaming services open on Google TV. The TV hands a link to whichever app claims it,
 * so an app opens through its own web address, and a title through its web link.
 */
object GoogleTvLinks {
    /** The link that opens each service's app, by Streaming Availability id. Hulu lives in Disney+. */
    val appLinks = mapOf(
        "netflix" to "https://www.netflix.com/title",
        "hbo" to "https://play.hbomax.com",
        "apple" to "https://tv.apple.com",
        "disney" to "https://www.disneyplus.com",
        "hulu" to "https://www.disneyplus.com",
        "paramount" to "https://www.paramountplus.com",
        "peacock" to "https://www.peacocktv.com",
        "prime" to "https://app.primevideo.com",
        "youtubetv" to "https://tv.youtube.com",
        "youtube" to "https://www.youtube.com",
    )

    /** Android TV app packages, to name the app on screen. */
    val packages = mapOf(
        "com.netflix.ninja" to "Netflix",
        "com.wbd.stream" to "HBO Max",
        "com.hbo.hbonow" to "HBO Max",
        "com.apple.atve.androidtv.appletv" to "Apple TV",
        "com.disney.disneyplus" to "Disney+",
        "com.cbs.ott" to "Paramount+",
        "com.peacocktv.peacockandroid" to "Peacock",
        "com.amazon.amazonvideo.livingroom" to "Prime Video",
        "com.google.android.youtube.tvunplugged" to "YouTube TV",
        "com.google.android.youtube.tv" to "YouTube",
        "com.google.android.apps.tv.launcherx" to "Home",
        "com.google.android.tvlauncher" to "Home",
    )

    /** Services whose Google TV app goes straight to the title from its link (see [tvLink]). */
    val titleLinksWork = setOf("netflix", "disney", "apple", "prime", "youtube", "youtubetv")

    /**
     * The link to hand the TV for a title, or null when no app on the TV would take it (the TV
     * would open its web browser): only links on the host the service's app is known to claim.
     * Prime Video titles are rewritten to the Prime app's own gti link; a Prime link without
     * a Prime id gives null (see [PrimeLinks.asin]).
     */
    fun tvLink(serviceId: String, url: String): String? {
        if (serviceId == "prime") return PrimeLinks.gti(url)?.let(PrimeLinks::appLink)
        val appHost = appLinks[serviceId]?.let(::host) ?: return null
        val h = host(url) ?: return null
        if (h != appHost && h.removePrefix("www.") != appHost.removePrefix("www.")) return null
        return forTv(serviceId, url)
    }

    /** A title's web link, adjusted so the TV app takes it (Netflix wants its TV source tag, Prime its gti link). */
    fun forTv(serviceId: String, url: String): String = when {
        serviceId == "netflix" && "netflix.com/title/" in url && "source=" !in url ->
            url + (if ('?' in url) "&" else "?") + "source=30"
        serviceId == "prime" -> PrimeLinks.gti(url)?.let(PrimeLinks::appLink) ?: url
        else -> url
    }

    private fun host(url: String): String? =
        runCatching { java.net.URI(url.trim()).host?.lowercase() }.getOrNull()
}
