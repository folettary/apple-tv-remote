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

    @Test
    fun printSeasonsForSpotChecks() = runBlocking {
        if (System.getenv("TMDB_TOKEN").isNullOrBlank()) return@runBlocking
        val out = StringBuilder()
        for (name in listOf("Futurama", "South Park", "Saturday Night Live")) {
            val s = TvMaze().series(null, name) ?: continue
            if (name == "Saturday Night Live") s.episodes.filter { it.season >= 51 && (it.airdate.isNullOrBlank() || it.airdate!! >= java.time.LocalDate.now().minusDays(20).toString()) }
                .forEach { out.appendLine("SNLEP S${it.season}E${it.number} airdate='${it.airdate}' name=${it.name}") }
            out.appendLine("SEASONS $name (${s.show.outlet}): " + s.episodes.groupBy { it.season }.map { (k, v) -> "S$k=${v.size}(${v.first().airdate?.take(4)})" }.joinToString(" "))
        }
        println(out)
        java.io.File(System.getProperty("user.dir"), "build/soon-audit-seasons.txt").apply { parentFile.mkdirs() }.writeText(out.toString())
    }

    @Test
    fun upcomingMoviesKnowTheirDateAndApp() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val out = StringBuilder()
        for (q in listOf("Ray Gunn", "The Further Mis-Adventures of Cliff Booth")) {
            val item = t.search(q).firstOrNull { it.mediaType == "movie" }
            if (item == null) { out.appendLine("UPCOMING $q: not found"); continue }
            val up = t.upcoming(item)
            out.appendLine("UPCOMING $q -> movie/${item.id} date=${up?.date} note=${up?.note} app=${up?.note?.let { Tmdb.serviceId(it) }}")
            assertTrue(up != null && Tmdb.serviceId(up.note ?: "") == "netflix", "$q should be coming to Netflix")
        }
        println(out)
        java.io.File(System.getProperty("user.dir"), "build/soon-audit-upcoming.txt").apply { parentFile.mkdirs() }.writeText(out.toString())
    }
}
