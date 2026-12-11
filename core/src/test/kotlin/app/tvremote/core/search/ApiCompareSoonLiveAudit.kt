package app.tvremote.core.search

import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.test.Test

/** Scratch probe (not for merge): the watched-mark move and link placement on real shows. */
class ApiCompareSoonLiveAudit {
    private val out = StringBuilder()
    private fun log(s: String) { out.appendLine(s); println(s) }
    private fun date(s: String?) = s?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }

    @Test
    fun probe() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val key = System.getenv("SEARCH_API_KEY")?.takeIf { it.isNotBlank() }
        val t = Tmdb(token)
        val sa = key?.let { StreamingSearch(it) }
        for ((name, id) in listOf("Futurama" to 615, "Severance" to 95396, "Abbott Elementary" to 125935)) {
            val tm = t.series(id)
            val tmEps = tm.episodes.map { EpisodeMatch.Ep(it.season, it.number, it.name, date(it.airDate)) }
            // The old list, built the way the previous version built it.
            val maze = TvMaze().series(tm.imdbId, name)
            val m = maze?.episodes.orEmpty().filter { it.number != null && it.season > 0 }.associateBy { it.season to it.number!! }
            val show = if (name == "Abbott Elementary") null else runCatching { sa?.details("tv/$id") }.getOrNull()
            val fromSa = show?.seasons.orEmpty().flatMapIndexed { si, season ->
                val sn = Regex("""(?i)season\s+(\d+)""").find(season.title)?.groupValues?.get(1)?.toIntOrNull() ?: (si + 1)
                season.episodes.orEmpty().mapIndexed { ei, ep -> EpisodeMatch.Ep(sn, ei + 1, ep.title.ifBlank { m[sn to ei + 1]?.name ?: "" }, date(m[sn to ei + 1]?.airdate)) }
            }
            val known = fromSa.map { it.key }.toSet()
            val old = fromSa + m.values.filter { "S${it.season}E${it.number}" !in known }.map { EpisodeMatch.Ep(it.season, it.number!!, it.name, date(it.airdate)) }
            val marks = old.map { it.key }.toSet()
            val r = WatchedRemap.remap(marks, old, tmEps)
            log("REMAP $name old=${old.size} (sa=${fromSa.size}) tmdb=${tmEps.size} marks=${marks.size} same=${r.same.size} moved=${r.moved.size} parked=${r.parked.size} result=${r.watched.size}")
            log("  moved e.g. " + r.moved.entries.take(12).joinToString { "${it.key}->${it.value}" })
            log("  parked: " + r.parked.entries.joinToString { "${it.key} '${it.value}'" })
            // Spot check: every moved mark lands on an episode with a matching title.
            val tmByKey = tmEps.associateBy { it.key }
            val oldByKey = old.groupBy { it.key }
            val bad = r.moved.filter { (o, n) -> oldByKey[o].orEmpty().none { EpisodeMatch.similarity(it.title, tmByKey[n]?.title) >= EpisodeMatch.TITLE_MATCH } }
            log("  moved with no title agreement: ${bad.size} ${bad.entries.take(5)}")
            val sameBad = r.same.filter { k -> val o = oldByKey[k].orEmpty(); val n = tmByKey[k]; n != null && o.isNotEmpty() && o.none { EpisodeMatch.similarity(it.title, n.title) >= EpisodeMatch.TITLE_MATCH } }
            log("  kept with different titles: ${sameBad.size} " + sameBad.take(8).joinToString { k -> "$k old='${oldByKey[k]?.first()?.title}' new='${tmByKey[k]?.title}' od=${oldByKey[k]?.first()?.airDate} nd=${tmByKey[k]?.airDate}" })
            // Link placement: catalog episodes that find their TMDB episode.
            if (show != null) {
                var placed = 0; var none = 0; val ex = mutableListOf<String>()
                show.seasons.orEmpty().forEachIndexed { si, season ->
                    val sn = Regex("""(?i)season\s+(\d+)""").find(season.title)?.groupValues?.get(1)?.toIntOrNull() ?: (si + 1)
                    season.episodes.orEmpty().forEachIndexed { ei, ep ->
                        val hit = EpisodeMatch.find(EpisodeMatch.Ep(sn, ei + 1, ep.title, null), tmEps)
                            ?: tmByKey["S${sn}E${ei + 1}"]?.takeIf { EpisodeMatch.generic(ep.title) || EpisodeMatch.generic(it.title) }
                        if (hit != null) placed++ else { none++; if (ex.size < 10) ex += "S${sn}E${ei + 1} '${ep.title}'" }
                    }
                }
                log("  links placed=$placed unplaced=$none ${ex.joinToString("; ")}")
            }
        }
        java.io.File(System.getProperty("user.dir"), "build/api-compare.txt").apply { parentFile.mkdirs() }.writeText(out.toString())
    }
}
