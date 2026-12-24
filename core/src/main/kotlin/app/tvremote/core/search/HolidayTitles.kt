package app.tvremote.core.search

import app.tvremote.core.search.Holiday.CHRISTMAS
import app.tvremote.core.search.Holiday.EASTER
import app.tvremote.core.search.Holiday.HALLOWEEN
import app.tvremote.core.search.Holiday.JULY_4
import app.tvremote.core.search.Holiday.NEW_YEAR
import app.tvremote.core.search.Holiday.THANKSGIVING
import app.tvremote.core.search.Holiday.VALENTINE

/** An episode by its place in the show. */
@kotlinx.serialization.Serializable
data class EpisodeAt(val season: Int, val number: Int) {
    val code: String get() = "S$season E$number"
}

/**
 * What belongs to a holiday that TMDB can't tell: well-known movies nobody tagged or whose
 * description never says it, and the holiday episodes of well-known shows. Made from TMDB's own
 * lists; HolidayLiveAudit checks it against them.
 */
object HolidayTitles {
    /** A show and its one episode for each holiday it has one for. */
    class Known(val id: Int, val name: String, val episodes: Map<Holiday, EpisodeAt>)

    /** Whether a movie or show tagged with [h] on TMDB really is one for it. */
    fun fits(h: Holiday, item: TmdbItem): Boolean = when {
        item.id in Never[h].orEmpty() -> false
        // Everything tagged Halloween is at least spooky, which is what you're after then.
        h == HALLOWEEN || (!item.isSeries() && item.id in Tagged[h].orEmpty()) -> true
        else -> h.says(item.title ?: item.name.orEmpty(), item.overview)
    }

    /** Movies for [h] that aren't tagged, best known first. */
    fun untagged(h: Holiday): List<Int> = Untagged[h].orEmpty()

    /** Tagged on TMDB, and right, though their descriptions don't say so. */
    private val Tagged: Map<Holiday, Set<Int>> = mapOf(
        CHRISTMAS to setOf(562, 364, 508965, 258480, 1621, 9714, 615665, 426543, 9778, 2064, 406994, 460793, 11412, 9587, 520172, 9745, 15167, 555850, 643882, 17379,
            20334, 9969, 798021, 654974, 662546, 531438, 741074, 134375, 484510, 785533, 909, 810873, 50393, 13376, 732670),
        NEW_YEAR to setOf(639, 1621, 284, 858, 2978, 5, 281, 551, 503, 1844, 4564, 615665, 599, 8356, 16274, 11934, 2769, 17379, 13485, 14588, 9946, 734280, 653218),
        VALENTINE to setOf(11036, 313369, 4951, 114, 508, 509, 10229, 200727, 296096, 858, 239, 72570, 222935, 20943, 1921, 14326, 574936, 437515, 51528),
        EASTER to setOf(81188, 615, 335778, 387893),
        JULY_4 to setOf(138832, 493066),
        THANKSGIVING to setOf(2758, 59108, 111969, 5143, 209263, 175574, 11520, 309245, 70868, 340402, 25330, 259043),
    )

    private val Untagged: Map<Holiday, List<Int>> = mapOf(
        CHRISTMAS to listOf(941, 162, 5236, 68721, 13485),
        NEW_YEAR to listOf(10947, 400617, 962),
        VALENTINE to listOf(50646, 639, 9489, 38, 597, 18240, 4348, 1824, 9919, 8488, 2493, 88, 8874, 455207, 122906, 466282, 565426, 513576, 384677, 1072790, 416477, 76,
            289, 10340, 251, 1934, 2028, 10096, 6023, 449563, 2039),
        EASTER to listOf(381719, 522478, 6844, 665, 2428, 12545, 43158, 36362, 9837, 235260, 29912, 10860, 533, 392),
        JULY_4 to listOf(11528, 361743, 744, 2059, 2024, 578, 1771, 14902, 1366, 1374, 568, 9772, 11287, 3597, 3087, 381284, 14292, 2323, 9549, 11644, 3083, 6637, 13671,
            838, 95, 4978),
        HALLOWEEN to listOf(7340, 747, 14836, 694, 419430),
        THANKSGIVING to listOf(9489, 7211, 10315, 1366, 491418),
    )

    /** Set on the day, but nothing you'd put on for it. */
    private val Never: Map<Holiday, Set<Int>> = mapOf(
        CHRISTMAS to setOf(1034541, 420634, 663712), // Terrifier
        NEW_YEAR to setOf(157354, 605886), // Fruitvale Station, To Catch a Killer
        VALENTINE to setOf(11020), // Picnic at Hanging Rock
        JULY_4 to setOf(655302), // Attack on Finland
    )

    private val Letters = mapOf('c' to CHRISTMAS, 'n' to NEW_YEAR, 'v' to VALENTINE, 'e' to EASTER, 'j' to JULY_4, 'h' to HALLOWEEN, 't' to THANKSGIVING)

    /** Best known first. Each line: TMDB's id, the name, and its episodes (c2x10: Christmas is season 2, episode 10). */
    val shows: List<Known> by lazy {
        """
        2316 The Office | c2x10 v2x16 h2x5
        1668 Friends | c7x10 n6x10 v1x14 h8x6 t5x8
        456 The Simpsons | c1x1 v4x15 e10x18 j7x25 h6x6 t2x7
        48891 Brooklyn Nine-Nine | c3x10 h1x6 t1x10
        2190 South Park | c1x9 e11x5 j2x8 h1x7 t1x8
        1434 Family Guy | c9x7 v11x12 h9x4 t10x6
        97546 Ted Lasso | c2x4
        1400 Seinfeld | c9x10 t6x8
        8592 Parks and Recreation | c2x12 v2x16 h5x5
        1421 Modern Family | c1x10 n4x11 v1x15 h2x6 t6x8
        32726 Bob's Burgers | c13x10 v8x8 h6x3 t4x5
        1418 The Big Bang Theory | c2x11 v6x16 h1x6 t7x9
        1100 How I Met Your Mother | c2x11 n1x11 v5x15 h1x6 t3x9
        4586 Gilmore Girls | c1x10 v6x15 t3x9
        125935 Abbott Elementary | c2x10 v2x14 h2x6
        66732 Stranger Things | h2x2
        136315 The Bear | c2x6
        1420 New Girl | c2x11 v1x13 h2x6 t1x6
        18347 Community | c2x11 v2x15 h2x6
        61662 Schitt's Creek | c4x13
        4546 Curb Your Enthusiasm | c3x9 n10x1 h2x3
        2710 It's Always Sunny in Philadelphia | c6x13 v12x8 h6x7 t9x10
        615 Futurama | c2x8 n1x1 v4x4
        60625 Rick and Morty | c1x3 t5x6
        1416 Grey's Anatomy | c2x12 n2x13 v6x14 h4x5 t2x9
        136311 Shrinking | t2x12
        4608 30 Rock | c2x9 v4x13
        82596 Emily in Paris | c4x6
        62649 Superstore | c3x7 v2x14 e4x16 h2x7
        387 SpongeBob SquarePants | c2x9 v1x32 h1x26
        82728 Bluey | c1x52 e2x52
        40075 Gravity Falls | h1x12
        52 That '70s Show | c1x12 v1x16 h2x5 t1x9
        2004 Malcolm in the Middle | c3x7 h2x2 t5x4
        3452 Frasier | c6x10 n7x12 v6x14 h5x3 t4x7
        2140 Everybody Loves Raymond | c2x12 h3x6 t3x10
        1892 The Fresh Prince of Bel-Air | c1x15 v4x18 h1x8 t1x12
        67136 This Is Us | c1x10 v1x15 h2x6 t1x8
        95 Buffy the Vampire Slayer | c3x10 v2x16 h2x6 t4x8
        4087 The X-Files | c6x6
        1622 Supernatural | c3x8 v5x14 h4x7
        688 The West Wing | c1x10 t2x8
        1104 Mad Men | c4x2 v2x1 t1x13
        1395 Gossip Girl | c1x11 v5x15 h3x7 t1x9
        2673 The O.C. | c1x13 n1x14 v1x19 t1x11
        42009 Black Mirror | c2x4
        2122 King of the Hill | c5x8 v2x14 h2x4 t4x7
        1433 American Dad! | c8x7 v6x12 h7x3 t7x6
        4238 The King of Queens | c6x11 v1x16 h4x6 t3x8
        1422 The Middle | c7x10 n9x11 v3x15 h7x6 t6x7
        49009 The Goldbergs | c3x10 v3x14 h1x6 t2x7
        141 Cheers | c6x12 v9x17 h5x5 t5x9
        2706 Roseanne | c6x12 v3x17 h3x7 t6x10
        1558 Home Improvement | c5x12 h2x6 t7x9
        4313 Full House | c2x9 n4x13 t1x9
        2685 Family Matters | c2x13 v3x18 h2x7
        1777 Boy Meets World | c5x11 v6x16 t4x10
        252 Everybody Hates Chris | c1x11 n4x10 v1x14 e3x14 h1x6 t2x8
        61381 black-ish | c1x10 v1x13 h2x6 t3x7
        61692 Fresh Off the Boat | c2x10 h4x4 t2x8
        126027 Ghosts | c4x9 h1x5
        71728 Young Sheldon | h2x6 t2x9
        2691 Two and a Half Men | c4x11 t1x10
        4589 Arrested Development | c2x6 v1x12
        31132 Regular Show | c4x9 n5x14 h3x4 t5x12
        1877 Phineas and Ferb | c2x37 n4x2 h3x22
        3022 Rugrats | c2x27 h1x16 t5x25
        250923 Nobody Wants This | c3x9 v2x4
        124101 Hacks | c3x7
        74204 Big Mouth | c5x8 n5x10 v3x1 t5x5
        61222 BoJack Horseman | h5x8
        2382 Freaks and Geeks | h1x3
        1101 My So-Called Life | c1x15 h1x9
        4588 ER | c2x10 n1x12 v1x16 t10x8
        1911 Bones | c1x9 v6x14 h3x5
        1419 Castle | c5x9 v5x14 h2x6
        1447 Psych | c3x9
        1695 Monk | c4x9
        4614 NCIS | c6x11 h4x6 t20x8
        4057 Criminal Minds | h6x6
        1405 Dexter | t4x9
        4454 Will & Grace | c4x12 h1x5 t2x7
        2352 The Nanny | c1x8 v4x16
        1678 The Golden Girls | c2x11 v4x15
        605 Sabrina, the Teenage Witch | c5x10 v3x16 h1x5
        1981 Charmed | h3x4
        269 One Tree Hill | v8x15 h3x4
        2327 Dawson's Creek | v3x14
        39297 Last Man Standing | c1x10 h1x4 t3x9
        80550 The Conners | c2x9 v6x2 h1x3
        32815 Raising Hope | c3x10 h1x5 t1x9
        32829 Happy Endings | c2x9 v2x13 h2x5
        31497 The League | c4x12 t3x8
        13943 Beavis and Butt-Head | c3x26 h6x1
        155 3rd Rock from the Sun | c2x12 n4x9 v5x11 h3x5 t2x10
        4239 Married... with Children | c4x11 v8x17 h8x7 t11x6
        171 Martin | c1x15 h1x10 t3x11
        4270 Living Single | c1x15 t2x12
        115 A Different World | c4x11 t2x6
        654 Reba | c2x10 v2x16 t4x9
        2617 Step by Step | c3x11 j6x7 h4x6
        81144 The Neighborhood | c8x8 t1x8
        1693 The Bernie Mac Show | c1x7
        4556 Scrubs | c1x11
        76148 Derry Girls | h3x6
        815 Peep Show | c7x5 n7x6
        918 M*A*S*H | c7x14 n9x6 h11x2
        2730 I Love Lucy | c6x11
        4482 Bewitched | c1x15 h2x7 t4x12
        971 WKRP in Cincinnati | c2x11 t1x7
        1781 Little House on the Prairie | c1x14
        5021 The Waltons | e1x24 t2x10
        496 Family Ties | c2x9
        """.trimIndent().lines().map { line ->
            val (who, eps) = line.split(" | ")
            Known(who.substringBefore(' ').toInt(), who.substringAfter(' '), eps.split(' ').associate { e ->
                val (s, n) = e.drop(1).split('x')
                Letters.getValue(e[0]) to EpisodeAt(s.toInt(), n.toInt())
            })
        }
    }
}
