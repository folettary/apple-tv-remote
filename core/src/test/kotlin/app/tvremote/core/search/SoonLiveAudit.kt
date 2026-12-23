package app.tvremote.core.search

import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Checks the Soon list against live data. Runs only where TMDB_TOKEN is set (the "Soon audit"
 * workflow); skipped in normal test runs. For every candidate Soon would show, it asks TMDB's
 * episode list (where the show page gets its episodes) whether anything has aired, and fails if so.
 */
class SoonLiveAudit {
    @Test
    fun soonNeverListsAnythingAlreadyOut() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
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
            // Cross-check with the episode list the show page uses.
            var aired = 0
            if (item.mediaType == "tv") {
                val series = runCatching { t.series(item.id) }.getOrNull()
                aired = series?.episodes?.count { e -> e.airDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { !it.isAfter(today.minusDays(1)) } == true } ?: 0
            }
            val line = "SHOW  [$sid] $name date=${up.date} note=${up.note} listed=$listed providers=$providers episodesAired=$aired"
            report.appendLine(line)
            if (providers.isNotEmpty() || aired > 0) offenders += line
        }
        report.appendLine("shown=$shown cut=$cut offenders=${offenders.size}")
        java.io.File(System.getProperty("user.dir"), "build/soon-audit.txt").apply { parentFile.mkdirs() }.writeText(report.toString())
        println(report)
        assertTrue(offenders.isEmpty(), "Soon lists titles that are already out:\n" + offenders.joinToString("\n"))
    }

    /** Movies opening in theaters: a good handful of them, each with a day to come and nothing out at home. */
    @Test
    fun theatersSoonHasDates() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val today = LocalDate.now()
        val out = StringBuilder()
        var shown = 0
        for (item in t.discoverTheatersSoon(emptyList(), 1) + t.discoverTheatersSoon(emptyList(), 2)) {
            val opens = t.opensInTheaters(item.id, today)
            val home = t.upcoming(item, today)
            val providers = t.providers("movie/${item.id}").map { it.first.name }
            if (opens != null && providers.isEmpty()) shown++
            out.appendLine("THEATERS ${item.title} opens=$opens home=${home?.date} (${home?.note}) providers=$providers popularity=${item.popularity}")
            assertTrue(opens == null || opens.isAfter(today), "${item.title} opens $opens")
        }
        println(out)
        java.io.File(System.getProperty("user.dir"), "build/soon-audit-theaters.txt").apply { parentFile.mkdirs() }.writeText(out.toString())
        assertTrue(shown >= 5, "only $shown movies opening in theaters:\n$out")
    }

    @Test
    fun printSeasonsForSpotChecks() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val out = StringBuilder()
        for (name in listOf("Futurama", "South Park", "Saturday Night Live")) {
            val id = t.seriesIdByTitle(name, null) ?: continue
            val s = t.series(id)
            if (name == "Saturday Night Live") s.episodes.filter { it.season >= 51 && (it.airDate.isNullOrBlank() || it.airDate >= java.time.LocalDate.now().minusDays(20).toString()) }
                .forEach { out.appendLine("SNLEP S${it.season}E${it.number} airdate='${it.airDate}' name=${it.name}") }
            out.appendLine("SEASONS $name (${s.networks.lastOrNull()}): " + s.episodes.groupBy { it.season }.map { (k, v) -> "S$k=${v.size}(${v.first().airDate?.take(4)})" }.joinToString(" "))
        }
        println(out)
        java.io.File(System.getProperty("user.dir"), "build/soon-audit-seasons.txt").apply { parentFile.mkdirs() }.writeText(out.toString())
    }

    /**
     * Netflix movies that were announced as coming. Before release, Soon must know the date and the
     * app. Once one is out (Ray Gunn came out Dec 18, 2026) it must not be "coming" any more, and
     * the app must find it on Netflix: in TMDB's where-to-watch, or as just released on Netflix
     * while where-to-watch catches up.
     */
    @Test
    fun upcomingMoviesKnowTheirDateAndApp() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val out = StringBuilder()
        val problems = mutableListOf<String>()
        for (q in listOf("Ray Gunn", "The Further Mis-Adventures of Cliff Booth")) {
            val item = t.search(q).firstOrNull { it.mediaType == "movie" }
            if (item == null) { out.appendLine("UPCOMING $q: not found"); problems += "$q: not found"; continue }
            val up = t.upcoming(item)
            val line = if (up != null) {
                val app = up.note?.let { Tmdb.serviceId(it) }
                if (app != "netflix") problems += "$q should be coming to Netflix (date=${up.date} note=${up.note})"
                "UPCOMING $q -> movie/${item.id} date=${up.date} note=${up.note} app=$app"
            } else {
                val onApps = t.providers("movie/${item.id}").mapNotNull { Tmdb.serviceId(it.first.name) }.distinct()
                val just = runCatching { t.justReleased(item.id) }.getOrNull()
                val justApp = just?.note?.let { Tmdb.serviceId(it) }
                if ("netflix" !in onApps && justApp != "netflix") problems += "$q is no longer coming but isn't on Netflix (apps=$onApps justReleased=${just?.date}/${just?.note})"
                "OUT      $q -> movie/${item.id} apps=$onApps justReleased=${just?.date} note=${just?.note}"
            }
            out.appendLine(line)
        }
        println(out)
        java.io.File(System.getProperty("user.dir"), "build/soon-audit-upcoming.txt").apply { parentFile.mkdirs() }.writeText(out.toString())
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }
}
