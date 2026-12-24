package app.tvremote.core.search

import app.tvremote.core.shuffle.Christmas
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * A holiday Discover can narrow to. Always there to pick; the days around it ([near]), Discover
 * also puts it on a shelf of its own.
 *
 * [tags]: TMDB's keywords for it. People add those by hand and loosely ("Jumanji" is under
 * Christmas), so a tagged title also has to say so in its name or description ([says]), or be one of
 * the well-known ones that don't ([HolidayTitles]).
 */
enum class Holiday(val id: String, val label: String, val tags: List<Int>) {
    CHRISTMAS("christmas", "Christmas", listOf(207317)),
    NEW_YEAR("newyear", "New Year’s", listOf(613, 5632)),
    VALENTINE("valentine", "Valentine’s", listOf(160404)),
    EASTER("easter", "Easter", listOf(9921, 9923)),
    JULY_4("july4", "July 4th", listOf(282190, 235503)),
    HALLOWEEN("halloween", "Halloween", listOf(3335)),
    THANKSGIVING("thanksgiving", "Thanksgiving", listOf(4543));

    /** The day itself in [year] (New Year's: its eve). */
    fun day(year: Int): LocalDate = when (this) {
        CHRISTMAS -> LocalDate.of(year, 12, 25)
        NEW_YEAR -> LocalDate.of(year, 12, 31)
        VALENTINE -> LocalDate.of(year, 2, 14)
        EASTER -> easter(year)
        JULY_4 -> LocalDate.of(year, 7, 4)
        HALLOWEEN -> LocalDate.of(year, 10, 31)
        THANKSGIVING -> LocalDate.of(year, 11, 1).with(TemporalAdjusters.dayOfWeekInMonth(4, DayOfWeek.THURSDAY))
    }

    /** The days Discover points it out, for the one in [year]. No two holidays share a day. */
    fun season(year: Int): ClosedRange<LocalDate> = day(year).let { d ->
        when (this) {
            CHRISTMAS -> THANKSGIVING.day(year).plusDays(1)..d.plusDays(1)
            NEW_YEAR -> d.minusDays(4)..d.plusDays(1)
            VALENTINE -> d.withDayOfMonth(1)..d
            EASTER, THANKSGIVING -> d.minusDays(14)..d
            JULY_4 -> d.minusDays(10)..d
            HALLOWEEN -> d.withDayOfMonth(1)..d
        }
    }

    /** Days until it next comes round; 0 on the day. */
    fun daysUntil(today: LocalDate): Int =
        ChronoUnit.DAYS.between(today, day(today.year).takeIf { !it.isBefore(today) } ?: day(today.year + 1)).toInt()

    /** Whether a movie or an episode is about it, by its [title] and what it says happens. [aired]: when it first came out, if known. */
    fun says(title: String, summary: String?, aired: LocalDate? = null, show: String = ""): Boolean {
        if (this == CHRISTMAS) return Christmas.isIt(show, title, summary, aired)
        val w = Words.getValue(this)
        val name = w.not?.replace(title, " ") ?: title
        val story = summary.orEmpty().let { w.not?.replace(it, " ") ?: it }
        if (w.sure.containsMatchIn(name) || w.sure.containsMatchIn(story)) return true
        return aired != null && aired in w.around(aired.year) && (w.then.containsMatchIn(name) || w.then.containsMatchIn(story))
    }

    /** Whether the name alone says it. */
    fun named(title: String): Boolean =
        if (this == CHRISTMAS) Christmas.isIt("", title, null, null) else Words.getValue(this).let { it.sure.containsMatchIn(it.not?.replace(title, " ") ?: title) }

    companion object {
        fun byId(id: String?): Holiday? = entries.firstOrNull { it.id == id }

        /** The one Discover points out on [today], if any. */
        fun near(today: LocalDate): Holiday? = entries.firstOrNull { today in it.season(today.year) || today in it.season(today.year - 1) }

        /** All of them, the one that's near first and then as they come round. */
        fun inOrder(today: LocalDate): List<Holiday> = near(today).let { n -> entries.sortedWith(compareBy({ it != n }, { it.daysUntil(today) })) }

        fun easter(year: Int): LocalDate {
            val a = year % 19; val b = year / 100; val c = year % 100
            val h = (19 * a + b - b / 4 - (8 * b + 13) / 25 + 15) % 30
            val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
            val n = h + l - 7 * ((a + 11 * h + 22 * l) / 451) + 114
            return LocalDate.of(year, n / 31, n % 31 + 1)
        }

        private fun words(vararg w: String) = Regex("""(?<![\p{L}\p{N}])(?:${w.joinToString("|")})(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

        /** [sure]: only ever said of it. [then]: said of it by what airs [around] it, and of other things otherwise. [not]: something else with its name. */
        private class Says(val sure: Regex, val then: Regex, val not: Regex? = null, val around: (Int) -> ClosedRange<LocalDate>)

        private val Words = mapOf(
            NEW_YEAR to Says(
                words("""new years?['’]?s?""", "times square ball"), words("midnight kiss", "ball drop"),
                Regex("""(?:chinese|lunar|jewish|persian|vietnamese|korean|school) new year\p{L}*|(?:in|for|of|into|start) (?:the|a) new year(?!['’]?s)""", RegexOption.IGNORE_CASE),
            ) { LocalDate.of(it, Month.DECEMBER, 20)..LocalDate.of(it, Month.DECEMBER, 31) },
            VALENTINE to Says(words("""valentines?['’]?s day""", """valentines['’]?""", """galentines?['’]?s?(?: day)?""", "v-day"), words("""valentines?['’]?s?""", "cupid")) {
                LocalDate.of(it, Month.FEBRUARY, 1)..LocalDate.of(it, Month.FEBRUARY, 21)
            },
            EASTER to Says(words("easter"), words("""egg hunts?""", "bunny"), Regex("""easter (?:island|eggs?)\p{L}*""", RegexOption.IGNORE_CASE)) { easter(it).minusDays(21)..easter(it).plusDays(7) },
            JULY_4 to Says(words("""(?:4th|fourth) of july""", "july (?:4th|fourth|4)", "independence day"), words("fireworks", "4th", "the fourth")) {
                LocalDate.of(it, Month.JUNE, 20)..LocalDate.of(it, Month.JULY, 12)
            },
            HALLOWEEN to Says(
                words("""\p{L}*hallowe['’]?en\p{L}*""", """trick[- ]or[- ]treat\p{L}*""", "treehouse of horror.*", """all hallows?['’]? eve""", """jack[- ]o['’]?[- ]?lanterns?"""),
                words("haunted house", "costumes?", "pumpkins?", "haunted", "ghosts?", "spooky"),
            ) { LocalDate.of(it, Month.OCTOBER, 15)..LocalDate.of(it, Month.NOVEMBER, 7) },
            THANKSGIVING to Says(words("""\p{L}*sgiving""", "turkey day"), words("turkeys?", "pilgrims?")) { LocalDate.of(it, Month.NOVEMBER, 10)..LocalDate.of(it, Month.NOVEMBER, 30) },
        )
    }
}
