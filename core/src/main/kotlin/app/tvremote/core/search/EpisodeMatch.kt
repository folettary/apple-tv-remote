package app.tvremote.core.search

import java.time.LocalDate

/**
 * Finds the same episode in another catalog's list. Catalogs can number a show differently
 * (Futurama's seasons differ between TMDB, TVmaze and the streaming catalog), so an episode is
 * matched by its title first, and by its air date only when it has no real title. When it can't
 * tell, it says so (null) instead of guessing.
 */
object EpisodeMatch {
    data class Ep(val season: Int, val number: Int, val title: String?, val airDate: LocalDate?) {
        val key: String get() = "S${season}E$number"
    }

    /** Letters and digits only, lowercase, "&" as "and", the word "part" and a leading "the" dropped. */
    fun norm(t: String?): String {
        val raw = t.orEmpty()
        normCache[raw]?.let { return it }
        val n = raw.lowercase().replace("&", "and").replace(partRe, " ").filter { it.isLetterOrDigit() }.removePrefix("the")
        // Matching compares every episode title with every other: each title is worked out once.
        if (normCache.size > 50_000) normCache.clear()
        normCache[raw] = n
        return n
    }

    private val normCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Built once: compiling it on every call made long shows slow to match. */
    private val partRe = Regex("\\bpart\\b")

    private val genericRe = Regex("^(episode|chapter|part|ep|tba|tbd)?\\d*$")

    /** No real title: blank, "Episode 5", "TBA". */
    fun generic(t: String?): Boolean = norm(t).let { it.isEmpty() || genericRe.matches(it) }

    /** 1.0 for the same title; less the more edits it takes to turn one into the other. */
    fun similarity(a: String?, b: String?): Double {
        val x = norm(a); val y = norm(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        // "Part 1" and "Part 2" are different episodes, however alike the rest is.
        val dx = x.filter { it.isDigit() }; val dy = y.filter { it.isDigit() }
        if (dx.isNotEmpty() && dy.isNotEmpty() && dx != dy) return 0.0
        val d = levenshtein(x, y)
        val edits = 1.0 - d.toDouble() / maxOf(x.length, y.length)
        // One title inside the other ("Holiday Spectacular" in "The Futurama Holiday Spectacular").
        val (short, long) = if (x.length <= y.length) x to y else y to x
        val inside = if (short.length >= 10 && short.length * 2 >= long.length && short in long) 0.9 else 0.0
        return maxOf(edits, inside)
    }

    private fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    const val TITLE_MATCH = 0.85

    private fun close(a: LocalDate?, b: LocalDate?) = a != null && b != null && kotlin.math.abs(a.toEpochDay() - b.toEpochDay()) <= 1

    /**
     * [old]'s episode in [list], or null when it can't be told for sure.
     *  - A real title: the one episode whose title matches (small spelling differences allowed).
     *    Several equal matches are narrowed by air date, then by the same season and number.
     *    No match means null: a titled episode is never placed by date alone.
     *  - No real title: the same season and number when the air dates agree; otherwise the one
     *    episode out that day (or the same position among several out that day).
     */
    fun find(old: Ep, list: List<Ep>, oldList: List<Ep> = emptyList()): Ep? {
        if (!generic(old.title)) {
            val scored = list.filter { !generic(it.title) }.map { it to similarity(old.title, it.title) }.filter { it.second >= TITLE_MATCH }
            if (scored.isEmpty()) return null
            val exact = scored.filter { it.second == 1.0 }.map { it.first }
            val top = exact.ifEmpty {
                val best = scored.maxOf { it.second }
                scored.filter { it.second >= best - 0.05 }.map { it.first }
            }
            if (top.size == 1) return top[0]
            val byDate = top.filter { close(old.airDate, it.airDate) }
            if (byDate.size == 1) return byDate[0]
            return top.singleOrNull { it.season == old.season && it.number == old.number }
        }
        val same = list.firstOrNull { it.season == old.season && it.number == old.number }
        if (same != null && close(old.airDate, same.airDate)) return same
        val day = old.airDate ?: return null
        for (shift in longArrayOf(0, -1, 1)) {
            val there = list.filter { it.airDate == day.plusDays(shift) }.sortedWith(compareBy({ it.season }, { it.number }))
            if (there.isEmpty()) continue
            if (there.size == 1) return there[0]
            val group = oldList.filter { it.airDate == day }.sortedWith(compareBy({ it.season }, { it.number }))
            val at = group.indexOfFirst { it.season == old.season && it.number == old.number }
            return if (group.size == there.size && at >= 0) there[at] else null
        }
        return null
    }
}

/**
 * Moves watched marks ("S2E5") from the numbering a show was shown with before to the numbering
 * of a new episode list, without losing or misplacing any.
 */
object WatchedRemap {
    data class Result(
        /** The marks to keep: moved ones, unchanged ones, and anything that isn't an episode mark. */
        val watched: Set<String>,
        /** Marks that now have a different season or number (old key to new key). */
        val moved: Map<String, String>,
        /** Marks that stay as they were (same episode, same number). */
        val same: Set<String>,
        /**
         * Marks that couldn't be placed for sure and whose number now belongs to a different
         * episode: set aside instead of guessing, with the old title when known.
         */
        val parked: Map<String, String?>,
    )

    private val keyRe = Regex("^S(\\d+)E(\\d+)$")

    fun remap(watched: Set<String>, old: List<EpisodeMatch.Ep>, new: List<EpisodeMatch.Ep>): Result {
        val oldByKey = old.groupBy { it.key }
        val newByKey = new.associateBy { it.key }
        val passThrough = watched.filter { !keyRe.matches(it) }.toSet()
        val target = mutableMapOf<String, String>()
        val parked = mutableMapOf<String, String?>()
        val same = mutableSetOf<String>()
        for (k in watched.filter { keyRe.matches(it) }) {
            // The old list may hold the same number twice (two catalogs merged): use the entry
            // whose title fits the new list, and only when the candidates agree.
            val olds = oldByKey[k].orEmpty()
            val found = olds.map { o -> o to EpisodeMatch.find(o, new, old) }
            val hits = found.mapNotNull { it.second }.distinctBy { it.key }
            val now = newByKey[k]
            when {
                hits.size == 1 -> target[k] = hits[0].key
                hits.size > 1 -> parked[k] = olds.firstOrNull()?.title
                // Nothing recorded for this mark, or nothing at that number now: nothing contradicts it.
                olds.isEmpty() || now == null -> same += k
                // Same number and air date, and no real title on one side to say otherwise.
                (olds.all { EpisodeMatch.generic(it.title) } || EpisodeMatch.generic(now.title)) &&
                    olds.any { it.airDate != null && it.airDate == now.airDate } -> same += k
                // Same number, and neither side has a real title to compare: keep it.
                olds.all { EpisodeMatch.generic(it.title) } && EpisodeMatch.generic(now.title) && olds.all { it.airDate == null || now.airDate == null } -> same += k
                else -> parked[k] = olds.firstOrNull()?.title
            }
        }
        // Two marks landing on one episode are fine only when each is that episode (the old list
        // could hold one episode twice, under two numberings): every titled one matches its title
        // and at most one untitled one came out that day. Otherwise the extra ones are set aside.
        target.entries.map { it.key to it.value }.groupBy { it.second }.filter { it.value.size > 1 }.forEach { (to, entries) ->
            val there = newByKey[to]
            val olds = entries.map { e -> oldByKey[e.first]?.firstOrNull() }
            val untitled = olds.filter { it == null || EpisodeMatch.generic(it.title) }
            val alike = there != null && untitled.size <= 1 &&
                olds.filter { it != null && !EpisodeMatch.generic(it.title) }.all { EpisodeMatch.similarity(it!!.title, there.title) >= EpisodeMatch.TITLE_MATCH } &&
                untitled.all { o -> o != null && o.airDate != null && there.airDate != null && kotlin.math.abs(o.airDate.toEpochDay() - there.airDate.toEpochDay()) <= 1 }
            if (alike) return@forEach
            // The mark already on that number stays; the ones that would move onto it are set aside.
            val stays = entries.singleOrNull { it.first == to }?.first
            entries.filter { it.first != stays }.forEach { e -> target.remove(e.first); parked[e.first] = oldByKey[e.first]?.firstOrNull()?.title }
        }
        target.filter { it.key == it.value }.keys.forEach { same += it }
        val moved = target.filter { it.key != it.value }
        return Result(
            watched = passThrough + same + target.values,
            moved = moved,
            same = same,
            parked = parked,
        )
    }
}
