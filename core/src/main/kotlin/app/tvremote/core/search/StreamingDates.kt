package app.tvremote.core.search

import java.time.LocalDate

/**
 * Streaming release dates for a show's episodes. TMDB lists each episode's original air date,
 * which for a show that streams first is the later TV broadcast: Dexter: Resurrection and
 * Yellowjackets stream on Paramount+ on Friday, and TMDB lists the Showtime Sunday. A streaming
 * catalog's list (TVmaze's, for a show whose home is a streaming service) has the streaming day.
 *
 * Only earlier dates are taken, and only by a few days, so a different catalog's numbering or a
 * moved episode can never push a date later or far off.
 */
object StreamingDates {
    /** The most days a streaming release can come before TMDB's date and still be believed. */
    const val MAX_EARLY = 7L

    /** Streaming services that release on the day TMDB lists (their own originals' dates are streaming dates). */
    private val sameDay = setOf("netflix", "apple tv", "apple tv+", "prime video", "amazon", "disney+", "hulu", "hbo", "hbo max", "max", "peacock", "paramount+")

    /**
     * Whether TMDB's dates for a show on [networks] may be a TV broadcast that streams earlier, so a
     * streaming list is worth asking for. False when every network is a streaming service whose
     * dates are already its own. "Paramount+ with Showtime", Showtime and AMC are broadcast dates.
     */
    fun worthChecking(networks: List<String>): Boolean = networks.isEmpty() || networks.any { it.trim().lowercase() !in sameDay }

    /**
     * For each episode of [tmdb] that streams before TMDB's date, its streaming date, by episode key
     * ("S2E7"). [stream] is the streaming service's list. Episodes it doesn't list yet (far ahead),
     * or lists differently (titles and order of unaired episodes can differ between catalogs), get
     * the season's lead when two or more matched episodes of that season all agree on it.
     */
    fun earlier(tmdb: List<EpisodeMatch.Ep>, stream: List<EpisodeMatch.Ep>): Map<String, LocalDate> {
        if (stream.isEmpty()) return emptyMap()
        val out = HashMap<String, LocalDate>()
        val leads = HashMap<Int, MutableList<Long>>()
        val matched = HashSet<String>()
        for (t in tmdb) {
            val s = match(t, stream) ?: continue
            val td = t.airDate ?: continue
            val sd = s.airDate ?: continue
            val lead = td.toEpochDay() - sd.toEpochDay()
            // A lead outside 0..MAX_EARLY means the catalogs disagree about that episode (an
            // unaired season's order or titles still changing): it says nothing about the date.
            if (lead !in 0..MAX_EARLY) continue
            matched += t.key
            leads.getOrPut(t.season) { mutableListOf() } += lead
            if (lead > 0) out[t.key] = sd
        }
        for (t in tmdb) {
            if (t.key in matched) continue
            val td = t.airDate ?: continue
            val season = leads[t.season] ?: continue
            val lead = season.distinct().singleOrNull() ?: continue
            if (season.size >= 2 && lead in 1..MAX_EARLY) out[t.key] = td.minusDays(lead)
        }
        return out
    }

    /**
     * [t]'s episode in the streaming list: the same season and number when the titles agree (or
     * either has no real title), else the one episode with its title. Never by date alone.
     */
    private fun match(t: EpisodeMatch.Ep, stream: List<EpisodeMatch.Ep>): EpisodeMatch.Ep? {
        val same = stream.firstOrNull { it.season == t.season && it.number == t.number }
        if (same != null && (EpisodeMatch.generic(t.title) || EpisodeMatch.generic(same.title) ||
                EpisodeMatch.similarity(t.title, same.title) >= EpisodeMatch.TITLE_MATCH)) return same
        if (EpisodeMatch.generic(t.title)) return null
        return EpisodeMatch.find(t.copy(airDate = null), stream)
    }
}
