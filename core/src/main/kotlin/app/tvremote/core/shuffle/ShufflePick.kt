package app.tvremote.core.shuffle

import kotlin.random.Random

/** Which episode comes on next: any of them, without repeats, and never the second half of a story. */
object ShufflePick {
    data class Ep(val key: String, val title: String)

    /** How many episodes go by before one may come round again (fewer when the show is short). */
    const val NO_REPEAT = 50

    private val PART = Regex("""(?:\((\d+)\)|,?\s*\bpart\s+(\d+|one|two|three|four|i{1,3}|iv))\s*$""", RegexOption.IGNORE_CASE)

    /** 2 for "Go God Go XII (2)" or "The Best of Both Worlds, Part II"; null for a story of its own. */
    fun part(title: String): Int? {
        val m = PART.find(title.trim()) ?: return null
        val s = (m.groupValues[1].ifEmpty { m.groupValues[2] }).lowercase()
        return s.toIntOrNull() ?: when (s) { "one", "i" -> 1; "two", "ii" -> 2; "three", "iii" -> 3; "four", "iv" -> 4; else -> null }
    }

    /**
     * The next one from [all] (in order). [recent]: keys played lately, oldest first. A story in
     * parts is started at part 1 and followed by its next part.
     */
    fun next(all: List<Ep>, recent: List<String>, random: Random = Random.Default): Ep? {
        if (all.isEmpty()) return null
        val i = all.indexOfFirst { it.key == recent.lastOrNull() }
        val was = if (i >= 0) part(all[i].title) else null
        if (was != null) all.getOrNull(i + 1)?.takeIf { part(it.title) == was + 1 }?.let { return it }
        val starts = all.filter { (part(it.title) ?: 1) <= 1 }.ifEmpty { all }
        val skip = recent.takeLast(minOf(NO_REPEAT, starts.size - 1)).toSet()
        return starts.filter { it.key !in skip }.ifEmpty { starts }.random(random)
    }
}
