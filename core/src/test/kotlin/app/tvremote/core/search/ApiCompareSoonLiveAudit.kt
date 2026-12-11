package app.tvremote.core.search

import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/** Scratch probe (not for merge): Tmdb.series on live data, and SA vs TMDB episode numbering. */
class ApiCompareSoonLiveAudit {
    private val out = StringBuilder()
    private fun log(s: String) { out.appendLine(s); println(s) }
    private fun norm(t: String?) = t.orEmpty().lowercase().replace("&", "and").filter { it.isLetterOrDigit() }

    @Test
    fun probe() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val ids = mapOf("Futurama" to 615, "Severance" to 95396, "SNL" to 1667, "Stranger Things" to 66732, "The Pitt" to 250307, "Bluey" to 82728)
        val series = mutableMapOf<Int, TmdbSeries>()
        for ((name, id) in ids) {
            val s = runCatching { t.series(id) }.onFailure { log("SERIES $name FAILED $it") }.getOrNull() ?: continue
            series[id] = s
            log("SERIES $name status=${s.status} ended=${s.ended} first=${s.firstAirDate} nets=${s.networks} imdb=${s.imdbId} poster=${s.poster != null} eps=${s.episodes.size} seasons=${s.episodes.map { it.season }.distinct()} stills=${s.episodes.count { it.still != null }} last=${s.episodes.lastOrNull()?.let { "S${it.season}E${it.number} ${it.airDate} ${it.name}" }}")
        }
        log("BYTITLE severance=${t.seriesIdByTitle("Severance", 2022)} futurama=${t.seriesIdByTitle("Futurama", null)} pitt=${t.seriesIdByTitle("The Pitt", 2025)}")
        val key = System.getenv("SEARCH_API_KEY")?.takeIf { it.isNotBlank() }
        if (key == null) { log("NO SA KEY"); write(); return@runBlocking }
        val sa = StreamingSearch(key)
        for ((name, id) in listOf("Futurama" to 615, "Severance" to 95396)) {
            val show = runCatching { sa.details("tv/$id") }.onFailure { log("SA $name FAILED $it") }.getOrNull() ?: continue
            val tm = series[id] ?: continue
            val tByTitle = tm.episodes.groupBy { norm(it.name) }
            var same = 0; var moved = 0; var unknown = 0; val ex = mutableListOf<String>()
            show.seasons.orEmpty().forEachIndexed { si, season ->
                val s = Regex("""(?i)season\s+(\d+)""").find(season.title)?.groupValues?.get(1)?.toIntOrNull() ?: (si + 1)
                season.episodes.orEmpty().forEachIndexed { ei, ep ->
                    val n = ei + 1
                    val match = tByTitle[norm(ep.title)]?.singleOrNull()
                    when {
                        match == null -> { unknown++; if (ex.size < 8) ex += "?S${s}E$n '${ep.title}'" }
                        match.season == s && match.number == n -> same++
                        else -> { moved++; if (ex.size < 8) ex += "S${s}E$n->S${match.season}E${match.number} '${ep.title}'" }
                    }
                }
            }
            log("SA $name seasons=${show.seasons.orEmpty().map { "${it.title}(${it.episodes?.size})" }} sameKey=$same differentKey=$moved noTitleMatch=$unknown ${ex.joinToString("; ")}")
        }
        write()
    }

    private fun write() = java.io.File(System.getProperty("user.dir"), "build/api-compare.txt").apply { parentFile.mkdirs() }.writeText(out.toString())
}
