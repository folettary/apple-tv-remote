package app.tvremote.core.search

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Discover's search against live TMDB. Runs only where TMDB_TOKEN is set (the "Soon audit"
 * workflow). Each query must put the expected title (or actor) near the top.
 */
class SearchLiveAudit {
    @Test
    fun knownQueriesFindTheRightTitle() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        // Query to (TMDB id expected in the top 3, or an actor's name expected first).
        val titles = linkedMapOf(
            "SVU" to "tv/2734",
            "svu" to "tv/2734",
            "law and order svu" to "tv/2734",
            "law & order" to "tv/549",
            "got" to "tv/1399",
            "tlou" to "tv/100088",
            "hotd" to "tv/94997",
            "himym" to "tv/1100",
            "twd" to "tv/1402",
            "lotr" to "movie/120",
            "brekaing bad" to "tv/1396",
            "seinfled" to "tv/1400",
            "the office" to "tv/2316",
            "from" to "tv/124364",
            "the matrix" to "movie/603",
            "matrx" to "movie/603",
            "stranger thing" to "tv/66732",
        )
        val actors = linkedMapOf("pedro pascal" to "Pedro Pascal", "pedro pasal" to "Pedro Pascal", "tom hanks" to "Tom Hanks", "hanks" to "Tom Hanks")
        val report = StringBuilder()
        val misses = ArrayList<String>()
        for ((q, want) in titles) {
            val raw = t.searchWithPeople(q).first
            val (ranked, _) = t.smartSearch(q)
            val ids = ranked.map { "${if (it.isSeries()) "tv" else "movie"}/${it.id}" }
            val pos = ids.indexOf(want)
            if (pos !in 0..2) misses += "$q -> $want at $pos"
            report.appendLine("\"$q\" want=$want pos=$pos rawPos=${raw.indexOfFirst { "${if (it.isSeries()) "tv" else "movie"}/${it.id}" == want }} loosen=${Ranking.loosen(q)}")
            ranked.take(5).forEach { report.appendLine("    ${it.name ?: it.title} (${(it.firstAirDate ?: it.releaseDate)?.take(4)}) pop=${it.popularity} match=${Ranking.match(q, it.name ?: it.title ?: "")}") }
        }
        for ((q, want) in actors) {
            val (_, people) = t.smartSearch(q)
            if (people.firstOrNull()?.name != want) misses += "$q -> $want got ${people.map { it.name }}"
            report.appendLine("\"$q\" actors=${people.map { it.name }}")
        }
        report.appendLine("MISSES: $misses")
        File("build/search-audit.txt").writeText(report.toString())
        println(report)
        assertTrue(misses.isEmpty(), misses.joinToString("; "))
    }
}
