package app.tvremote

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import app.tvremote.devices.DeviceHub.Availability
import app.tvremote.devices.EpisodeItem
import app.tvremote.ui.Palette
import app.tvremote.ui.ShowDetail
import app.tvremote.ui.TitleRef
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.episodeName
import app.tvremote.ui.friendlyDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

private fun on(id: String, kind: String = "subscription", price: String? = null) =
    Services.byApiId(id)!!.let { WatchOption(it.apiId, it.displayName, it, "https://example.com/$id", kind, price, kind == "subscription") }

private fun art(key: String) = System.getenv("LINE_ART")?.let { "file://$it/$key.jpg" }

/**
 * The middle of a title page (the picture with Play, the tickets for what's next, the cast) in every
 * state a title can be in: nothing it could do before is gone, and nothing is cut off. Offline. Set
 * LINE_SHOTS to a folder to get pictures, and LINE_ART to a folder of art to have in them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1500dp-xhdpi", application = BigPictureApp::class)
class BigPictureTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()
    private val which = mutableStateOf("")
    private val scale = mutableFloatStateOf(1f)

    private fun open(k: String) {
        val first = which.value.isEmpty()
        which.value = k
        if (first) {
            compose.waitUntil(20_000) { app.hub.knownCast("movie/pay") != null }
            compose.setContent {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, scale.floatValue)) {
                    TvRemoteTheme { key(which.value) { Box(Modifier.background(Palette.Background)) { ShowDetail(app.hub, BigPictureApp.ref(which.value)) {} } } }
                }
            }
        }
        compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); compose.onAllNodesWithTag("reveal:open", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        settle()
    }

    private fun settle() { repeat(8) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(200) }; compose.waitForIdle() }

    private fun shown(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes()
    private fun says(vararg texts: String) = texts.forEach { assertTrue("'$it' is on the page", shown(it).isNotEmpty()) }
    private fun tickets() = compose.onAllNodesWithTag("section:next", useUnmergedTree = true).fetchSemanticsNodes().flatMap { all(it) }
        .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.TestTag)?.takeIf { it.startsWith("ticket:") }?.removePrefix("ticket:")?.let { it to n.boundsInRoot } }
    /** The other apps under the first Play button. */
    private fun alsoOn() = compose.onAllNodesWithTag("alsoOn", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.let(::all).orEmpty()
        .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull { it.startsWith("Play on ") }?.removePrefix("Play on ") }
    private fun all(n: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> = listOf(n) + n.children.flatMap(::all)

    @Test fun midwayHasPlayYourPlaceAndATicketForEachApp() {
        open("reggie")
        shot("reggie", 24)
        says("Rusty and Miguel", "S1 E4 · 21\u00A0min", "3 of 5 watched", "2 to watch, newest is S1 E5", "Play on Peacock", "Record", "Times", "Tracy Morgan", "Reggie Dinkins")
        assertTrue(shown("Next S1 E6 · Now We're Doing This").isNotEmpty())
        assertEquals("one Play button, your other app as a logo", listOf("Netflix"), alsoOn())
        val t = tickets()
        assertEquals("the first one out is first", listOf("NBC", "Peacock"), t.map { it.first })
        assertEquals("side by side", t[0].second.top, t[1].second.top, 1f)
        assertEquals("the same height", t[0].second.height, t[1].second.height, 1f)
        compose.onAllNodesWithText("Record").onFirst().performClick()
        settle()
        says("I record this", "Set up recording in YouTube TV")
        compose.onAllNodesWithText("I record this").onFirst().performClick()
        settle()
        says("Recording")
        compose.onAllNodesWithText("Times").onFirst().performClick()
        settle()
        says("New episodes on Peacock", "Automatic")
    }

    @Test fun caughtUpSaysWhenItsBack() {
        open("snl")
        shot("snl", 24)
        says("You're caught up", "Recording", "Kenan Thompson")
        assertTrue("its day is said once", shown("Watched S52 E9 · Timothée Chalamet · ${friendlyDate(LocalDate.now().minusDays(4))}").isNotEmpty())
        assertTrue("a name that's only its day isn't a name", shown("Next S52 E10").isNotEmpty())
        open("over")
        shot("over")
        says("You're caught up")
        assertTrue(tickets().isEmpty())
    }

    @Test fun notOutYetLeadsWithItsDay() {
        open("potter")
        shot("potter", 24)
        assertTrue(compose.onAllNodesWithText("Premieres", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        says("in 3 days", "On HBO Max")
    }

    @Test fun moviesReadyToPayForAndComing() {
        open("ready"); shot("ready", 24)
        says("Ready to watch", "2h\u00A046m", "Play on HBO Max")
        assertEquals("one Play button", 1, compose.onAllNodesWithText("Play on", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("the rest as logos, in order", listOf("Apple TV", "Prime Video", "YouTube TV", "Netflix"), alsoOn())
        open("pay"); shot("pay", 24)
        says("Rent or buy", "Rent", "Buy", "$3.99", "$14.99", "Prime Video", "Apple TV")
        open("coming"); shot("coming")
        says("in 12 days", "On HBO Max", "Until then, to rent or buy", "$5.99")
        open("theaters"); shot("theaters", 30)
        says("In 23 days", "At home", "No date announced yet")
        open("nowhere"); shot("nowhere")
        says("Not streaming right now")
    }

    @Test fun nothingIsCutOffAtAnyTextSize() {
        val problems = mutableListOf<String>()
        for (k in listOf("reggie", "snl", "potter", "long", "pay", "coming", "ready", "theaters")) for (s in listOf(1f, 1.3f, 2f)) {
            scale.floatValue = s
            open(k)
            if (s > 1f || k == "long") shot("text-$k-$s", 2)
            problems += compose.cutText("$k at $s")
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun anEpisodesNameWithoutItsDay() {
        fun name(title: String, date: LocalDate?) = episodeName(EpisodeItem(1, 4, title, date, emptyList()))
        val d = LocalDate.of(2026, 12, 19)
        assertEquals("Timothée Chalamet", name("December 19 - Timothée Chalamet", d))
        assertEquals(null, name("December 19", d))
        assertEquals("the next morning on Peacock", "Ariana Grande", name("December 19 - Ariana Grande", d.plusDays(1)))
        assertEquals("another day is its real name", "January 6", name("January 6", d))
        assertEquals("May 4 Be With You", name("May 4 Be With You", LocalDate.of(2026, 5, 4)))
        assertEquals(null, name("Episode 4", d))
    }

    private fun shot(name: String, settles: Int = 5) {
        val dir = System.getenv("LINE_SHOTS") ?: return
        val v = compose.activity.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        // A picture's fade starts at its first drawing: the last copy counts.
        repeat(settles) { settle(); b.eraseColor(0); compose.runOnUiThread { v.draw(android.graphics.Canvas(b)) } }
        java.io.File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** A title in each state, with its wide picture and cast, set up before the app starts. */
class BigPictureApp : TvRemoteApp() {
    override fun onCreate() {
        val prefs = getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit().putBoolean("setup_done", true).putBoolean("battery_asked", true)
        for ((id, k) in listOf("peacock" to "peacock", "hbo" to "hbo", "youtubetv" to "youtubetv", "prime" to "prime", "apple" to "apple", "netflix" to "netflix")) art("ic_$k")?.let { prefs.putString("logo_$id", it) }
        prefs.commit()
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        fun people(prefix: String, vararg p: Pair<String, String>) = p.mapIndexed { i, (n, part) ->
            """{"id":${prefix.hashCode() + i},"name":"$n"${art("$prefix${i + 1}")?.let { ",\"photo\":\"$it\"" } ?: ""},"character":"$part"}"""
        }.joinToString(",", "[", "]")
        val casts = mapOf(
            "tv/reggie" to people("r", "Tracy Morgan" to "Reggie Dinkins", "Daniel Radcliffe" to "Arthur Tobin", "Erika Alexander" to "Monica", "Bobby Moynihan" to "Rusty Boyd", "Precious Way" to "Brina", "Jalyn Hall" to "Carmelo", "Michael Kosta" to "Brett Mann", "Craig Robinson" to "Jerry Basmati"),
            "tv/snl" to people("s", "Kenan Thompson" to "", "Darrell Hammond" to "", "Colin Jost" to "", "Seth Meyers" to "", "Michael Che" to "", "Fred Armisen" to "", "Mikey Day" to "", "Kate McKinnon" to ""),
            "tv/long" to people("none", "Yahya Abdul-Mateen II" to "Supercalifragilistic the Third of Somewhere", "Christopher Mintz-Plasse" to "Himselfish", "Chukwudi Iwuji" to ""),
            "movie/ready" to people("d", "Timothée Chalamet" to "Paul Atreides", "Zendaya" to "Chani", "Rebecca Ferguson" to "Jessica", "Javier Bardem" to "Stilgar", "Josh Brolin" to "Gurney Halleck", "Austin Butler" to "Feyd-Rautha", "Florence Pugh" to "Princess Irulan", "Dave Bautista" to "Beast Rabban"),
            "movie/pay" to people("g", "Tom Cruise" to "Digger Rockwell", "Riz Ahmed" to "Ganesh", "John Goodman" to "President", "Sandra Hüller" to "Emma"),
        )
        val wides = mapOf("tv/snl" to "snbg", "tv/potter" to "hpwide", "movie/ready" to "dbg", "movie/pay" to "gbg", "movie/coming" to "gbg", "movie/theaters" to "gbg", "tv/over" to "hpwide")
        val ids = listOf("tv/reggie", "tv/snl", "tv/over", "tv/potter", "tv/long", "movie/ready", "movie/pay", "movie/coming", "movie/theaters", "movie/nowhere")
        java.io.File(cacheDir, "titles.json").apply { parentFile?.mkdirs() }.writeText(ids.joinToString(",", "{", "}") { id ->
            val about = when (id) {
                "tv/reggie" -> "A former football star who has fallen from grace sets out to win back his good name, with a filmmaker he isn't sure he can trust following his every step along the way."
                "tv/snl" -> "A late-night live sketch comedy and variety show, with a new host and musical guest every week and sketches about the news, the culture and whatever else happened since the last one."
                else -> "What it's about, in the three lines that show here before you ask for more: who it follows, where they are when it starts, and what they'll have to do about it before the end of it all."
            }
            """"$id":{"info":{"id":"$id","title":"${titles.getValue(id.substringAfter('/'))}","showType":"${if (id.startsWith("tv")) "series" else "movie"}","overview":"$about"${wides[id]?.let(::art)?.let { ",\"wide\":\"$it\"" } ?: ""}${if (id == "movie/ready") ",\"minutes\":166" else ""}},"infoAt":$now,"cast":${casts[id] ?: "[]"},"castAt":$now,"v":2}"""
        })
        fun ep(s: Int, n: Int, title: String, days: Long, vararg o: WatchOption, still: String? = null) =
            EpisodeItem(s, n, title, today.plusDays(days), o.toList(), minutes = 21, still = still?.let(::art), summary = "Things happen.")
        fun seen(s: Int, n: Int) = (1..n).joinToString(",") { "\"${EpisodeItem.key(s, it)}\"" }
        fun saved(k: String, watched: String = "", records: Boolean = false) =
            """{"id":"tv/$k","title":"${titles.getValue(k)}","isSeries":true,"numbering":1,"addedAt":1765000000000,"watched":[$watched]${if (records) ",\"recordsOnYttv\":true,\"recordedSince\":\"2020-01-01\"" else ""}}"""
        getSharedPreferences("library", Context.MODE_PRIVATE).edit()
            .putString("items", listOf(saved("reggie", seen(1, 3)), saved("snl", seen(52, 9), records = true), saved("over", seen(1, 2)), saved("potter"), saved("long", seen(1, 1))).joinToString(",", "[", "]")).commit()
        super.onCreate()
        fun soon(e: EpisodeItem, tvDays: Long, streamDays: Long) = today.plusDays(tvDays).let { tv ->
            e.copy(tvDate = tv, tvAt = tv.atTime(20, 30).atZone(zone).toInstant(), tvChannel = "NBC", streamDate = today.plusDays(streamDays), streamAt = today.plusDays(streamDays).atTime(3, 0).atZone(zone).toInstant())
        }
        hub.prefs.myServices = setOf("netflix", "hbo", "peacock", "youtubetv", "disney")
        val lib = hub.library
        lib.pretendEpisodes("tv/reggie", titles.getValue("reggie"), listOf("Pilot", "The Documentary", "Old Friends", "Rusty and Miguel", "The Hall").mapIndexed { i, t -> ep(1, i + 1, t, -60L + i * 7, on("peacock"), on("netflix"), still = "re4") } +
            soon(ep(1, 6, "Now We're Doing This", 12), 12, 13), recordChannel = "NBC", streamApp = "Peacock", outlet = "NBC")
        val monthDay = java.time.format.DateTimeFormatter.ofPattern("MMMM d", java.util.Locale.US)
        lib.pretendEpisodes("tv/snl", titles.getValue("snl"), (1..9).map { ep(52, it, if (it == 9) "${today.minusDays(4).format(monthDay)} - Timothée Chalamet" else "Host $it", -4L - (9 - it) * 7, on("peacock")) } +
            soon(ep(52, 10, today.plusDays(31).format(monthDay), 31), 31, 32), recordChannel = "NBC", streamApp = "Peacock", outlet = "NBC")
        lib.pretendEpisodes("tv/over", titles.getValue("over"), listOf(ep(1, 1, "One", -900, on("netflix")), ep(1, 2, "Two", -890, on("netflix"))))
        lib.pretendEpisodes("tv/potter", titles.getValue("potter"), (1..8).map { ep(1, it, "Episode $it", 3L + (it - 1) * 7) }, comingOn = listOf(on("hbo")), outlet = "HBO")
        lib.pretendEpisodes("tv/long", titles.getValue("long"), listOf(
            ep(1, 1, "One", -20, on("netflix")), ep(1, 2, "Supercalifragilisticexpialidocious and the Return of the King of the Hill Country", -13, on("prime").copy(channel = "MGM+")), ep(1, 3, "Three", -6, on("prime")),
            soon(ep(1, 4, "Chapter Four: The Vanishing of Everybody We Have Ever Known", 1), 1, 1),
        ), recordChannel = "Nickelodeon", streamApp = "Paramount+")
        lib.pretendMovie("movie/ready", Availability.Streaming(listOf(on("hbo"), on("apple"), on("prime"), on("youtubetv"), on("netflix"))))
        val paid = listOf(on("apple", "rent", "3.99 USD"), on("prime", "rent", "3.99 USD"), on("apple", "buy", "14.99 USD"), on("prime", "buy", "14.99 USD"), on("youtubetv", "addon"))
        lib.pretendMovie("movie/pay", Availability.Streaming(paid))
        lib.pretendMovie("movie/coming", Availability.Coming(today.plusDays(12), on("hbo"), paidNow = listOf(on("apple", "rent", "5.99 USD"))))
        lib.pretendMovie("movie/theaters", Availability.Coming(today.plusDays(23), null, theaters = true))
        lib.pretendMovie("movie/nowhere", Availability.Unavailable)
    }

    companion object {
        val titles = mapOf(
            "reggie" to "The Fall and Rise of Reggie Dinkins", "snl" to "Saturday Night Live", "over" to "Long Over", "potter" to "Harry Potter", "long" to "Long names",
            "ready" to "Dune: Part Two", "pay" to "Digger", "coming" to "Coming Movie", "theaters" to "Theaters Movie", "nowhere" to "Lost Movie",
        )
        private val posters = mapOf("reggie" to "rp", "snl" to "snp", "potter" to "hpc1", "ready" to "dp", "pay" to "gp", "coming" to "bone")
        fun ref(k: String): TitleRef {
            val series = k in setOf("reggie", "snl", "over", "potter", "long")
            return TitleRef("${if (series) "tv" else "movie"}/$k", titles.getValue(k), null, posters[k]?.let(::art), series, 2024)
        }
    }
}
