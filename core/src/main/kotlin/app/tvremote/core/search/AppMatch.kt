package app.tvremote.core.search

/**
 * Which of [Services] a device's name for an app means. Devices name apps their own way: the
 * Apple TV "Disney+", a Roku "Disney Plus", a Fire TV or Google TV its package
 * ("com.disney.disneyplus"), HBO's app "Max". Null when it's none of them.
 */
object AppMatch {
    private fun norm(s: String) = s.lowercase().replace("+", " plus ").replace(Regex("[^a-z0-9]"), "")

    /** Known package and channel names that don't spell the service's name. */
    private val extra = mapOf(
        "com.wbd.stream" to "hbo", "com.hbo.hbonow" to "hbo", "max" to "hbo", "hbomax" to "hbo",
        "com.amazon.firebat" to "prime", "com.amazon.avod" to "prime", "com.amazon.amazonvideo.livingroom" to "prime",
        "amazonprimevideo" to "prime", "primevideo" to "prime",
        "com.cbs.ott" to "paramount", "com.cbs.app" to "paramount", "cbs" to "paramount",
        "com.google.android.youtube.tvunplugged" to "youtubetv", "youtubeunplugged" to "youtubetv",
        "com.google.android.youtube.tv" to "youtube",
        "com.apple.atve.androidtv.appletv" to "apple", "appletvplus" to "apple",
        // Hulu titles open in Disney+ for you, so a Hulu app counts as Disney+.
        "hulu" to "disney", "com.hulu.plus" to "disney", "com.hulu.livingroomplus" to "disney",
    )

    fun serviceId(app: String?): String? {
        val raw = app?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        extra[raw]?.let { return it }
        val n = norm(raw)
        extra.entries.firstOrNull { norm(it.key) == n }?.let { return it.value }
        // YouTube TV before YouTube: "youtube" is inside "youtubetv".
        if ("youtubetv" in n || "unplugged" in n) return "youtubetv"
        val names = Services.all.filter { it.apiId != "hulu" }.flatMap { s -> (listOf(s.displayName) + s.nameHints).map { norm(it) to s.apiId } }
            .filter { it.first.length >= 3 && it.first != "tv" }
        names.firstOrNull { it.first == n }?.let { return it.second }
        // A package or longer name with the service's name inside it ("com.netflix.ninja").
        return names.sortedByDescending { it.first.length }.firstOrNull { n.contains(it.first) }?.second
    }
}
