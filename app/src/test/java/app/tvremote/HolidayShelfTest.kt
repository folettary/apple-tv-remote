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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
import app.tvremote.core.search.EpisodeAt
import app.tvremote.core.search.Holiday
import app.tvremote.core.search.ImageSet
import app.tvremote.core.search.SearchHit
import app.tvremote.core.search.Services
import app.tvremote.core.search.Show
import app.tvremote.core.search.VerticalImage
import app.tvremote.core.search.WatchOption
import app.tvremote.ui.FilterPicks
import app.tvremote.ui.HouseClock
import app.tvremote.ui.Palette
import app.tvremote.ui.TitleRef
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.WatchScreen
import app.tvremote.ui.holidayWhen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import coil.imageLoader
import coil.request.ImageRequest
import java.time.LocalDate
import java.time.ZoneId

/** Holidays on Discover: the shelf in the days around one, and Season in the filter line all year. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xhdpi", application = HolidayApp::class)
class HolidayShelfTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()
    private var opened: TitleRef? = null

    private fun open(day: String, scale: Float = 1f) {
        assumeTrue(app.hub.hasFreeSearch)
        // Pictures are of posters that are in: a drawing made here keeps a fading one as it first was.
        if (System.getenv("LIST_SHOTS") != null) System.getenv("LIST_ART")?.let { dir ->
            val loading = java.io.File(dir).listFiles().orEmpty().filter { it.extension == "jpg" }.map { app.imageLoader.enqueue(ImageRequest.Builder(app).data("file://$it").allowHardware(false).build()).job }
            repeat(500) { if (loading.any { it.isActive }) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle() } }
        }
        HouseClock.now = { LocalDate.parse(day).atTime(13, 0).atZone(ZoneId.systemDefault()) }
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                TvRemoteTheme { Box(Modifier.background(Palette.Background)) { WatchScreen(app.hub) { opened = it } } }
            }
        }
        compose.waitForIdle()
    }

    private fun boxes(tag: String): List<Rect> = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 && it.height > 0 }
    private fun says(what: String) = compose.onAllNodesWithContentDescription(what).fetchSemanticsNodes().isNotEmpty()
    private fun reads(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun tap(what: String) { compose.onAllNodesWithContentDescription(what).onFirst().performClick(); compose.waitForIdle() }
    private fun shelf() = boxes("holiday-shelf").singleOrNull()

    @Test fun nearTheDayItHangsAboveEverythingElse() {
        open("2026-12-24")
        val shelf = shelf()!!
        assertTrue("its name and how soon it is", reads("Christmas") && reads("tomorrow"))
        assertTrue("above the page's own posters", boxes("section:grid").all { it.top >= shelf.bottom })
        assertTrue("a show here for one episode says which", reads("S2 E10"))
        assertTrue(says("Sort: Trending") && !says("Season: Christmas"))
    }

    @Test fun onAnOrdinaryDayThereIsNone() {
        open("2026-09-15")
        assertNull(shelf())
        assertTrue(boxes("art").isNotEmpty())
    }

    @Test fun seeAllPicksTheSeasonAndResetGoesBack() {
        open("2026-12-24")
        tap("See all Christmas titles")
        assertTrue("it's in the sentence", says("Season: Christmas") && says("Titles: shows & movies") && says("Reset filters"))
        assertNull("the shelf would only say it again", shelf())
        assertTrue("the grid is Christmas now", reads("S2 E10"))
        shot("see-all")
        tap("Reset filters")
        assertTrue(!says("Season: Christmas") && shelf() != null)
    }

    @Test fun seasonIsInTheFilterAllYear() {
        open("2026-09-15")
        tap("Titles: shows & movies")
        shot("tray")
        for (h in Holiday.entries) assertTrue(h.label, reads(h.label))
        fun left(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().first().boundsInRoot.let { it.top * 10_000 + it.left }
        assertTrue("the next one round comes first", left("Halloween") < left("Thanksgiving") && left("Thanksgiving") < left("Christmas"))
        compose.onAllNodesWithText("Halloween").onFirst().performClick(); compose.waitForIdle()
        assertTrue(says("Season: Halloween") && reads("S6 E6"))
        shot("halloween-picked")
        // A second tap takes it off.
        compose.onAllNodesWithText("Halloween").fetchSemanticsNodes().let { n -> compose.onAllNodesWithText("Halloween")[n.indexOfFirst { it.config.getOrNull(SemanticsProperties.Selected) == true }].performClick() }
        compose.waitForIdle()
        assertFalse(says("Season: Halloween"))
    }

    @Test fun theHolidaysAreOneRowWithThePickedOneInView() {
        open("2026-09-15")
        tap("Titles: shows & movies")
        fun chip(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().first()
        val wide = compose.onRoot().fetchSemanticsNode().size.width
        assertEquals("one row", 1, Holiday.entries.map { chip(it.label).positionInRoot.y }.distinct().size)
        // Slide it along: it moves, and the page and the choices stay.
        val row = boxes("season-row").single()
        repeat(3) { compose.onRoot().performTouchInput { down(row.center + Offset(200f, 0f)); repeat(12) { moveBy(Offset(-40f, 0f), 16) }; up() }; compose.waitForIdle() }
        assertTrue("still choosing on Discover", says("Sort: Trending") && boxes("filter-choices").isNotEmpty())
        fun lastInView() = Holiday.inOrder(LocalDate.parse("2026-09-15")).last().let { chip(it.label) }.let { it.positionInRoot.x >= 0 && it.positionInRoot.x + it.size.width <= wide }
        assertTrue(lastInView())
        val last = Holiday.inOrder(LocalDate.parse("2026-09-15")).last().label
        compose.onAllNodesWithText(last).onFirst().performClick(); compose.waitForIdle()
        compose.onAllNodesWithText("Movies").onFirst().performClick(); compose.waitForIdle()
        assertTrue(reads("See $last movies"))
        compose.onAllNodesWithTag("see-filtered").onFirst().performClick(); compose.waitForIdle()
        assertTrue(boxes("filter-choices").isEmpty() && says("Season: $last"))
        tap("Titles: movies")
        assertTrue("opened again, the picked one is in view", lastInView())
        shot("row-picked")
    }

    @Test fun withNothingToSeeTheButtonStartsOver() {
        open("2026-12-24")
        app.hub.pretendHoliday(Holiday.NEW_YEAR, emptyList(), type = "movie")
        tap("Titles: shows & movies")
        compose.onAllNodesWithText(Holiday.NEW_YEAR.label).onFirst().performClick(); compose.waitForIdle()
        compose.onAllNodesWithText("Movies").onFirst().performClick(); compose.waitForIdle()
        compose.waitUntil(10_000) { shadowOf(Looper.getMainLooper()).idle(); reads("Nothing matches. Start over") }
        assertTrue(reads("Nothing here on your apps right now"))
        shot("see-nothing")
        compose.onAllNodesWithTag("see-filtered").onFirst().performClick(); compose.waitForIdle()
        assertTrue("everything is back, and you're still choosing", says("Titles: shows & movies") && !says("Season: ${Holiday.NEW_YEAR.label}") && boxes("filter-choices").isNotEmpty() && reads("See shows & movies"))
    }

    @Test fun christmasMoviesPickedAndStillOpen() {
        open("2026-12-24")
        tap("See all Christmas titles"); tap("Titles: shows & movies")
        compose.onAllNodesWithText("Movies").onFirst().performClick(); compose.waitForIdle()
        shot("christmas-movies-open")
        assertTrue(reads("See Christmas movies"))
        val tray = boxes("filter-choices").single(); val see = boxes("see-filtered").single()
        assertTrue("a whole row of posters shows between the choices and the button", boxes("art").count { it.top >= tray.bottom && it.bottom <= see.top } >= 3)
        compose.onAllNodesWithTag("see-filtered").onFirst().performClick(); compose.waitForIdle()
        shot("christmas-movies-closed")
    }

    @Test fun anEpisodesPosterOpensOnThatEpisode() {
        open("2026-12-24")
        compose.onAllNodesWithText("S2 E10").onFirst().performClick()
        compose.waitForIdle()
        assertEquals("tv/office", opened?.id)
        assertEquals(EpisodeAt(2, 10), opened?.episode)
        assertEquals("Christmas episode", opened?.episodeWhy)
    }

    @Test fun swipingTheShelfMovesItAndNotThePage() {
        open("2026-12-24")
        val row = boxes("strip:holiday").single()
        fun posters() = boxes("art").filter { it.center.y in row.top..row.bottom }.map { it.left }
        val before = posters()
        compose.onRoot().performTouchInput { down(row.center + Offset(100f, 0f)); repeat(12) { moveBy(Offset(-30f, 0f), 16) }; up() }
        compose.waitForIdle()
        assertTrue("the row moved", posters().none { it in before })
        assertTrue("still on Discover", says("Sort: Trending") && shelf() != null)
    }

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun nothingCutAtNormalText() = nothingCut(1f)
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun nothingCutAtTheLargestText() = nothingCut(2f)

    private fun nothingCut(scale: Float) {
        open("2026-11-20", scale)
        assertTrue(reads("Thanksgiving") && reads("in 6 days"))
        shot("text-$scale")
        assertEquals("", compose.cutText("shelf@$scale").joinToString("\n"))
        tap("See all Thanksgiving titles"); tap("Season: Thanksgiving")
        shot("text-tray-$scale")
        assertEquals("", compose.cutText("tray@$scale").joinToString("\n"))
        val wide = compose.onRoot().fetchSemanticsNode().size.width
        for (tag in listOf("filter-line", "filter-choices")) assertTrue("$tag is off the side", boxes(tag).all { it.left >= 0 && it.right <= wide })
    }

    @Test fun christmas() = look("2026-12-20", "christmas")
    @Test fun newYear() = look("2026-12-30", "newyear")
    @Test fun valentine() = look("2027-02-08", "valentine")
    @Test fun easter() = look("2027-03-22", "easter")
    @Test fun july4() = look("2027-06-28", "july4")
    @Test fun halloween() = look("2027-10-25", "halloween")
    @Test fun thanksgiving() = look("2026-11-20", "thanksgiving")

    /** Every hanging draws, the row's height and the posters' places are as they should be. */
    private fun look(day: String, name: String) {
        open(day)
        val shelf = shelf()!!
        val px = compose.density.density
        val row = boxes("art").filter { it.bottom <= shelf.bottom }.sortedBy { it.left }
        assertEquals("a poster is 92 wide", 92f * px, row.first().width, 8f)
        assertTrue("the row starts at the page's margin", row.first().left in 14f * px..26f * px)
        shot(name)
    }

    @Test fun theSentenceKeepsIt() {
        assertTrue(FilterPicks(season = Holiday.EASTER).changedOn(false) && !FilterPicks(season = Holiday.EASTER).changedOn(true))
        assertNull(FilterPicks(season = Holiday.EASTER).clearedOn(false).season)
        assertEquals("Coming soon's reset leaves it alone", Holiday.EASTER, FilterPicks(season = Holiday.EASTER).clearedOn(true).season)
        val scope = androidx.compose.runtime.saveable.SaverScope { true }
        for (p in listOf(FilterPicks(season = Holiday.JULY_4), FilterPicks(season = Holiday.CHRISTMAS, apps = listOf("hbo", "netflix"), theaters = false))) assertEquals(p, with(FilterPicks.Saver) { restore(scope.save(p)!!) })
        // Saved before there were seasons.
        assertEquals(FilterPicks(apps = listOf("hbo"), theaters = false), FilterPicks.Saver.restore(listOf("all", "all", "trending", null, false, false, "hbo", false)))
        assertEquals("today", holidayWhen(Holiday.CHRISTMAS, LocalDate.of(2026, 12, 25)))
        assertNull("the day after", holidayWhen(Holiday.CHRISTMAS, LocalDate.of(2026, 12, 26)))
    }

    /** Only with LIST_SHOTS=dir in the environment: pictures to look at. */
    private fun shot(name: String) {
        val dir = System.getenv("LIST_SHOTS") ?: return
        val v = compose.activity.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        repeat(9) { repeat(10) { Thread.sleep(8); shadowOf(Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(48) }; compose.waitForIdle() }
        compose.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        java.io.File(dir, "holiday-$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** Every holiday has a few titles, without asking anybody. LIST_ART: a folder of posters, to look at. */
class HolidayApp : TvRemoteApp() {
    override fun onCreate() {
        getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit().putBoolean("setup_done", true).putBoolean("battery_asked", true).commit()
        super.onCreate()
        val art = System.getenv("LIST_ART")
        fun hits(all: String) = all.trim().lines().map { line ->
            val (k, title, on, ep) = (line.trim() + "|||").split("|")
            val series = k.startsWith("*")
            val key = k.removePrefix("*")
            val svc = Services.byApiId(on)!!
            SearchHit(
                Show(id = (if (series) "tv/" else "movie/") + key, title = title, showType = if (series) "series" else "movie", imageSet = ImageSet(VerticalImage(w360 = "file://${art ?: "/none"}/$key.jpg")), kind = if (series) null else "Comedy"),
                listOf(WatchOption(svc.apiId, svc.displayName, svc, "https://example.com/$key", "subscription", null, true)),
                episode = ep.takeIf { it.isNotEmpty() }?.split("x")?.let { (s, n) -> EpisodeAt(s.toInt(), n.toInt()) },
            )
        }
        hub.pretendSoon(emptyList(), emptyList(), trending = hits("*severance|Severance|apple\n*landman|Landman|paramount\noppen|Oppenheimer|peacock\n*fallout|Fallout|prime\n*pitt|The Pitt|hbo\n*silo|Silo|apple\ndune|Dune|hbo\ninsideout|Inside Out 2|disney\n*tlou|The Last of Us|hbo"))
        for ((h, l) in Lists) { hub.pretendHoliday(h, hits(l)); hub.pretendHoliday(h, hits(l).filter { !it.show.isSeries }, type = "movie") }
    }

    private companion object {
        val Lists = mapOf(
            Holiday.CHRISTMAS to "homealone|Home Alone|disney\nelf|Elf|hbo\n*office|The Office|peacock|2x10\ngrinch|The Grinch|peacock\nredone|Red One|prime\n*tedl|Ted Lasso|apple|2x4\ndiehard|Die Hard|disney\npolar|The Polar Express|hbo\nwonderful|It's a Wonderful Life|prime",
            Holiday.NEW_YEAR to "harrysally|When Harry Met Sally|hbo\nnye|New Year's Eve|hbo\n*himym|How I Met Your Mother|disney|1x11\ntrading|Trading Places|paramount\n*friends|Friends|hbo|6x10\napartment|The Apartment|prime",
            Holiday.VALENTINE to "notebook|The Notebook|hbo\n*parks|Parks and Recreation|peacock|2x16\nlalaland|La La Land|netflix\ntenthings|10 Things I Hate About You|disney\n*office|The Office|peacock|2x16\nprettyw|Pretty Woman|disney",
            Holiday.EASTER to "hop|Hop|netflix\npeterr|Peter Rabbit|prime\nguardians|Rise of the Guardians|peacock\n*p_sp|South Park|paramount|11x5\neasterp|Easter Parade|hbo\ntencomm|The Ten Commandments|paramount",
            Holiday.JULY_4 to "indep|Independence Day|disney\nsandlot|The Sandlot|disney\ntopgun|Top Gun: Maverick|paramount\n*p_si|The Simpsons|disney|7x25\ntreasure|National Treasure|disney",
            Holiday.HALLOWEEN to "hocus|Hocus Pocus|disney\nhalloween|Halloween|peacock\n*wednesday|Wednesday|netflix\nbeetle|Beetlejuice|hbo\n*p_si|The Simpsons|disney|6x6\nghostb|Ghostbusters|netflix",
            Holiday.THANKSGIVING to "planes|Planes, Trains and Automobiles|paramount\n*friends|Friends|hbo|5x8\nfreebirds|Free Birds|netflix\n*gilmore|Gilmore Girls|netflix|3x9\naddams|Addams Family Values|paramount\n*b99|Brooklyn Nine-Nine|peacock|1x10",
        )
    }
}
