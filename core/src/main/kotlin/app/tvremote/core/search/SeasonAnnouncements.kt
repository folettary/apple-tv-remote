package app.tvremote.core.search

import java.time.LocalDate

/** Detects the first announced date for the next season of a returning show. */
object SeasonAnnouncements {
    data class Episode(val season: Int, val number: Int, val date: LocalDate?, val aired: Boolean)
    data class Check(val knownSeasons: Set<Int>, val announcement: Episode?)

    /** A missing baseline seeds the first check quietly. Known seasons survive incomplete listings. */
    fun check(episodes: List<Episode>, previous: Set<Int>?, today: LocalDate): Check? {
        val regular = episodes.filter { it.season > 0 }
        val known = regular.filter { it.aired || it.date != null }.mapTo(mutableSetOf()) { it.season }
        if (known.isEmpty()) return null
        val current = regular.filter { it.aired }.maxOfOrNull { it.season }
        val next = current?.let { season -> regular.filter { it.season > season }.minOfOrNull { it.season } }
        val announcement = if (previous != null && next != null && next !in previous) {
            regular.filter { it.season == next && !it.aired && it.date?.isBefore(today) == false }
                .minWithOrNull(compareBy({ it.number != 1 }, { it.date }, { it.number }))
        } else null
        return Check(previous.orEmpty() + known, announcement)
    }
}
