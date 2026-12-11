package app.tvremote.core.search

import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Checks streaming release dates against live TMDB and TVmaze data. Runs only where TMDB_TOKEN is
 * set (the "Soon audit" workflow). Shows that stream on Paramount+ before their Showtime broadcast
 * must get the streaming day; streaming originals and broadcast shows must keep TMDB's.
 */
class StreamingDatesLiveAudit {
    private fun date(s: String?) = s?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }

    @Test
    fun streamingFirstShowsGetTheStreamingDay() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val maze = TvMaze()
        val report = StringBuilder()
        val today = LocalDate.now()
        // TMDB id to whether it streams before TMDB's date (Dec 2026).
        val shows = linkedMapOf(259909 to true, 117488 to true, 153312 to false, 125935 to false, 107113 to false, 211684 to null)
        val changedBy = HashMap<Int, Int>()
        for ((id, streamsFirst) in shows) {
            val s = t.series(id) ?: continue
            val eps = s.episodes.map { EpisodeMatch.Ep(it.season, it.number, it.name, date(it.airDate)) }
            val check = StreamingDates.worthChecking(s.networks)
            val m = if (check) maze.series(s.imdbId, s.name) else null
            val stream = m?.takeIf { it.show.webChannel != null }?.episodes.orEmpty().filter { it.number != null && it.season > 0 }
                .map { EpisodeMatch.Ep(it.season, it.number!!, it.name, date(it.airdate)) }
            val earlier = StreamingDates.earlier(eps, stream)
            changedBy[id] = earlier.size
            report.appendLine("${s.name} tv/$id networks=${s.networks} check=$check web=${m?.show?.webChannel?.name} moved=${earlier.size} expectEarlier=$streamsFirst")
            eps.filter { it.airDate != null && it.airDate!!.isAfter(today.minusDays(21)) && it.airDate!!.isBefore(today.plusDays(30)) }.forEach {
                val same = stream.firstOrNull { e -> e.key == it.key }
                report.appendLine("  ${it.key} tmdb=${it.airDate} \"${it.title}\" stream=${same?.airDate} \"${same?.title}\" shown=${earlier[it.key] ?: it.airDate}")
            }
        }
        java.io.File("build/streaming-dates.txt").writeText(report.toString())
        println(report)
        for ((id, streamsFirst) in shows) {
            val n = changedBy[id] ?: continue
            if (streamsFirst == true) assertTrue(n > 0, "tv/$id should get streaming dates")
            if (streamsFirst == false) assertTrue(n == 0, "tv/$id should keep TMDB's dates")
        }
    }
}
