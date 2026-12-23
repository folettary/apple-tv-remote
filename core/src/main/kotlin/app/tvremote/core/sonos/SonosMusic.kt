package app.tvremote.core.sonos

/**
 * Music on a Sonos: what's playing, where it comes from ("Spotify", "AirPlay", "Radio") and what
 * can be done about it. TV sound is never music (see [SonosMusicReader.read]).
 */
data class SonosMusic(
    val source: String,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val artUrl: String? = null,
    val paused: Boolean = false,
    /** The place in the song at [atMs]; null (with [durationMs]) for live radio. */
    val positionMs: Long? = null,
    val durationMs: Long? = null,
    val atMs: Long = System.currentTimeMillis(),
    val canNext: Boolean = true,
    val canPrevious: Boolean = true,
    /** Live streams can't be paused, only stopped. */
    val canPause: Boolean = true,
    /** Every room playing it when speakers are grouped, this one first; empty when it plays alone. */
    val rooms: List<String> = emptyList(),
) {
    fun positionNow(now: Long = System.currentTimeMillis()): Long? = positionMs?.let { p ->
        val at = if (paused) p else p + (now - atMs)
        durationMs?.let { minOf(at, it) } ?: at
    }

    /** The same song (or station), wherever it is in it. */
    fun sameSong(o: SonosMusic?): Boolean = o != null && title == o.title && artist == o.artist && source == o.source
}

/**
 * Asks a Sonos what it's playing over the same local interface as its volume. A speaker that
 * follows another room's knows nothing itself: the group's lead speaker is asked, and told, instead.
 */
class SonosMusicReader(private val ip: String, private val port: Int = 1400) {
    private val self = SonosClient(ip, port)
    /** Who has the song: this speaker, or the lead of its group. Buttons go there. */
    @Volatile private var lead: SonosClient = self
    private var group: Group? = null
    private var groupAt = 0L

    private data class Group(val leadId: String, val lead: Pair<String, Int>, val rooms: List<String>)

    /** What's on, or null when it's silent, playing the TV, or a plugged-in cable (nothing to show for either). */
    suspend fun read(): SonosMusic? {
        var from = self
        var pos = self.positionInfo()
        var uri = pos.field("TrackURI").orEmpty()
        val follows = uri.startsWith("x-rincon:")
        if (System.currentTimeMillis() - groupAt > GROUP_FRESH_MS || (follows && group?.leadId?.let { it in uri } != true)) {
            group = runCatching { findGroup(self.zoneGroups()) }.getOrNull() ?: group
            groupAt = System.currentTimeMillis()
        }
        if (follows) {
            val (h, p) = group?.lead ?: return null
            from = SonosClient(h, p)
            pos = from.positionInfo()
            uri = pos.field("TrackURI").orEmpty()
        }
        lead = from
        val source = sourceOf(uri) ?: return null
        val state = from.transportState()
        val live = source == RADIO
        val meta = Track.parse(pos.field("TrackMetaData"))
        val station = if (live) runCatching { Track.parse(from.mediaInfo().field("CurrentURIMetaData")).title }.getOrNull() else null
        val can = runCatching { from.actions() }.getOrDefault("")
        fun may(action: String) = can.isBlank() || Regex("\\b$action\\b").containsMatchIn(can)
        val length = millis(pos.field("TrackDuration"))?.takeIf { it > 0 && !live }
        val title = meta.title?.takeUnless { looksLikeAddress(it, uri) }
        return SonosMusic(
            source = source,
            title = title ?: station ?: source,
            artist = meta.artist ?: station?.takeIf { title != null && it != title },
            album = meta.album,
            // The speaker can serve every song's cover from one address, and pictures are kept by address:
            // the song's own mark after the # (never sent) keeps one song from wearing another's.
            artUrl = meta.art?.let { if (it.startsWith("/")) from.base + it + "#" + Integer.toHexString(listOf(meta.title, meta.artist, meta.album).hashCode()) else it }?.takeIf { it.startsWith("http") },
            paused = state != "PLAYING" && state != "TRANSITIONING",
            positionMs = if (length != null) millis(pos.field("RelTime")) else null,
            durationMs = length,
            canNext = !live && may("Next"),
            canPrevious = !live && may("Previous"),
            canPause = may("Pause") && !(live && can.isBlank()),
            rooms = group?.rooms.orEmpty().takeIf { it.size > 1 }.orEmpty(),
        )
    }

    suspend fun play() = lead.transport("Play", "<Speed>1</Speed>")
    /** [stop] for a live stream, which can't be paused. */
    suspend fun pause(stop: Boolean = false) = lead.transport(if (stop) "Stop" else "Pause")
    suspend fun next() = lead.transport("Next")
    suspend fun previous() = lead.transport("Previous")

    private fun findGroup(xml: String): Group? {
        // Each group lists its speakers; the sub, surrounds and a stereo pair's second half are invisible.
        for (g in Regex("<ZoneGroup\\b([^>]*)>(.*?)</ZoneGroup>", RegexOption.DOT_MATCHES_ALL).findAll(xml)) {
            val members = Regex("<ZoneGroupMember\\b([^>]*)>").findAll(g.groupValues[2]).map { it.groupValues[1] }.toList()
            val me = members.firstOrNull { it.address() == ip to port } ?: continue
            val leadId = g.groupValues[1].attr("Coordinator") ?: return null
            val lead = members.firstOrNull { it.attr("UUID") == leadId } ?: return null
            val rooms = (listOf(me) + members).filter { it.attr("Invisible") != "1" }.mapNotNull { it.attr("ZoneName")?.unescapeXml() }.distinct()
            return Group(leadId, lead.address() ?: return null, rooms)
        }
        return null
    }

    private fun String.attr(name: String): String? = Regex("\\b$name=\"([^\"]*)\"").find(this)?.groupValues?.get(1)
    private fun String.address(): Pair<String, Int>? =
        attr("Location")?.let { Regex("https?://([^:/]+)(?::(\\d+))?").find(it) }?.let { it.groupValues[1] to (it.groupValues[2].toIntOrNull() ?: 1400) }

    /** A track's own description (DIDL-Lite), as the speaker passes it on. */
    private data class Track(val title: String?, val artist: String?, val album: String?, val art: String?) {
        companion object {
            fun parse(xml: String?): Track {
                fun tag(n: String) = xml?.let { Regex("<$n(?:\\s[^>]*)?>([^<]*)</$n>").find(it) }?.groupValues?.get(1)?.unescapeXml()?.trim()?.ifBlank { null }
                // Radio puts the song in one line: "Artist - Title", or TYPE=SNG|TITLE …|ARTIST …|ALBUM …
                val line = tag("r:streamContent")
                var title = tag("dc:title"); var artist = tag("dc:creator"); var album = tag("upnp:album")
                if (line != null && "TYPE=SNG|" in line) {
                    val parts = line.split('|').filter { ' ' in it }.associate { it.substringBefore(' ') to it.substringAfter(' ').trim() }
                    title = parts["TITLE"]?.ifBlank { null } ?: title; artist = parts["ARTIST"]?.ifBlank { null } ?: artist; album = parts["ALBUM"]?.ifBlank { null } ?: album
                } else if (line != null && " - " in line && !line.startsWith("ZPSTR_")) {
                    artist = line.substringBefore(" - ").trim(); title = line.substringAfter(" - ").trim()
                }
                return Track(title, artist, album, tag("upnp:albumArtURI"))
            }
        }
    }

    companion object {
        const val RADIO = "Radio"
        private const val GROUP_FRESH_MS = 20_000L

        /** Where the sound comes from, by the address the speaker plays; null for the TV, a cable, or nothing. */
        internal fun sourceOf(uri: String): String? {
            val u = uri.lowercase()
            return when {
                u.isBlank() -> null
                // The TV (over HDMI or optical), and line-in.
                u.startsWith("x-sonos-htastream:") || u.startsWith("x-rincon-stream:") || u.startsWith("x-rincon:") -> null
                "spotify" in u -> "Spotify"
                u.startsWith("x-sonos-vli:") && ",airplay:" in u -> "AirPlay"
                listOf("x-rincon-mp3radio:", "x-sonosapi-stream:", "x-sonosapi-radio:", "x-sonosapi-hls:", "x-sonos-http:sonos", "aac:", "hls-radio:").any { u.startsWith(it) } -> RADIO
                else -> "Music"
            }
        }

        /** "0:03:47" in milliseconds; null for NOT_IMPLEMENTED. */
        internal fun millis(t: String?): Long? {
            val p = t?.split(':')?.map { it.toDoubleOrNull() ?: return null } ?: return null
            return if (p.size == 3) ((p[0] * 3600 + p[1] * 60 + p[2]) * 1000).toLong() else null
        }

        /** Some streams give their own address as the title. */
        private fun looksLikeAddress(title: String, uri: String) = "://" in title || (title.length > 6 && ' ' !in title && ('?' in title || '.' in title) && title in uri)
    }
}
