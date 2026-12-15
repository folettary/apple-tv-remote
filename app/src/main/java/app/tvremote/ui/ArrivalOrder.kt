package app.tvremote.ui

import app.tvremote.devices.EpisodeItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * How My List orders the rows a title moves into when something new comes out (Continue watching,
 * Start watching), shows and movies alike.
 */
object ArrivalOrder {
    /** How long a title that just came out counts as "just arrived". */
    const val WINDOW_DAYS = 7L

    /**
     * The moment the newest episode that's out came out: its real out time when known (a show listed
     * Tuesday that streams 9 PM Monday is out Monday 9 PM), else the start of its day. Null if none is out.
     */
    fun newestOutAt(episodes: List<EpisodeItem>, zone: ZoneId = ZoneId.systemDefault()): Instant? =
        episodes.filter { it.aired }.mapNotNull { e -> e.outAt ?: e.airDate?.atStartOfDay(zone)?.toInstant() }.maxOrNull()

    /** The local day of [newestOutAt] (LocalDate.MIN when nothing is out). */
    fun newestOutDay(episodes: List<EpisodeItem>, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        newestOutAt(episodes, zone)?.atZone(zone)?.toLocalDate() ?: LocalDate.MIN

    /**
     * When the title "just arrived" (newest out within [WINDOW_DAYS] and you haven't watched it since):
     * that moment, else null.
     */
    fun arrivedAt(outAt: Instant?, lastWatchedAt: Long?, now: Instant = Instant.now()): Instant? {
        if (outAt == null || outAt.isAfter(now) || outAt.isBefore(now.minusSeconds(WINDOW_DAYS * 86_400))) return null
        return outAt.takeIf { (lastWatchedAt ?: Long.MIN_VALUE) < it.toEpochMilli() }
    }

    /**
     * Just arrived first, newest arrival first; then the rest in [rest]'s order. [arrived] gives each
     * entry's arrival (null when it didn't just arrive).
     */
    fun <T> arrivalsFirst(items: List<T>, arrived: (T) -> Instant?, rest: Comparator<T>): List<T> =
        items.sortedWith(
            compareBy<T> { if (arrived(it) != null) 0 else 1 }
                .thenByDescending { arrived(it) ?: Instant.MIN }
                .then(rest),
        )
}
