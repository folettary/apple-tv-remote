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

    /** The part after [key] in a story told in parts; null when [key] isn't one, or was its last. */
    fun nextPart(all: List<Ep>, key: String?): Ep? {
        val i = all.indexOfFirst { it.key == key }
        val was = (if (i >= 0) part(all[i].title) else null) ?: return null
        return all.getOrNull(i + 1)?.takeIf { part(it.title) == was + 1 }
    }

    /** Which show of a mix is next: any of them alike, however long each runs, and mostly not the same one twice. */
    fun show(all: List<String>, last: String?, random: Random = Random.Default): String? {
        val others = all.filter { it != last }
        return (if (others.isNotEmpty() && random.nextFloat() < 0.8f) others else all).randomOrNull(random)
    }

    /**
     * The next one from [all] (in order). [recent]: keys played lately, oldest first. A story in
     * parts is started at part 1 and followed by its next part, unless [parts] is false.
     */
    fun next(all: List<Ep>, recent: List<String>, random: Random = Random.Default, parts: Boolean = true): Ep? {
        if (all.isEmpty()) return null
        if (parts) nextPart(all, recent.lastOrNull())?.let { return it }
        val starts = all.filter { (part(it.title) ?: 1) <= 1 }.ifEmpty { all }
        val skip = recent.takeLast(minOf(NO_REPEAT, starts.size - 1)).toSet()
        return starts.filter { it.key !in skip }.ifEmpty { starts }.random(random)
    }
}
