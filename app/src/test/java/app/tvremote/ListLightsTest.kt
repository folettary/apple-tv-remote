package app.tvremote

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import app.tvremote.devices.DeviceHub.Availability
import app.tvremote.devices.EpisodeItem
import app.tvremote.devices.Shuffle
import app.tvremote.ui.LibraryScreen
import app.tvremote.ui.Palette
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.dayName
import app.tvremote.ui.dayNameShort
import app.tvremote.ui.likelyStillPlaying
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

/**
 * My List with something in every section, made up on the spot (no network): the sections' order,
 * This week's days, and that nothing in them is cut off at any text size.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp-xhdpi", application = ListLightsApp::class)
class ListLightsTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    private fun open(scale: Float = 1f) {
        app.hub.shuffle.save(MIX)
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                TvRemoteTheme { Box(Modifier.background(Palette.Background)) { LibraryScreen(app.hub) {} } }
            }
        }
        compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); compose.onAllNodesWithTag("section:COMING UP").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private val width get() = 411 * compose.density.density

    /** What's on the page that's showing, top to bottom. */
    private fun sections(): List<String> =
        compose.onAllNodes(SemanticsMatcher("section") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("section:") == true }, useUnmergedTree = true)
            .fetchSemanticsNodes().filter { it.boundsInRoot.let { b -> b.width > 0 && b.left >= 0 && b.left < width } }
            .sortedBy { it.boundsInRoot.top }.map { it.config[SemanticsProperties.TestTag].removePrefix("section:") }

    @Test fun shufflesComeAfterWhatYouCanWatchNow() {
        open()
        assertEquals(
            listOf("CONTINUE WATCHING", "THIS WEEK", "START WATCHING", "SHUFFLES", "COMING UP", "RENT OR BUY", "CAUGHT UP & WATCHED", "NOT ON YOUR APPS", "IN THEATERS"),
            sections(),
        )
        shot("all-0")
        assertTrue("a long count keeps its word on a 411dp phone", compose.onAllNodesWithText("111 left", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        compose.onAllNodesWithText("Shows").onFirst().performClick()
        compose.waitForIdle()
        assertEquals(listOf("CONTINUE WATCHING", "THIS WEEK", "START WATCHING", "SHUFFLES", "COMING UP", "CAUGHT UP"), sections())
        compose.onAllNodesWithText("Movies").onFirst().performClick()
        compose.waitForIdle()
        assertTrue("no shuffles on Movies: ${sections()}", "SHUFFLES" !in sections() && "READY TO WATCH" in sections())
        shot("movies")
    }

    private fun day(n: Long) = compose.onAllNodesWithTag("day:${LocalDate.now().plusDays(n)}", useUnmergedTree = true).fetchSemanticsNodes()
        .map { it.boundsInRoot }.firstOrNull { it.width > 0 && it.left >= 0 && it.right <= width }

    @Test fun thisWeekGoesDayByDay() {
        open()
        assertTrue("today comes first", day(0) != null)
        // Two shows and a movie on one day are one day, as wide as its three posters.
        compose.onAllNodesWithTag("strip:thisWeekRow").onFirst().performTouchInput { swipeLeft(startX = right, endX = centerX, durationMillis = 400) }
        compose.waitForIdle()
        shot("week-swiped")
        val names = compose.onAllNodesWithText(dayName(LocalDate.now().plusDays(4)), useUnmergedTree = true)
        assertTrue(names.fetchSemanticsNodes().isNotEmpty())
        names.onFirst().performClick()
        compose.waitForIdle()
        shot("week-big-day")
        val b = day(4)
        assertTrue("tapping a day's name brings all of it on the screen", b != null)
        assertTrue("three posters wide", b!!.width > width * 0.8f)
    }

    /** Posters are as big as three across allow, in every row and in See all, with the same small gap. */
    @Test fun postersAreBigWithSmallGaps() {
        open()
        val dp = compose.density.density
        fun row(section: String) = compose.onAllNodes(androidx.compose.ui.test.hasTestTag("art") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("strip:$section")), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 && it.left >= 0 && it.right < width }.sortedBy { it.left }
        for (section in listOf("startNow", "comingAll")) {
            val r = row(section)
            assertTrue("three whole posters in $section: ${r.size}", r.size >= 3)
            assertTrue("$section: ${r[0].width / dp}", r[0].width / dp > 117)
            assertEquals("gap in $section", 6f, (r[1].left - r[0].right) / dp, 0.6f)
        }
        // The next one still shows at the edge, so the row looks like it goes on.
        assertTrue("the fourth peeks in", width - row("startNow")[2].right > 18 * dp)
    }

    /** Movies on their way to theaters wait in Coming up by date, not under Not on your apps, and never look like they're coming to an app. */
    @Test fun theaterMoviesWaitInComingUp() {
        open()
        fun inRow(section: String, m: SemanticsMatcher) = compose.onAllNodes(m and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("strip:$section")), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 }
        val marks = inRow("comingAll", androidx.compose.ui.test.hasContentDescription("In theaters"))
        assertTrue("both are marked: $marks", marks.size >= 2)
        val words = inRow("comingAll", androidx.compose.ui.test.hasText("Theaters"))
        assertEquals(marks.size, words.size)
        // After Landman (in 14 days), before the one in 32.
        val order = inRow("comingAll", androidx.compose.ui.test.hasTestTag("art")).sortedBy { it.left }
        assertTrue("second and third in the row", marks.minOf { it.left } > order[0].right && marks.minOf { it.left } < order[1].right)
        shot("theaters")
    }

    /** Movies you'd pay for say so in Coming soon's gold words, in This week, Coming up and Rent or buy, never with a bare $. */
    @Test fun paidMoviesReadLikeComingSoon() {
        open()
        fun inRow(section: String, m: SemanticsMatcher) = compose.onAllNodes(m and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("strip:$section")), useUnmergedTree = true)
            .fetchSemanticsNodes().count { it.boundsInRoot.width > 0 }
        assertEquals("Rent or buy", 1, inRow("rentBuy", androidx.compose.ui.test.hasText("Rent now")))
        // The rest are off to the side in their rows: See all has them, each with its day.
        fun shown(m: SemanticsMatcher) = compose.onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 && it.left >= 0 && it.right <= width }.size
        for (section in listOf("THIS WEEK", "COMING UP")) {
            compose.onAllNodesWithTag("section:$section").onFirst().performClick()
            compose.waitForIdle()
            shot("paid-$section".replace(' ', '-'))
            // A longer line may be in its short form.
            assertEquals("$section: one to rent or buy later, one to rent now", 2, listOf("Rent or buy", "Rent now", "Rent").sumOf { shown(androidx.compose.ui.test.hasText(it)) })
            assertEquals("$section: rent now, then the app", 1, shown(androidx.compose.ui.test.hasContentDescription("then on")))
            assertEquals("$section: no bare $", 0, shown(androidx.compose.ui.test.hasContentDescription("Rent or buy")))
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
        }
    }

    /** Still playing with a date at home (The Hunger Games): in both rows. Long gone from theaters (Digger), out to rent already, or not open yet: not In theaters. */
    @Test fun inTheatersUntilItsDayAtHome() {
        open()
        // Both pages with movies (All and Movies) have the row.
        fun inRow(title: String) = compose.onAllNodes(androidx.compose.ui.test.hasText(title, substring = true) and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("strip:theaters")), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        assertTrue("Avengers", inRow("Avengers"))
        assertTrue("The Hunger Games", inRow("Hunger Games"))
        for (gone in listOf("Digger", "Spider-Man", "Coyote", "Beekeeper")) assertTrue(gone, !inRow(gone))
        shot("theaters-too")
        val today = LocalDate.of(2026, 12, 24)
        assertTrue(likelyStillPlaying(LocalDate.of(2026, 11, 20), today))
        assertTrue(!likelyStillPlaying(LocalDate.of(2026, 10, 2), today))
    }

    @Test fun appLogosNeverCoverThePosters() {
        open()
        fun boxes(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 && it.height > 0 }
        val logos = boxes("app")
        val art = boxes("art")
        // Movies coming to theaters have a projector instead.
        assertTrue("logos are still there (${logos.size})", logos.size >= 9)
        assertTrue("so are posters (${art.size})", art.size >= 10)
        for (l in logos) assertTrue("logo at $l is on a poster", art.none { it.overlaps(l) })
    }

    /** A Continue watching card: the poster and its strip in the ring, the words and the app on the strip, and the next date in the ring's bottom. */
    @Test fun continueWatchingFitsOnTheStripInsideTheRing() {
        open()
        // Every card, as a grid.
        compose.onAllNodesWithTag("section:CONTINUE WATCHING").onFirst().performClick()
        compose.waitForIdle()
        shot("continue-all")
        val dp = compose.density.density
        fun box(m: SemanticsMatcher) = compose.onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.first { it.width > 0 && it.left >= 0 && it.left < width }
        val words = box(androidx.compose.ui.test.hasText("S6 E3"))
        val left = box(androidx.compose.ui.test.hasContentDescription("5 left"))
        val next = box(SemanticsMatcher("next") { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith("Next episode") } == true })
        val art = compose.onAllNodesWithTag("art", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.left <= words.left + 6 * dp && it.right > words.left && it.bottom < words.top }.maxBy { it.bottom }
        assertTrue("the count is beside the episode", left.left > words.right && kotlin.math.abs(left.center.y - words.center.y) < 2)
        assertTrue("the next date is under the strip: $next under $words", next.top >= words.bottom - 1)
        val app = compose.onAllNodesWithTag("app", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.first { it.left > left.left && it.right <= art.right + 6 * dp && it.top >= art.bottom && it.bottom <= words.bottom + 8 }
        assertTrue("the app is on the same line", kotlin.math.abs(app.center.y - words.center.y) < 2)
        assertTrue("no more than 40dp under the poster: ${(app.bottom - art.bottom) / dp}", app.bottom - art.bottom < 40 * dp)
        assertTrue("the whole card, ring and all, is as short as before: ${(next.bottom - art.bottom) / dp}", next.bottom - art.bottom < 42 * dp)
    }

    @Test fun seeAllSaysEachDay() {
        open()
        compose.onAllNodesWithTag("section:THIS WEEK").onFirst().performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText(dayNameShort(LocalDate.now().plusDays(4)), useUnmergedTree = true).fetchSemanticsNodes().size >= 3)
        shot("week-all")
    }

    /** Shuffling a mix: the light races until the shuffle has picked, then the tile says what's coming on. */
    @Test fun theShuffleLightLandsOnThePick() {
        open()
        fun <T> set(flow: String, v: T) {
            val f = Shuffle::class.java.getDeclaredField(flow).apply { isAccessible = true }.get(app.hub.shuffle)
            @Suppress("UNCHECKED_CAST") (f as kotlinx.coroutines.flow.MutableStateFlow<T>).value = v
        }
        fun shows(t: String) = compose.onAllNodesWithText(t, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        compose.mainClock.autoAdvance = false
        fun pass(ms: Long) = repeat((ms / 100).toInt()) { shadowOf(Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(100) }
        try {
            set("_finding", MIX.id)
            pass(1_000)
            assertTrue("racing", shows("Picking one"))
            val pick = MIX.shows[2]
            set("_run", Shuffle.Run(MIX, pick, "home", Shuffle.Doing.OPENING, EpisodeItem(5, 12, "Homer Goes to College", null, emptyList()), "Disney+"))
            set("_finding", null)
            pass(3_500)
            assertTrue("landed", shows("S5 E12, starting now") && shows(pick.title))
            pass(4_000)
            assertTrue("and back to the mix", shows("4 shows"))
        } finally { set("_run", null); compose.mainClock.autoAdvance = true }
    }

    @Test @Config(qualifiers = "w360dp-h3600dp-xhdpi") fun nothingCutAtNormalText() = nothingCut(1f)
    @Test @Config(qualifiers = "w360dp-h3600dp-xhdpi") fun nothingCutAtLargerText() = nothingCut(1.3f)
    @Test @Config(qualifiers = "w360dp-h3600dp-xhdpi") fun nothingCutAtTheLargestText() = nothingCut(2f)

    private fun nothingCut(scale: Float) {
        open(scale)
        shot("text-$scale")
        assertEquals("", compose.cutText("mylist@$scale").joinToString("\n"))
        // Cards side by side end level, whatever they say.
        val strips = compose.onAllNodesWithTag("strip", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 }
        assertTrue("strips on screen", strips.size >= 8)
        for ((top, row) in strips.groupBy { it.top.toInt() }) assertTrue("uneven strips at $top, text $scale: ${row.map { it.height }}", row.maxOf { it.height } - row.minOf { it.height } < 2)
    }

    /** Only with LIST_SHOTS=dir in the environment: pictures to look at. */
    private fun shot(name: String) {
        val dir = System.getenv("LIST_SHOTS") ?: return
        val v = compose.activity.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        // A picture's fade starts at its first drawing: the last copy counts.
        repeat(8) {
            repeat(12) { Thread.sleep(12); shadowOf(Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(48) }
            compose.waitForIdle()
            compose.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        }
        java.io.File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}

private val MIX = Shuffle.Mix("mix:1", "Cartoons", listOf("fg" to "Family Guy", "sp" to "South Park", "si" to "The Simpsons", "fu" to "Futurama").map { (k, t) -> Shuffle.MixShow("tv/$k", null, t, art("p_$k")) })

/** Posters to look at: LIST_ART is a folder of them (see [ListLightsTest.shot]); without it, none load. */
private fun art(key: String) = System.getenv("LIST_ART")?.let { "file://$it/$key.jpg" }

/** A list with every kind of title in it, set up before the app starts. */
class ListLightsApp : TvRemoteApp() {
    private fun on(id: String) = Services.byApiId(id)!!.let { WatchOption(it.apiId, it.displayName, it, "https://example.com/$id", "subscription", null, true) }

    override fun onCreate() {
        getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit().putBoolean("setup_done", true).putBoolean("battery_asked", true).commit()
        val today = LocalDate.now()
        val items = mutableListOf<String>()
        val shows = mutableListOf<Triple<String, String, List<EpisodeItem>>>()
        val movies = mutableListOf<Pair<String, Availability>>()
        fun save(id: String, k: String, title: String, series: Boolean, extra: String = "") {
            items += """{"id":"$id","title":${org.json.JSONObject.quote(title)},"isSeries":$series,"numbering":1,"addedAt":${1765000000000L - items.size}${art(k)?.let { ",\"poster\":\"$it\"" } ?: ""}$extra}"""
        }
        /** [out] of [total] episodes of its season are out; the first [seen] are watched; the next one is [next] days off. */
        fun show(k: String, title: String, app: String, season: Int, out: Int, total: Int = out, seen: Int = 0, next: Long? = null) {
            val eps = (1..total).map { n ->
                val date = if (n <= out) today.minusDays(200L - n) else today.plusDays((next ?: 0) + (n - out - 1) * 7L)
                EpisodeItem(season, n, "Episode $n", date, listOf(on(app)),
                    // Out later today, not yet.
                    outAt = if (n > out && date == today) date.atTime(23, 59, 59).atZone(java.time.ZoneId.systemDefault()).toInstant() else null)
            }
            // A premiere's last season, all watched.
            val before = if (out == 0 && season > 1) listOf(EpisodeItem(season - 1, 1, "Before", today.minusDays(400), listOf(on(app)))) else emptyList()
            val watched = (before + eps.take(seen)).joinToString(",") { "\"${it.key}\"" }
            shows += Triple("tv/$k", title, before + eps)
            save("tv/$k", k, title, true, if (watched.isEmpty()) "" else ",\"watched\":[$watched]")
        }
        val rent = listOf(on("prime").copy(kind = "rent", included = false))
        fun movie(k: String, title: String, a: Availability, extra: String = "") { movies += "movie/$k" to a; save("movie/$k", k, title, false, extra) }

        show("pitt", "The Pitt", "hbo", 2, 15, seen = 8)
        show("severance", "Severance", "apple", 2, 10, seen = 4)
        show("slow", "Slow Horses", "apple", 6, 7, 8, seen = 2, next = 3)
        show("fallout", "Fallout", "prime", 2, 8, seen = 5)
        show("snl2", "Saturday Night Live", "peacock", 22, 120, seen = 9)
        show("survivor", "Survivor", "paramount", 51, 12, 14, seen = 12, next = 0)
        show("silo", "Silo", "apple", 3, 7, 10, seen = 7, next = 2)
        show("shrinking", "Shrinking", "apple", 4, 0, 8, next = 4)
        show("tlou", "The Last of Us", "hbo", 3, 1, 7, seen = 1, next = 4)
        movie("insideout", "Inside Out 2", Availability.Coming(today.plusDays(4), on("disney")))
        movie("jum", "Jumanji: Open World", Availability.Coming(today.plusDays(2), null, theaters = true))
        show("abbott", "Abbott Elementary", "disney", 6, 7, 20, seen = 7, next = 6)
        movie("dune", "Dune: Part Two", Availability.Streaming(listOf(on("hbo"))), ",\"runtime\":167,\"year\":2024")
        // To rent or buy that day; out to rent now and on Netflix that day.
        movie("digger", "Digger", Availability.Coming(today.plusDays(7), null, paidOnly = true), ",\"theatersSince\":\"${today.minusDays(80)}\",\"theatersCheckedAt\":${System.currentTimeMillis()}")
        movie("spidey", "Spider-Man: Brand New Day", Availability.Coming(today.plusDays(7), on("netflix"), paidNow = rent))
        show("andor", "Andor", "disney", 1, 12)
        movie("interstellar", "Interstellar", Availability.Streaming(listOf(on("paramount"))), ",\"runtime\":169,\"year\":2014")
        show("frm", "From", "netflix", 1, 10, 12, next = 5)
        movie("matrix", "The Matrix", Availability.Streaming(listOf(on("hbo"))), ",\"runtime\":136,\"year\":1999")
        show("landman", "Landman", "paramount", 3, 0, 10, next = 14)
        movie("hunger", "The Hunger Games: Sunrise on the Reaping", Availability.Coming(today.plusDays(25), null, paidOnly = true), ",\"theatersSince\":\"${today.minusDays(34)}\",\"theatersCheckedAt\":${System.currentTimeMillis()}")
        movie("coyote", "Coyote vs. Acme", Availability.Coming(today.plusDays(27), on("hbo"), paidNow = rent))
        movie("beek", "The Beekeeper 2", Availability.Coming(today.plusDays(23), null, theaters = true))
        movie("bone", "Children of Blood and Bone", Availability.Coming(today.plusDays(23), null, theaters = true))
        show("snl", "The Tonight Show Starring Jimmy Fallon", "peacock", 52, 0, 10, next = 32)
        show("boys", "The Boys", "prime", 5, 0, 8, next = 70)
        movie("avatar", "Avatar", Availability.Coming(today.plusDays(400), on("disney")))
        movie("oppen", "Oppenheimer", Availability.Streaming(listOf(on("prime").copy(kind = "rent", included = false))))
        show("bear", "The Bear", "disney", 1, 8, seen = 8)
        show("ted", "Ted Lasso", "apple", 1, 8, seen = 8)
        movie("heat", "Heat", Availability.Streaming(listOf(on("netflix"))), ",\"watched\":[\"MOVIE\"]")
        movie("tron", "Tron", Availability.Unavailable)
        movie("avengers", "Avengers: Doomsday", Availability.Unavailable, ",\"theatersSince\":\"${today.minusDays(4)}\",\"theatersCheckedAt\":${System.currentTimeMillis()}")
        getSharedPreferences("library", Context.MODE_PRIVATE).edit().putString("items", items.joinToString(",", "[", "]")).commit()
        super.onCreate()
        shows.forEach { (id, t, eps) -> hub.library.pretendEpisodes(id, t, eps) }
        movies.forEach { (id, a) -> hub.library.pretendMovie(id, a) }
    }
}
