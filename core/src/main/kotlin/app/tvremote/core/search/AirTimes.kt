package app.tvremote.core.search

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * The moment an episode (or a movie's TV premiere) is actually out, not just its day. TMDB only
 * gives days, so an episode used to count as out from midnight: SNL showed up as "new" on Saturday
 * morning, 12 hours before it aired.
 *
 * - TV: TVmaze's listing time ("23:29" on NBC, New York time). Most US prime-time shows air at the
 *   same clock time on the West Coast (tape delay), so in Pacific time it's that clock time locally;
 *   live shows (SNL, award shows, sports) air at the same moment everywhere.
 * - Streaming: no source gives drop times, so each app's usual time (most at midnight Eastern, which
 *   is 9 PM Pacific the night before), a time learned from when the catalog first saw past episodes,
 *   or a time you set for the show.
 */
object AirTimes {
    private val EASTERN: ZoneId = ZoneId.of("America/New_York")
    private val PACIFIC: ZoneId = ZoneId.of("America/Los_Angeles")

    /** When a TV time isn't listed: late enough that it's surely on by then. */
    val UNKNOWN_TV_TIME: LocalTime = LocalTime.of(21, 0)

    /** Shows that go out live coast to coast, by TVmaze name (lowercase). */
    private val liveShows = setOf("saturday night live")

    /** TVmaze show types that are live events. */
    private val liveTypes = setOf("sports", "award show")

    fun isLive(name: String?, type: String?): Boolean =
        name?.trim()?.lowercase() in liveShows || type?.trim()?.lowercase() in liveTypes

    /** A West Coast viewer: US prime time reaches them on tape delay, at the same clock time. */
    private fun tapeDelayed(local: ZoneId): Boolean {
        val std = local.rules.getStandardOffset(Instant.now()).totalSeconds
        return std <= -8 * 3600 && std >= -9 * 3600 // Pacific (and Alaska); Hawaii has its own feeds
    }

    /**
     * When an episode listed on [date] at [airtime] ("HH:mm", in [networkZone]) airs for someone in
     * [local]. Null [airtime]: [UNKNOWN_TV_TIME] on that day, locally.
     */
    fun tvAt(date: LocalDate, airtime: String?, networkZone: String?, live: Boolean, local: ZoneId = ZoneId.systemDefault()): Instant {
        val time = parseTime(airtime) ?: return date.atTime(UNKNOWN_TV_TIME).atZone(local).toInstant()
        val zone = networkZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: EASTERN
        val atNetwork = ZonedDateTime.of(date, time, zone).toInstant()
        if (live || zone != EASTERN || !tapeDelayed(local)) return atNetwork
        // Same clock time out west, which is never earlier than the East Coast airing.
        return maxOf(atNetwork, ZonedDateTime.of(date, time, local).toInstant())
    }

    /**
     * When an episode listed to stream on [date] (on [serviceId]) is out, as [local] time.
     * [overrideMinutes] (yours for the show) and [learnedMinutes] are minutes from local midnight
     * of [date], and may be negative (the night before). [tvAt] is set when it streams the same day
     * it airs on TV (HBO on HBO Max): streaming starts with the East Coast airing.
     * [nextDayGuess]: a network show on its next-day partner (NBC on Peacock), which posts it
     * overnight at no published time; 6 AM Pacific is safe.
     */
    fun streamAt(
        date: LocalDate, serviceId: String?, tvAt: Instant? = null, nextDayGuess: Boolean = false,
        overrideMinutes: Int? = null, learnedMinutes: Int? = null, local: ZoneId = ZoneId.systemDefault(),
    ): Instant {
        // On the clock, so 5 PM is 5 PM on the Sundays the clocks change too.
        overrideMinutes?.let { return date.atStartOfDay().plusMinutes(it.toLong()).atZone(local).toInstant() }
        val usual = when {
            nextDayGuess -> date.atTime(6, 0).atZone(PACIFIC).toInstant()
            tvAt != null -> tvAt
            else -> serviceDefault(date, serviceId)
        }
        // The catalog only sees an episode some time after it's out, so a learned time can only
        // pull the usual time earlier. Later than usual is the catalog's own check-in time, not the
        // drop: Peacock's NBC shows came out as "Tue 7:38 AM" (build 245).
        val learned = learnedMinutes?.let { date.atStartOfDay(local).plusMinutes(it.toLong()).toInstant() }
        return if (learned != null && learned.isBefore(usual)) learned else usual
    }

    /** Each app's usual drop time for an episode it lists on [date]. */
    fun serviceDefault(date: LocalDate, serviceId: String?): Instant = when (serviceId) {
        // Midnight Pacific (3 AM Eastern).
        "netflix" -> date.atStartOfDay(PACIFIC).toInstant()
        // TMDB dates these the US evening they drop (midnight UTC on the next day).
        "apple", "prime" -> date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()
        // Peacock originals: early morning Eastern.
        "peacock" -> date.atTime(3, 0).atZone(EASTERN).toInstant()
        // Paramount+, Hulu, Disney+, HBO Max and the rest: midnight Eastern (9 PM Pacific the night before).
        else -> date.atStartOfDay(EASTERN).toInstant()
    }

    /**
     * A show's drop time worked out from when the streaming catalog first saw its past episodes:
     * [samples] pairs each episode's listed streaming day with that moment. Only sightings within a
     * day and a half of the listed day count (older episodes were often seen when the catalog first
     * added the show). Needs three that agree within two hours; the earliest of them is used. The
     * catalog only notices an episode some time after it's out, so every sighting is at or after
     * the real drop time and the earliest is the closest one (the latest showed Peacock's NBC
     * shows at 8 AM Pacific, hours late). Minutes from local midnight of the listed day, on the half
     * hour below; [streamAt] only uses it when it's earlier than the app's usual time.
     */
    fun learn(samples: List<Pair<LocalDate, Instant>>, local: ZoneId = ZoneId.systemDefault()): Int? {
        val offsets = samples.mapNotNull { (day, seen) ->
            val mins = java.time.Duration.between(day.atStartOfDay(local).toInstant(), seen).toMinutes()
            mins.takeIf { it in -12 * 60L..36 * 60L }
        }.sorted()
        if (offsets.size < 3) return null
        val recent = offsets.takeLast(8)
        // The tightest group of three or more within two hours.
        var best: List<Long>? = null
        for (i in recent.indices) {
            val group = recent.drop(i).takeWhile { it - recent[i] <= 120 }
            if (group.size >= 3 && group.size > (best?.size ?: 0)) best = group
        }
        // On the half hour below: apps drop on the hour or half hour, and "9:05 PM" reads as a glitch.
        return best?.first()?.let { Math.floorDiv(it, 30L) * 30 }?.toInt()
    }

    /** "21:00" or "9:05" to a time; null when blank or unreadable. */
    fun parseTime(s: String?): LocalTime? = s?.trim()?.takeIf { it.isNotEmpty() }?.let {
        runCatching { LocalTime.parse(if (it.length == 4) "0$it" else it) }.getOrNull()
    }

    /** Minutes from midnight of the listed day as a short label: "9 PM the night before", "12 AM". */
    fun label(minutes: Int): String {
        val day = Math.floorDiv(minutes, 24 * 60)
        val t = LocalTime.MIDNIGHT.plusMinutes(Math.floorMod(minutes, 24 * 60).toLong())
        val h = t.hour % 12
        val clock = "${if (h == 0) 12 else h}${if (t.minute != 0) ":%02d".format(t.minute) else ""} ${if (t.hour < 12) "AM" else "PM"}"
        return when {
            day < 0 -> "$clock the night before"
            day > 0 -> "$clock the next day"
            else -> clock
        }
    }

}
