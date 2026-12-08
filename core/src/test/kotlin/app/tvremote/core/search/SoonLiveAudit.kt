package app.tvremote.core.search

import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Checks the Soon list against live data. Runs only where TMDB_TOKEN is set (the "Soon audit"
 * workflow); skipped in normal test runs. For every candidate Soon would show, it asks TVmaze
 * (where the show page gets its episodes) whether anything has aired, and fails if so.
 */
class SoonLiveAudit {
    @Test
    fun soonNeverListsAnythingAlreadyOut() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val maze = TvMaze()
        val today = LocalDate.now()
        val report = StringBuilder()
        val offenders = mutableListOf<String>()
        var shown = 0
        var cut = 0

        val candidates = Tmdb.networkIds.flatMap { (sid, nets) ->
            t.discoverSoon("tv", nets, emptyList(), emptyList(), 1).map { sid to it }
        } + t.discoverDigitalSoon(emptyList(), 1).map { "movie" to it }

        for ((sid, item) in candidates.distinctBy { "${it.second.mediaType}/${it.second.id}" }) {
            val id = "${item.mediaType}/${item.id}"
            val name = item.name ?: item.title
            val providers = runCatching { t.providers(id).map { "${it.first.name}(${it.second})" } }.getOrDefault(listOf("ERROR"))
            val listed = item.firstAirDate ?: item.releaseDate
            val verdict = runCatching { t.upcoming(item, today) }
            val up = verdict.getOrNull()
            if (up == null) {
                cut++
                report.appendLine("CUT   [$sid] $name listed=$listed providers=$providers ${verdict.exceptionOrNull()?.message ?: ""}")
                continue
            }
            shown++
            // Cross-check with TVmaze, which the show page uses for episodes.
            var aired = 0
            if (item.mediaType == "tv") {
                val imdb = runCatching { t.imdbId(id) }.getOrNull()
                val series = runCatching { maze.series(imdb, name ?: "") }.getOrNull()
                aired = series?.episodes?.count { e -> e.airdate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { !it.isAfter(today.minusDays(1)) } == true } ?: 0
                Thread.sleep(600) // TVmaze allows 20 calls per 10 seconds
            }
            val line = "SHOW  [$sid] $name date=${up.date} note=${up.note} listed=$listed providers=$providers tvmazeAired=$aired"
            report.appendLine(line)
            if (providers.isNotEmpty() || aired > 0) offenders += line
        }
        report.appendLine("shown=$shown cut=$cut offenders=${offenders.size}")
        java.io.File(System.getProperty("user.dir"), "build/soon-audit.txt").apply { parentFile.mkdirs() }.writeText(report.toString())
        println(report)
        assertTrue(offenders.isEmpty(), "Soon lists titles that are already out:\n" + offenders.joinToString("\n"))
    }
}
