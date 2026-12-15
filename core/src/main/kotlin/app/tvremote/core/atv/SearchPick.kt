package app.tvremote.core.atv

/**
 * Checks a search pick against what the Apple TV then plays: the search helper opens the top
 * result without seeing the screen, so Now Playing is the only way to tell it was the right one.
 */
object SearchPick {
    /**
     * True when what's playing is [wanted] (a show or a movie), false when it's clearly something
     * else, null when the app named nothing to compare. A show matches on its series name or
     * its title (some apps put the show in the title and the episode in the subtitle).
     */
    fun matches(wanted: String, title: String?, series: String?, subtitle: String?): Boolean? {
        val w = norm(wanted)
        val names = listOfNotNull(series, title, subtitle).map(::norm).filter { it.isNotEmpty() }
        if (w.isEmpty() || names.isEmpty()) return null
        return names.any { n -> n == w || (n.startsWith(w) && n.removePrefix(w).let { rest -> PARTS.any { rest.startsWith(it) } }) }
    }

    /** What may follow the name without making it another title: "Stranger Things: Season 4". */
    private val PARTS = listOf("season", "series", "part", "volume", "vol", "chapter", "limitedseries", "episode")

    /** Lowercase letters and digits only, without a leading "the", a trailing year or "(U.S.)"-style tags. */
    internal fun norm(s: String): String = s.lowercase()
        .replace('&', ' ').replace(Regex("\\band\\b"), " ")
        .replace(Regex("\\((?:19|20)\\d\\d\\)|\\((?:us|u\\.s\\.|uk|u\\.k\\.)\\)"), " ")
        .replace(Regex("^\\s*the\\s+"), "")
        .filter { it.isLetterOrDigit() }
}
