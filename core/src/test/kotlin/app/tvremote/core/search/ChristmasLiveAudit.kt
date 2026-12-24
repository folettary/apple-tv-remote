package app.tvremote.core.search

import app.tvremote.core.shuffle.Christmas
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import java.io.File
import java.time.LocalDate

/** Live: which episodes of well-known cartoons count as Christmas ones. Runs only where TMDB_TOKEN is set (CI). */
class ChristmasLiveAudit {
    @Test fun audit() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val out = StringBuilder()
        for (n in listOf("Family Guy", "South Park", "The Simpsons", "Futurama", "American Dad!", "Bob's Burgers", "King of the Hill", "Rick and Morty", "SpongeBob SquarePants", "Archer", "The Cleveland Show", "Big Mouth", "Solar Opposites", "Beavis and Butt-Head")) {
            val id = t.seriesIdByTitle(n, null) ?: run { out.appendLine("$n: not found"); null } ?: continue
            val s = t.series(id)
            out.appendLine("== $n (${s.episodes.size})")
            for (e in s.episodes) {
                val d = e.airDate?.takeIf { it.isNotBlank() }?.let(LocalDate::parse)
                val yes = Christmas.isIt(e.name.orEmpty(), e.overview, d)
                val near = d != null && (d.monthValue == 12 || d.monthValue == 11 && d.dayOfMonth > 23)
                if (yes || near) out.appendLine("${if (yes) "YES" else " no"} S${e.season}E${e.number} $d ${e.name} | ${e.overview?.replace('\n', ' ')?.take(260)}")
            }
        }
        File("build/christmas-audit.txt").apply { parentFile.mkdirs() }.writeText(out.toString())
    }
}
