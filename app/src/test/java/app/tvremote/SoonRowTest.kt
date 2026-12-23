package app.tvremote

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.ImageSet
import app.tvremote.core.search.SearchHit
import app.tvremote.core.search.Services
import app.tvremote.core.search.Show
import app.tvremote.core.search.VerticalImage
import app.tvremote.core.search.WatchOption
import app.tvremote.ui.Palette
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.WatchScreen
import app.tvremote.ui.soonDay
import app.tvremote.ui.soonDayShort
import app.tvremote.ui.soonDays
import app.tvremote.ui.soonLit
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

/** Coming soon under its dates, from a made-up list (no network): one line per date, bare posters, nothing cut off. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xhdpi", application = SoonApp::class)
class SoonRowTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    private fun open(scale: Float = 1f, tall: Boolean = false) {
        if (tall) org.robolectric.RuntimeEnvironment.setQualifiers("+h3600dp")
        // Without a TMDB key the app has no Coming soon at all.
        org.junit.Assume.assumeTrue(app.hub.hasFreeSearch)
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                TvRemoteTheme { Box(Modifier.background(Palette.Background)) { WatchScreen(app.hub) {} } }
            }
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("Coming soon").onFirst().performClick()
        compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); boxes("soon:${day(1)}").any { it.left >= 0 && it.right <= compose.onRoot().fetchSemanticsNode().size.width } }
        compose.waitForIdle()
    }

    private fun boxes(tag: String): List<Rect> = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 }

    @Test fun eachDateIsAsWideAsItsPosters() {
        open()
        shot("soon-top")
        val one = boxes("soon:${day(1)}").single()
        val two = boxes("soon:${day(2)}").single()
        assertTrue("a day with two titles is over both: $one $two", two.width > one.width * 2 && two.width < one.width * 2.3f)
        assertEquals("same row", one.top, two.top, 1f)
        assertTrue(compose.onAllNodesWithText("Tomorrow", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun aDateThatRunsOnIsNamedOnce() {
        // Four titles on one day: the fourth starts the next row, under the same line but not the same name.
        val name = soonDay(LocalDate.now().plusDays(22))
        open(tall = true)
        shot("soon-tall")
        val row = boxes("soon:${day(22)}")
        assertEquals("the day is in two rows", 2, row.size)
        assertEquals(1, compose.onAllNodesWithText(name, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun cardsSayWhatThePosterDoesNot() {
        open(tall = true)
        fun seen(words: String) = compose.onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 }
        assertTrue("a new season", seen("Season 6").isNotEmpty())
        assertTrue("a new show", seen("New show").isNotEmpty())
        assertTrue("what kind of movie", seen("Animation").isNotEmpty())
        assertTrue("the name of a poster without one", seen("Gabriel Iglesias").isNotEmpty())
        assertTrue("no bare Movie or Show", seen("Movie").isEmpty() && seen("Show").isEmpty())
        // Out to rent now, on its app that day: words, arrow, app, in that order.
        val rent = seen("Rent now").first()
        val arrow = compose.onAllNodesWithContentDescription("then on", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.first { it.center.y in rent.top..rent.bottom && it.left >= rent.left }
        val app = compose.onAllNodesWithTag("app", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.center.y in rent.top..rent.bottom && it.left > rent.left }.minBy { it.left }
        assertTrue("rent $rent, arrow $arrow, app $app", rent.right <= arrow.left && arrow.right <= app.left)
    }

    /** A movie opening in theaters says so, with a projector and no app, and can be left out. */
    @Test fun theaterMoviesSaySoAndCanBeLeftOut() {
        open(tall = true)
        fun marks() = compose.onAllNodesWithContentDescription("In theaters", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 }
        fun words() = compose.onAllNodesWithText("Theaters", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 }
        assertEquals(3, marks().size)
        assertEquals(3, words().size)
        val app = compose.onAllNodesWithTag("app", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        for (m in marks()) {
            val card = boxes("caption").first { it.contains(m.center) }
            assertTrue("no app on it", app.none { card.contains(it.center) })
        }
        compose.onAllNodesWithContentDescription("Theaters: theaters").onFirst().performClick()
        compose.waitForIdle()
        shot("soon-theaters-choices")
        compose.onAllNodesWithText("Include theaters").onFirst().performClick()
        compose.waitForIdle()
        assertTrue("gone from the page", marks().isEmpty() && boxes("soon:${day(30)}").isEmpty())
        assertTrue("and from the sentence", compose.onAllNodesWithContentDescription("Theaters: theaters").fetchSemanticsNodes().isEmpty())
        assertTrue("the rest stays", boxes("soon:${day(22)}").isNotEmpty())
    }

    @Test fun nothingCoversThePosters() {
        open()
        val art = boxes("art")
        assertTrue("posters are there", art.size >= 4)
        for (what in listOf("In My List", "Netflix", "HBO Max", "Prime Video")) for (n in compose.onAllNodesWithContentDescription(what, useUnmergedTree = true).fetchSemanticsNodes())
            assertTrue("$what is on a poster", art.none { it.overlaps(n.boundsInRoot) })
        assertTrue("the check still shows", compose.onAllNodesWithContentDescription("In My List", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun itStillLooksRightFurtherDown() {
        open()
        for (i in 1..4) {
            compose.onRoot().performTouchInput { down(Offset(width / 2f, height * 0.8f)); repeat(12) { moveBy(Offset(0f, -height * 0.05f), 16) }; repeat(8) { advanceEventTime(30); move() }; up() }
            compose.waitForIdle()
            shot("soon-down-$i")
        }
        assertTrue("reached the last title", boxes("soon:${day(66)}").isNotEmpty())
    }

    @Test fun moviesAloneKeepTheirDates() {
        open()
        compose.onAllNodesWithContentDescription("Titles: Shows & movies").onFirst().performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Movies").onFirst().performClick()
        compose.waitForIdle()
        shot("soon-movies")
        assertTrue(boxes("soon:${day(2)}").isNotEmpty() && boxes("soon:${day(1)}").isEmpty())
    }

    @Test @Config(qualifiers = "w360dp-h3600dp-xhdpi") fun nothingCutAtNormalText() = nothingCut(1f)
    @Test @Config(qualifiers = "w360dp-h3600dp-xhdpi") fun nothingCutAtLargerText() = nothingCut(1.3f)
    @Test @Config(qualifiers = "w360dp-h3600dp-xhdpi") fun nothingCutAtTheLargestText() = nothingCut(2f)

    private fun nothingCut(scale: Float) {
        open(scale)
        shot("soon-text-$scale")
        assertEquals("", compose.cutText("soon@$scale").joinToString("\n"))
        // Every caption's marks stay inside its own column.
        val captions = boxes("caption")
        val checks = compose.onAllNodesWithContentDescription("In My List", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 } // not Discover's, off the screen
        assertTrue("checks are there at $scale", checks.isNotEmpty())
        checks.forEach { c -> assertTrue("a check is outside its caption at $scale: $c", captions.any { it.left <= c.left && it.right >= c.right && it.top <= c.top && it.bottom >= c.bottom }) }
    }

    @Test fun datesReadLikeYouWouldSayThem() {
        val wed = LocalDate.of(2026, 12, 23)
        assertEquals(listOf("Today", "Tomorrow", "Fri 25", "Tue 5", "Jan 6"), listOf(0L, 1, 2, 13, 14).map { soonDay(wed.plusDays(it), wed) })
        assertEquals("Thu 24", soonDayShort(wed.plusDays(1), wed))
    }

    @Test fun neighborsOnTheSameDateShareALine() {
        fun hit(id: String, d: Int) = SearchHit(Show(id = id, title = id, showType = "movie"), emptyList(), "2027-01-%02d".format(d))
        assertEquals(listOf(listOf("a"), listOf("b", "c")), soonDays(listOf(hit("a", 7), hit("b", 14), hit("c", 14))).map { d -> d.map { it.show.id } })
    }

    @Test fun theLightReachesEveryRow() {
        // Eight rows 250 tall in a page 600 tall, scrolled from end to end.
        val rows = 8; val h = 250f; val view = 600f; val most = rows * h - view
        val best = FloatArray(rows)
        var s = 0f
        while (s <= most) {
            val lit = (0 until rows).map { soonLit(it * h - s, h, view, s, most - s, 260f) }
            assertTrue("something is always lit at $s: $lit", lit.max() > 0.6f)
            lit.forEachIndexed { i, k -> best[i] = maxOf(best[i], k) }
            s += 10f
        }
        assertTrue("every row gets its turn: ${best.toList()}", best.all { it > 0.95f })
        assertEquals("the first row at the top", 1f, soonLit(0f, h, view, 0f, most, 260f), 0.06f)
        assertEquals("a page that doesn't scroll is all lit", 1f, soonLit(250f, h, view, 0f, 0f, 260f), 0f)
    }

    /** Only with LIST_SHOTS=dir in the environment: pictures to look at. */
    private fun shot(name: String) {
        val dir = System.getenv("LIST_SHOTS") ?: return
        val v = compose.activity.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        repeat(8) {
            repeat(12) { Thread.sleep(12); shadowOf(Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(48) }
            compose.waitForIdle()
            compose.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        }
        java.io.File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}

private fun day(n: Long) = LocalDate.now().plusDays(n)

/** Posters to look at: LIST_ART is a folder of them; without it, none load. */
private fun art(key: String) = System.getenv("LIST_ART")?.let { ImageSet(VerticalImage(w360 = "file://$it/$key.jpg")) }

/** Coming soon with one, two and four titles on a date, saved ones, and one that's also out to rent. */
class SoonApp : TvRemoteApp() {
    private fun on(id: String) = Services.byApiId(id)!!.let { WatchOption(it.apiId, it.displayName, it, "https://example.com/$id", "subscription", null, true) }

    override fun onCreate() {
        getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit().putBoolean("setup_done", true).putBoolean("battery_asked", true).commit()
        val shows = mutableListOf<SearchHit>()
        val movies = mutableListOf<SearchHit>()
        val saved = mutableListOf<String>()
        fun add(k: String, title: String, inDays: Long, apps: String, season: Int?, movie: Boolean = false, theaters: Boolean = false, save: Boolean = false, kind: String? = null) {
            val id = (if (movie) "movie/" else "tv/") + k
            (if (movie) movies else shows) += SearchHit(Show(id = id, title = title, showType = if (movie) "movie" else "series", imageSet = art(k) ?: ImageSet(VerticalImage(w360 = "file:///none/$k.jpg")), kind = kind), apps.split(" ").filter { it.isNotEmpty() }.map(::on), day(inDays).toString(), season, theaters = theaters)
            if (save) saved += """{"id":"$id","title":"$title","isSeries":${!movie},"numbering":1,"addedAt":${1765000000000L - saved.size}}"""
        }
        add("emily", "Emily in Paris", 1, "netflix", 6)
        add("harry", "Harry Potter", 2, "hbo", null, save = true)
        add("oppen", "Oppenheimer", 2, "peacock", null, movie = true, save = true, kind = "History")
        add("fluffy", "Gabriel Iglesias: Lone Star Fluffy", 3, "netflix", null, movie = true, kind = "Comedy")
        add("manager", "The Night Manager", 4, "prime", 3)
        add("jum", "Jumanji: Open World", 5, "", null, movie = true, theaters = true, kind = "Adventure")
        add("percy", "Percy Jackson", 7, "disney", 3)
        add("landman", "Landman", 12, "paramount", 12, save = true)
        add("pitt", "The Pitt", 15, "hbo", 3, save = true)
        add("body3", "3 Body Problem", 22, "netflix", 2)
        add("traitors", "The Traitors", 22, "peacock hbo netflix", 5)
        add("kingstown", "Mayor of Kingstown", 22, "paramount", 5)
        add("ahsoka", "Ahsoka", 22, "disney", 2)
        add("neuro", "Neuromancer", 28, "apple", null)
        add("ginny", "Ginny & Georgia", 29, "netflix", 4)
        add("paradise", "Paradise", 29, "disney", 3)
        add("beek", "The Beekeeper 2", 30, "", null, movie = true, theaters = true, save = true, kind = "Action")
        add("bone", "Children of Blood and Bone", 30, "", null, movie = true, theaters = true, kind = "Fantasy")
        add("shrinking", "Shrinking", 35, "apple", 4)
        add("interstellar", "Interstellar", 40, "paramount hbo", null, movie = true, kind = "Sci-Fi")
        add("severance", "Severance", 51, "apple", 3, save = true)
        add("silo", "Silo", 58, "apple", 4)
        add("boys", "The Boys", 63, "prime", 6)
        add("insideout", "Inside Out 2", 66, "disney", null, movie = true, kind = "Animation")
        getSharedPreferences("library", Context.MODE_PRIVATE).edit().putString("items", saved.joinToString(",", "[", "]")).commit()
        java.io.File(cacheDir, "card-facts.json").writeText("""{"movie/fluffy":{"bare":["fluffy.jpg"],"at":${System.currentTimeMillis()}}}""")
        super.onCreate()
        hub.pretendSoon(shows, movies, toRentToo = setOf("movie/oppen", "movie/interstellar"),
            // Discover stays ready beside Coming soon, just off the screen, and has a saved title too.
            trending = shows.filter { it.show.id == "tv/pitt" }.map { it.copy(releaseDate = null, season = null) })
    }
}
