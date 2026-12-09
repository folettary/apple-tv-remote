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

    /** Services whose Google TV app goes straight to the title from its web link. */
    val titleLinksWork = setOf("netflix", "disney", "apple", "prime", "youtube", "youtubetv")

    /** A title's web link, adjusted so the TV app takes it (Netflix wants its TV source tag). */
    fun forTv(serviceId: String, url: String): String = when {
        serviceId == "netflix" && "netflix.com/title/" in url && "source=" !in url ->
            url + (if ('?' in url) "&" else "?") + "source=30"
        else -> url
    }
}
