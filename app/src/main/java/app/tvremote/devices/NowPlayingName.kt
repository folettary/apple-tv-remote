package app.tvremote.devices

import org.json.JSONObject

/**
 * The name of what last played in a room, saved so Now Playing keeps it across an app restart.
 * Some apps (HBO Max) name a movie only when it starts; after an update mid-movie the Apple TV
 * sends only the app and the picture, so without this the pad would read "Playing".
 */
internal data class NowPlayingName(
    val device: String,
    val app: String?,
    val title: String,
    val subtitle: String?,
    val durationMs: Long?,
    val artworkUrl: String?,
    val wideArtUrl: String?,
    val savedAt: Long,
) {
    fun encode(): String = JSONObject().apply {
        put("device", device); put("title", title); put("savedAt", savedAt)
        app?.let { put("app", it) }
        subtitle?.let { put("subtitle", it) }
        durationMs?.let { put("durationMs", it) }
        artworkUrl?.let { put("artworkUrl", it) }
        wideArtUrl?.let { put("wideArtUrl", it) }
    }.toString()

    companion object {
        fun of(n: DeviceHub.NowPlaying, now: Long = System.currentTimeMillis()) = NowPlayingName(
            n.device, n.app, n.title.orEmpty(), n.subtitle, n.durationMs, n.artworkUrl, n.wideArtUrl, now,
        )

        fun decode(s: String): NowPlayingName? = runCatching {
            val o = JSONObject(s)
            fun opt(k: String) = if (o.has(k) && !o.isNull(k)) o.getString(k) else null
            NowPlayingName(
                o.getString("device"), opt("app"), o.getString("title"), opt("subtitle"),
                if (o.has("durationMs")) o.getLong("durationMs") else null,
                opt("artworkUrl"), opt("wideArtUrl"), o.getLong("savedAt"),
            )
        }.getOrNull()
    }
}

/**
 * [fresh] with a name saved before the app restarted, when it's surely the same thing: the same
 * app on the same device, saved in the last 12 hours, and the same length to the second (a movie
 * or episode, not a live channel). Pictures from the device win over saved ones. Null otherwise.
 */
internal fun keepSavedName(fresh: DeviceHub.NowPlaying, saved: NowPlayingName, now: Long = System.currentTimeMillis()): DeviceHub.NowPlaying? {
    val freshNamed = !fresh.title.isNullOrBlank() && !fresh.title.equals(fresh.app, ignoreCase = true)
    if (freshNamed || fresh.live || saved.title.isBlank()) return null
    if (now - saved.savedAt > 12 * 3600_000L) return null
    if (fresh.device != saved.device || fresh.app == null || !fresh.app.equals(saved.app, ignoreCase = true)) return null
    val d = fresh.durationMs ?: return null
    val sd = saved.durationMs ?: return null
    if (kotlin.math.abs(d - sd) > 1500) return null
    return fresh.copy(
        title = saved.title, subtitle = fresh.subtitle ?: saved.subtitle,
        artworkUrl = if (fresh.artwork == null) fresh.artworkUrl ?: saved.artworkUrl else fresh.artworkUrl,
        wideArtUrl = fresh.wideArtUrl ?: saved.wideArtUrl,
    )
}
