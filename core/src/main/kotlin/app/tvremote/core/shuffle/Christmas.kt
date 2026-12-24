package app.tvremote.core.shuffle

import java.time.LocalDate
import java.time.Month

/**
 * Tells a Christmas episode by its title and by what it says happens in it, as nobody lists them
 * as such. A few well-known ones never say so: those are written down here ([UNSAID]).
 */
object Christmas {
    private fun words(vararg w: String) = Regex("""(?<![\p{L}\p{N}])(?:${w.joinToString("|")})(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

    /** Only ever said of Christmas. */
    private val SURE = words(
        """\p{L}*(?:christmas|xmas|krustmas)\p{L}*""", "x-mas", "santas?", "saint nick", """st\.? nick""", "kris kringle", "krampus", "grinch", "yule", "yuletide",
        "mistletoe", "reindeers?", "north pole", "scrooge", """tis the (?:[\p{L}\p{N}]+ )?season""", "nativity", "jingle bells?", "silent night",
    )
    /** Said of Christmas around then, and of other things in June. */
    private val IN_SEASON = words("holidays?", "elf", "elves", "sleighs?", "carol(?:s|ing|ers?)", "gingerbread", "eggnog")
    /** Set at Christmas, whenever it aired: a word in passing isn't enough then. */
    private val SET_THEN = words("(?:on|at|for|until|before|near) christmas", "christmas (?:eve|day|party|special|episode)", "secret santa")
    /** A dog, and places. */
    private val NOT_HIM = Regex("""santa['’]?s (?:little helper|village)|santa (?:monica|barbara|fe|cruz|ana|clara|clarita|maria|rosa|anita)\b""", RegexOption.IGNORE_CASE)

    private val UNSAID = mapOf(
        "The Simpsons" to listOf("Skinner's Sense of Snow", "She of Little Faith", "Gone Boy", "The Way of the Dog", "Manger Things", "O C'mon All Ye Faithful"),
        "King of the Hill" to listOf("The Unbearable Blindness of Laying", "Livin' on Reds, Vitamin C and Propane"),
        "Bob's Burgers" to listOf("The Bleakening"),
        "Family Guy" to listOf("The 2,000-Year-Old Virgin", "Gift of the White Guy", "The Peter Clause"),
        "South Park" to listOf("Bike Parade"),
        "Beavis and Butt-Head" to listOf("It's a Miserable Life"),
        "Rick and Morty" to listOf("Rattlestar Ricklactica"),
        "F Is for Family" to listOf("O Holy Moly Night", "Bye Bye, Frankie"),
        "Aqua Teen Hunger Force" to listOf("Mail Order Bride", "T-Shirt of the Dead"),
    ).map { (show, l) -> plain(show) to l.map(::plain) }.toMap()

    private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** [aired]: when it first came out, if known. */
    fun isIt(show: String, title: String, summary: String?, aired: LocalDate?): Boolean {
        // "The Bleakening (2)" is The Bleakening too.
        if (UNSAID[plain(show)]?.any { plain(title).startsWith(it) } == true) return true
        val name = NOT_HIM.replace(title, " ")
        val story = NOT_HIM.replace(summary.orEmpty(), " ")
        if (SURE.containsMatchIn(name)) return true
        if (aired != null && !inSeason(aired)) return SET_THEN.containsMatchIn(story)
        if (SURE.containsMatchIn(story)) return true
        return aired != null && !"$name $story".contains("thanksgiving", ignoreCase = true) && (IN_SEASON.containsMatchIn(name) || IN_SEASON.containsMatchIn(story))
    }

    /** From the middle of November, when the first ones air, to New Year. */
    private fun inSeason(d: LocalDate) = d.month == Month.DECEMBER || (d.month == Month.NOVEMBER && d.dayOfMonth >= 14)
}
