package app.tvremote.core.shuffle

import java.time.LocalDate
import java.time.Month

/** Tells a Christmas episode by its title and what it says happens in it: nobody lists them as such. */
object Christmas {
    private const val EDGE = """(?<![\p{L}\p{N}])"""
    private const val END = """(?![\p{L}\p{N}])"""
    private fun words(vararg w: String) = Regex("$EDGE(?:${w.joinToString("|")})$END", RegexOption.IGNORE_CASE)

    /** Only ever said of Christmas, whenever it aired. */
    private val SURE = words(
        """\p{L}*(?:christmas|xmas|krustmas)\p{L}*""", "x-mas", "santa", "santas", "saint nick", "st\\.? nick", "kris kringle", "krampus", "grinch", "yule", "yuletide",
        "mistletoe", "reindeers?", "north pole", "ebenezer", "scrooge", "['’]?tis the season", "['’]?tis the .{1,20} season", "nativity", "secret santa",
        "noel", "jingle bells?", "silent night",
    )
    /** Said of Christmas around then, and of other things in June. */
    private val IN_SEASON = words("holidays?", "\\p{L}*holidays?", "elf", "elves", "sleighs?", "jingle\\p{L}*", "carol(?:s|ing|ers?)", "gingerbread", "eggnog", "snowman", "snowed in", "gifts?", "presents")
    /** A dog, places and people. */
    private val NOT_HIM = Regex("""santa['’]?s little helper|santa (?:monica|barbara|fe|cruz|ana|clara|clarita|maria|rosa|anita)|(?<=\p{L} )noel|noel (?=\p{Lu})""", RegexOption.IGNORE_CASE)

    fun isIt(title: String, summary: String?, aired: LocalDate?): Boolean {
        val said = NOT_HIM.replace("$title\n${summary.orEmpty()}", " ")
        return SURE.containsMatchIn(said) || (aired != null && inSeason(aired) && IN_SEASON.containsMatchIn(said))
    }

    /** From late November, when shows air theirs, to New Year. */
    private fun inSeason(d: LocalDate) = d.month == Month.DECEMBER || (d.month == Month.NOVEMBER && d.dayOfMonth >= 24)
}
