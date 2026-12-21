package app.tvremote.core.search

import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.test.Test

/** Audit only (not for merge): live check of the new Discover search and Coming soon rules. */
class DiscoverUxLiveAudit {
    @Test
    fun report() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val out = StringBuilder()
        for (q in listOf("pitt", "the bear", "dexter", "monk", "severance", "selena", "pacino", "tom hanks", "hanks", "pedro pascal", "sev", "se", "st", "th", "strang", "the office", "bridgerton", "reacher")) {
            val r = t.searchAll(q)
            out.appendLine("Q \"$q\" peopleFirst=${r.peopleFirst} people=${r.people.map { it.name }} titles=${r.titles.take(5).map { "${it.name ?: it.title}(${it.originCountry.firstOrNull()})" }}")
        }
        val today = LocalDate.now()
        for ((sid, nets) in Tmdb.networkIds) {
            val items = t.discoverSeasonsSoon(nets, emptyList(), 1).filter { !Tmdb.notComingSoonMaterial(it.name ?: "") }
            val found = items.mapNotNull { i -> t.seasonDates(i.id, today).takeIf { (it.nextSeason ?: 0) >= 2 }?.let { "${i.name} S${it.nextSeason} ${it.nextDate}" } }
            out.appendLine("SEASONS $sid ${found.size}: $found")
            val prem = t.discoverSoon("tv", nets, emptyList(), emptyList(), 1).filter { !Tmdb.notComingSoonMaterial(it.name ?: "") }
            out.appendLine("PREMIERES $sid ${prem.size}: ${prem.take(6).map { it.name }}")
        }
        println(out)
        java.io.File(System.getProperty("user.dir"), "build/discover-ux.txt").apply { parentFile.mkdirs() }.writeText(out.toString())
    }
}
