package app.tvremote.core.search

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*
import java.time.LocalDate
import kotlin.test.Test

/** Temporary: gathers what the holiday lists are made from. */
class HolidayScout {
    private val shows = """The Office:2005|Friends|Seinfeld|Parks and Recreation|Brooklyn Nine-Nine|The Simpsons|Family Guy|South Park|Bob's Burgers|King of the Hill|American Dad!|Futurama|Modern Family|How I Met Your Mother|The Big Bang Theory|Young Sheldon|Two and a Half Men|New Girl|Community|30 Rock|Scrubs:2001|Frasier:1993|Cheers|Everybody Loves Raymond|The King of Queens|That '70s Show|Malcolm in the Middle|The Middle|The Goldbergs:2013|black-ish|Fresh Off the Boat|Abbott Elementary|Superstore|Ted Lasso|Schitt's Creek|It's Always Sunny in Philadelphia|Curb Your Enthusiasm|Arrested Development|Full House|Family Matters|Home Improvement|Roseanne|The Fresh Prince of Bel-Air|Boy Meets World|The Nanny|Will & Grace|Sex and the City|Gilmore Girls|Gossip Girl:2007|Grey's Anatomy|ER:1994|This Is Us|The West Wing|The X-Files|Supernatural:2005|Buffy the Vampire Slayer|Castle:2009|Bones|Psych|Monk|Mad Men|The Sopranos|Doctor Who:2005|Ghosts:2021|What We Do in the Shadows|Wednesday|Stranger Things|Regular Show|Adventure Time|Gravity Falls|Phineas and Ferb|SpongeBob SquarePants|Rugrats:1991|Bluey:2018|Only Murders in the Building|Shrinking|Hacks|The Bear|Mom:2013|Last Man Standing|Happy Endings:2011|Rick and Morty|Beavis and Butt-Head:1993|The League|The Conners|Emily in Paris|Black Mirror|Downton Abbey|The Crown|Sabrina, the Teenage Witch|Charmed:1998|Dawson's Creek|One Tree Hill|Criminal Minds|Law & Order: Special Victims Unit|NCIS:2003|Archer|Family Ties|The Golden Girls|Living Single|Martin:1992|Everybody Hates Chris|The Bernie Mac Show|Insecure|Sherlock|Nobody Wants This|Extras:2005|Peep Show|Gavin & Stacey|Derry Girls|Big Mouth|Bojack Horseman|Hawkeye|Punky Brewster:1984|Reba|Last Week Tonight|A Different World|Step by Step|Married... with Children|3rd Rock from the Sun|Raising Hope|The Neighborhood|Animaniacs:1993|Dexter:2006|Freaks and Geeks|My So-Called Life|The O.C.|Heartland:2007|Virgin River|Little House on the Prairie|The Waltons|Star Trek: The Next Generation|M*A*S*H|I Love Lucy|WKRP in Cincinnati|Bewitched|The Dick Van Dyke Show|Married at First Sight"""
    private val movies = mapOf(
        Holiday.CHRISTMAS to "Home Alone:1990|Elf:2003|The Grinch:2018|How the Grinch Stole Christmas:2000|How the Grinch Stole Christmas!:1966|Red One:2024|Die Hard:1988|The Holiday:2006|The Polar Express:2004|It's a Wonderful Life:1946|Love Actually:2003|The Nightmare Before Christmas:1993|Gremlins:1984|Edward Scissorhands:1990|Batman Returns:1992|Lethal Weapon:1987|Violent Night:2022|Klaus:2019|A Christmas Story:1983|National Lampoon's Christmas Vacation:1989|The Santa Clause:1994|Jingle All the Way:1996|Bad Santa:2003|Scrooged:1988|The Muppet Christmas Carol:1992|Miracle on 34th Street:1947|Miracle on 34th Street:1994|White Christmas:1954|While You Were Sleeping:1995|Four Christmases:2008|Fred Claus:2007|Deck the Halls:2006|The Family Stone:2005|Last Christmas:2019|Office Christmas Party:2016|The Night Before:2015|Krampus:2015|Black Christmas:1974|Arthur Christmas:2011|The Christmas Chronicles:2018|Home Alone 2: Lost in New York:1992|A Charlie Brown Christmas:1965|Rudolph the Red-Nosed Reindeer:1964|Frosty the Snowman:1969|Kiss Kiss Bang Bang:2005|Iron Man 3:2013|The Holdovers:2023|Carol:2015|Happiest Season:2020|Spirited:2022|Candy Cane Lane:2023|Noelle:2019|The Shop Around the Corner:1940|Holiday Inn:1942|Trading Places:1983|Eyes Wide Shut:1999|Little Women:1994",
        Holiday.NEW_YEAR to "When Harry Met Sally...:1989|New Year's Eve:2011|Trading Places:1983|The Apartment:1960|Sleepless in Seattle:1993|Bridget Jones's Diary:2001|200 Cigarettes:1999|About Time:2013|Holiday:1938|An Affair to Remember:1957|Four Rooms:1995|Strange Days:1995|Ghostbusters II:1989|The Poseidon Adventure:1972|Someone Great:2019|Snowpiercer:2013|High School Musical:2006|Entrapment:1999|End of Days:1999|Phantom Thread:2017|Y2K:2024|Get Santa:2014|Rudolph's Shiny New Year:1976|Happy New Year, Charlie Brown!:1986|Midnight Kisses:2024|In Search of a Midnight Kiss:2007|Boogie Nights:1997|The Gold Rush:1925|Sunset Boulevard:1950",
        Holiday.VALENTINE to "The Notebook:2004|La La Land:2016|10 Things I Hate About You:1999|Pretty Woman:1990|Valentine's Day:2010|Sleepless in Seattle:1993|Love Actually:2003|Crazy, Stupid, Love.:2011|Notting Hill:1999|When Harry Met Sally...:1989|You've Got Mail:1998|Eternal Sunshine of the Spotless Mind:2004|Titanic:1997|The Proposal:2009|Pride & Prejudice:2005|50 First Dates:2004|How to Lose a Guy in 10 Days:2003|Hitch:2005|The Princess Bride:1987|Dirty Dancing:1987|My Best Friend's Wedding:1997|Crazy Rich Asians:2018|About Time:2013|To All the Boys I've Loved Before:2018|To All the Boys: P.S. I Still Love You:2020|Always Be My Maybe:2019|Set It Up:2018|Anyone But You:2023|The Big Sick:2017|Before Sunrise:1995|Casablanca:1943|My Bloody Valentine:1981|Be My Valentine, Charlie Brown:1975|Lady and the Tramp:1955|Heart Eyes:2025|Ghost:1990|Shakespeare in Love:1998|Say Anything...:1989|13 Going on 30:2004|The Holiday:2006|A Walk to Remember:2002|P.S. I Love You:2007|Isn't It Romantic:2019|Love, Rosie:2014|Me Before You:2016|Moonstruck:1987",
        Holiday.EASTER to "Hop:2011|Peter Rabbit:2018|Peter Rabbit 2: The Runaway:2021|Rise of the Guardians:2012|Easter Parade:1948|The Ten Commandments:1956|It's the Easter Beagle, Charlie Brown!:1974|Ben-Hur:1959|The Passion of the Christ:2004|The Greatest Story Ever Told:1965|Jesus Christ Superstar:1973|Godspell:1973|King of Kings:1961|Risen:2016|The Prince of Egypt:1998|Here Comes Peter Cottontail:1971|The Dog Who Saved Easter:2014|Zootopia:2016|Who Framed Roger Rabbit:1988|Wallace & Gromit: The Curse of the Were-Rabbit:2005|Steel Magnolias:1989|Chocolat:2000|Miss Potter:2006|Easter Sunday:2022|Son of God:2014|The Easter Bunny Is Comin' to Town:1977|VeggieTales: An Easter Carol:2004|Winnie the Pooh: Springtime with Roo:2004|The Robe:1953|The Long Good Friday:1980|Watership Down:1978",
        Holiday.JULY_4 to "Independence Day:1996|The Sandlot:1993|Top Gun: Maverick:2022|Top Gun:1986|National Treasure:2004|Born on the Fourth of July:1989|The Patriot:2000|Jaws:1975|Captain America: The First Avenger:2011|Hamilton:2020|1776:1972|Rocky:1976|Rocky IV:1985|Apollo 13:1995|Air Force One:1997|A League of Their Own:1992|Forrest Gump:1994|Independence Day: Resurgence:2016|I Know What You Did Last Summer:1997|Yankee Doodle Dandy:1942|Hidden Figures:2016|Miracle:2004|Field of Dreams:1989|The Right Stuff:1983|Blow Out:1981|Mr. Smith Goes to Washington:1939|National Treasure: Book of Secrets:2007|White House Down:2013|Olympus Has Fallen:2013|The Music Man:1962|Lincoln:2012|Saving Private Ryan:1998|American Graffiti:1973|Dazed and Confused:1993|Armageddon:1998|Glory:1989|Team America: World Police:2004|Joe Dirt:2001|An American Tail:1986|The Return of the Living Dead:1985|This Is 40:2012|Brokeback Mountain:2005|Unstoppable:2010",
        Holiday.HALLOWEEN to "Hocus Pocus:1993|Hocus Pocus 2:2022|Halloween:1978|Halloween:2018|Beetlejuice:1988|Beetlejuice Beetlejuice:2024|Ghostbusters:1984|Scream:1996|Hotel Transylvania:2012|Corpse Bride:2005|The Nightmare Before Christmas:1993|It's the Great Pumpkin, Charlie Brown:1966|The Addams Family:1991|Addams Family Values:1993|Casper:1995|Halloweentown:1998|Trick 'r Treat:2007|Coraline:2009|The Craft:1996|Practical Magic:1998|The Exorcist:1973|The Shining:1980|A Nightmare on Elm Street:1984|Friday the 13th:1980|The Rocky Horror Picture Show:1975|Monster House:2006|Goosebumps:2015|Hubie Halloween:2020|The Conjuring:2013|It:2017|Frankenweenie:2012|ParaNorman:2012|Young Frankenstein:1974|The Lost Boys:1987|Sleepy Hollow:1999|Carrie:1976|Poltergeist:1982|Get Out:2017|The Witches:1990|Twitches:2005|Haunted Mansion:2023|The Haunted Mansion:2003|Donnie Darko:2001|Jennifer's Body:2009|Shaun of the Dead:2004|What We Do in the Shadows:2014|Terrifier:2018|Terrifier 3:2024|Ernest Scared Stupid:1991",
        Holiday.THANKSGIVING to "Planes, Trains and Automobiles:1987|Free Birds:2013|Addams Family Values:1993|Tower Heist:2011|A Charlie Brown Thanksgiving:1973|Thanksgiving:2023|Home for the Holidays:1995|Pieces of April:2003|The Ice Storm:1997|Hannah and Her Sisters:1986|Krisha:2015|Friendsgiving:2020|You've Got Mail:1998|Dan in Real Life:2007|Dutch:1991|Grumpy Old Men:1993|Son in Law:1993|Knives Out:2019|Scent of a Woman:1992|The Blind Side:2009|Fantastic Mr. Fox:2009|The Oath:2018|Garfield's Thanksgiving:1989|Alice's Restaurant:1969|Rocky:1976|Miracle on 34th Street:1947|Prisoners:2013|Stuffed:2024|What's Cooking?:2000|She's Gotta Have It:1986|The Humans:2021|Lez Bomb:2018|Instant Family:2018|Nobody's Fool:1994",
    )

    @Test
    fun scout() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val call = Tmdb::class.java.getDeclaredMethod("get", String::class.java, Map::class.java).apply { isAccessible = true }
        val gate = Semaphore(8)
        suspend fun ask(path: String, vararg p: Pair<String, String>): JsonObject = gate.withPermit {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                var last: Throwable? = null
                repeat(5) { n -> runCatching { return@withContext Json.parseToJsonElement(call.invoke(t, path, mapOf("language" to "en-US") + p) as String).jsonObject }.onFailure { last = it; Thread.sleep(500L * (n + 1)) } }
                throw last!!
            }
        }
        fun JsonElement.s(k: String) = jsonObject[k]?.jsonPrimitive?.contentOrNull.orEmpty()
        val out = StringBuilder()
        for (h in Holiday.entries) {
            out.appendLine("== ${h.id} tags " + h.tags.map { id -> id.toString() + "=" + runCatching { ask("keyword/$id").s("name") }.getOrDefault("?") })
            val hand = movies[h].orEmpty().split("|").map { m -> async {
                val title = m.substringBeforeLast(":"); val y = m.substringAfterLast(":")
                val r = ask("search/movie", "query" to title, "primary_release_year" to y)["results"]!!.jsonArray.firstOrNull() ?: return@async "HAND? $m"
                val n = r.s("title"); "HAND ${r.s("id")}|$n|${r.s("release_date").take(4)}|v${r.s("vote_count")}|${if (h.says(n, r.s("overview"))) "says" else "-"}${if (n != title) " (asked $title)" else ""}"
            } }.awaitAll()
            hand.forEach { out.appendLine(it) }
            for (type in listOf("movie", "tv")) {
                val found = (1..(if (type == "tv") 4 else 9)).map { p -> async { ask("discover/$type", "with_keywords" to h.tags.joinToString("|"), "sort_by" to "vote_count.desc", "page" to "$p")["results"]!!.jsonArray } }.awaitAll().flatten()
                val nk = if (type == "tv") "name" else "title"; val dk = if (type == "tv") "first_air_date" else "release_date"
                for (yes in listOf(true, false)) out.appendLine("TAGGED $type says=$yes: " + found.filter { h.says(it.s(nk), it.s("overview")) == yes }.joinToString("; ") { "${it.s("id")} ${it.s(nk)} ${it.s(dk).take(4)} v${it.s("vote_count")}" })
            }
        }
        out.appendLine("== shows")
        val lines = shows.split("|").map { s -> async { runCatching {
            val title = s.substringBefore(":", s).let { if (s.substringAfterLast(":").toIntOrNull() != null) s.substringBeforeLast(":") else s }; val year = s.substringAfterLast(":").toIntOrNull()
            val r = ask("search/tv", *listOfNotNull("query" to title, year?.let { "first_air_date_year" to "$it" }).toTypedArray())["results"]!!.jsonArray.maxByOrNull { (if (it.s("name").equals(title, true)) 1e6 else 0.0) + it.s("vote_count").toDouble() } ?: return@runCatching "SHOW? $s"
            val id = r.s("id").toInt()
            val base = ask("tv/$id")
            val seasons = base["seasons"]!!.jsonArray.map { it.s("season_number").toInt() }.filter { it > 0 }
            val eps = seasons.chunked(20).flatMap { c -> ask("tv/$id", "append_to_response" to c.joinToString(",") { "season/$it" }).let { b -> c.flatMap { n -> b["season/$n"]?.jsonObject?.get("episodes")?.jsonArray.orEmpty() } } }
            val name = r.s("name")
            "SHOW $id|$name|${r.s("first_air_date").take(4)}|v${r.s("vote_count")}|g${base["genres"]!!.jsonArray.map { it.s("id") }}\n" + Holiday.entries.mapNotNull { h ->
                eps.filter { e -> h.says(e.s("name"), e.s("overview"), runCatching { LocalDate.parse(e.s("air_date")) }.getOrNull(), name) }
                    .sortedByDescending { e -> e.s("vote_average").toDouble().let { v -> val c = e.s("vote_count").toDouble(); (v * c + 7.4 * 15) / (c + 15) } + (if (h.named(e.s("name"))) .25 else 0.0) }.take(4)
                    .takeIf { it.isNotEmpty() }?.joinToString("; ", "  ${h.id}: ") { e -> "S${e.s("season_number")}E${e.s("episode_number")} ${e.s("name")} ${e.s("air_date").drop(5)} ${e.s("vote_average").take(3)}/${e.s("vote_count")}${if (h.named(e.s("name"))) "*" else ""}" }
            }.joinToString("\n")
        }.getOrElse { "SHOWERR $s ${it.cause ?: it}" } } }.awaitAll()
        lines.forEach { out.appendLine(it) }
        java.io.File(System.getProperty("user.dir"), "build/scout.txt").apply { parentFile.mkdirs() }.writeText(out.toString())
    }
}
