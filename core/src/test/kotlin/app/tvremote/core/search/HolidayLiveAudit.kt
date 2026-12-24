package app.tvremote.core.search

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Checks the holiday lists ([HolidayTitles]) against live TMDB data, and writes down what each
 * holiday comes to on the big apps. Runs only where TMDB_TOKEN is set (the "Soon audit" workflow).
 */
class HolidayLiveAudit {
    private val gate = Semaphore(8)
    private suspend fun <T> ask(block: suspend () -> T): T = gate.withPermit {
        var last: Throwable? = null
        repeat(5) { n -> runCatching { return@withPermit block() }.onFailure { last = it; kotlinx.coroutines.delay(500L * (n + 1)) } }
        throw last!!
    }

    @Test
    fun everyListedTitleIsWhatItSays() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val report = StringBuilder()
        val wrong = mutableListOf<String>()
        HolidayTitles.shows.map { k -> async {
            val s = ask { t.series(k.id) }
            val name = if (s.name != k.name) "WRONG NAME ${s.name}" else null
            k to (listOfNotNull(name) + k.episodes.map { (h, at) ->
                val e = s.episodes.firstOrNull { it.season == at.season && it.number == at.number } ?: return@map "WRONG ${h.id} ${at.code} isn't there"
                val says = h.says(e.name.orEmpty(), e.overview, e.airDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, k.name)
                "${h.id} ${at.code} ${e.name}${if (says) "" else " (doesn't say so: ${e.overview.orEmpty().take(220)})"}"
            })
        } }.awaitAll().forEach { (k, lines) -> lines.forEach { l -> "${k.name}: $l".let { report.appendLine(it); if ("WRONG" in it) wrong += it } } }

        // Netflix, Disney+, Prime Video, HBO Max, Hulu, Apple TV+, Paramount+, Peacock.
        val apps = ask { t.allProviders("movie") }.filter { Tmdb.serviceId(it.name) in setOf("netflix", "disney", "prime", "hbo", "hulu", "apple", "paramount", "peacock") }.map { it.id }
        for (h in Holiday.entries) {
            val byHand = HolidayTitles.untagged(h).map { id -> async { ask { t.details("movie/$id") } } }.awaitAll()
            report.appendLine("== ${h.id} by hand: " + byHand.joinToString { it.title.orEmpty() })
            for (type in listOf("movie", "tv")) for (sort in listOf("trending", "known")) {
                val found = (1..2).map { p -> async { ask { t.discover(type, apps, emptyList(), sort, p, h.tags) } } }.awaitAll().flatten()
                report.appendLine("== ${h.id} $type $sort, of ${found.size}: " + found.filter { HolidayTitles.fits(h, it) }.take(30).joinToString { it.title ?: it.name.orEmpty() })
            }
        }
        java.io.File(System.getProperty("user.dir"), "build/holiday-audit.txt").apply { parentFile.mkdirs() }.writeText(report.toString())
        assertTrue(wrong.isEmpty(), "Listed wrong:\n" + wrong.joinToString("\n"))
    }
}
