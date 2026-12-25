package app.tvremote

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
import app.tvremote.ui.FilterPicks
import app.tvremote.ui.Palette
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.WatchScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** The filter sentence over Discover and Coming soon: what it says, how its choices open, and every way out of them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xhdpi", application = SoonApp::class)
class FilterLineTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()
    private var opened: String? = null

    private fun open(scale: Float = 1f, soon: Boolean = true) {
        org.junit.Assume.assumeTrue(app.hub.hasFreeSearch)
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                TvRemoteTheme { Box(Modifier.background(Palette.Background)) { WatchScreen(app.hub) { opened = it.title } } }
            }
        }
        compose.waitForIdle()
        if (!soon) return
        compose.onAllNodesWithText("Coming soon").onFirst().performClick()
        compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); boxes(tomorrow).any { it.left >= 0 && it.right <= compose.onRoot().fetchSemanticsNode().size.width } }
        compose.waitForIdle()
    }

    private val tomorrow = "soon:${LocalDate.now().plusDays(1)}"
    private fun boxes(tag: String): List<Rect> = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 && it.height > 0 }
    private fun says(what: String) = compose.onAllNodesWithContentDescription(what).fetchSemanticsNodes().isNotEmpty()
    private fun tap(what: String) { compose.onAllNodesWithContentDescription(what).onFirst().performClick(); compose.waitForIdle() }
    private fun pick(text: String) { compose.onAllNodesWithText(text).onFirst().performClick(); compose.waitForIdle() }
    private fun reads(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun pressSee() { compose.onAllNodesWithTag("see-filtered").onFirst().performClick(); compose.waitForIdle() }
    private fun choices() = boxes("filter-choices").sumOf { it.height.toDouble() } > 0

    @Test fun pickingChangesTheSentenceAndThePostersInPlace() {
        open()
        assertTrue(says("Titles: Shows & movies") && says("Apps: my apps") && !says("Reset filters") && !choices())
        tap("Titles: Shows & movies")
        assertTrue("the choices open under the sentence", choices() && boxes("filter-choices").single().top >= boxes("filter-line").single().bottom - 1)
        shot("titles-open")
        pick("Movies")
        assertTrue("the sentence follows", says("Titles: Movies") && says("Reset filters"))
        assertTrue("shows are gone, movies stay, and the choices are still there", boxes(tomorrow).isEmpty() && choices())
        assertTrue("posters are in view below", boxes("art").any { it.top >= boxes("filter-choices").single().bottom - 1 })
        tap("Reset filters")
        assertTrue(says("Titles: Shows & movies") && !says("Reset filters") && boxes(tomorrow).isNotEmpty())
    }

    @Test fun aTapOnThePostersOnlyPutsTheChoicesAway() {
        open()
        tap("Apps: my apps")
        shot("apps-open")
        val poster = boxes("art").first { it.top > boxes("filter-choices").single().bottom }
        compose.onRoot().performTouchInput { down(poster.center); advanceEventTime(40); up() }
        compose.waitForIdle()
        assertFalse("still open", choices())
        assertEquals("it opened the title too", null, opened)
        val again = boxes("art").first()
        compose.onRoot().performTouchInput { down(again.center); advanceEventTime(40); up() }
        compose.waitForIdle()
        assertTrue("the next tap opens a title as usual", opened != null)
    }

    @Test fun theButtonSaysWhereItGoesAndGoesThere() {
        open()
        assertTrue("only while choosing", boxes("see-filtered").isEmpty())
        tap("Titles: Shows & movies")
        assertTrue(reads("See shows & movies"))
        pick("New seasons"); pick("Drama")
        assertTrue("it follows what you pick", reads("See new drama seasons"))
        val root = compose.onRoot().fetchSemanticsNode().size
        val see = boxes("see-filtered").single()
        assertTrue("at the foot of the page", see.top > root.height * 0.8f && see.bottom <= root.height)
        shot("see")
        pressSee()
        assertTrue("the choices are away, what you picked stays, and no title opened", !choices() && says("Titles: New drama seasons") && opened == null)
        assertTrue("the button went with them", boxes("see-filtered").isEmpty())
    }

    @Test fun aSwipeUpOnTheChoicesFoldsThem() {
        open()
        tap("Titles: Shows & movies")
        val px = compose.density.density
        val tray = boxes("filter-choices").single()
        // A small one, down and back: nothing happens.
        compose.onRoot().performTouchInput { down(tray.center); repeat(6) { moveBy(Offset(0f, 12f * px), 30) }; repeat(6) { advanceEventTime(30); move() }; up() }
        compose.waitForIdle()
        assertTrue("down leaves them open", choices())
        compose.onRoot().performTouchInput { down(tray.center); repeat(3) { moveBy(Offset(0f, -20f * px), 30) } }
        compose.waitForIdle()
        val before = boxes("filter-choices").single().height
        compose.onRoot().performTouchInput { moveBy(Offset(0f, -20f * px), 30) }
        compose.waitForIdle()
        assertEquals("they fold as far as the finger goes", 20f * px, before - boxes("filter-choices").single().height, 2f)
        compose.onRoot().performTouchInput { repeat(6) { advanceEventTime(30); move() }; up() }
        compose.waitForIdle()
        assertTrue("let go: they're away, with nothing picked", !choices() && says("Titles: Shows & movies"))
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun choicesTooTallToShowScrollBeforeTheyFold() {
        open(2f, soon = false)
        tap("Titles: shows & movies")
        val tray = boxes("filter-choices").single()
        fun swipe() { compose.onRoot().performTouchInput { down(tray.center); repeat(8) { moveBy(Offset(0f, -20f), 30) }; repeat(6) { advanceEventTime(30); move() }; up() }; compose.waitForIdle() }
        swipe()
        assertTrue("the first swipe only scrolls them", choices())
        repeat(20) { if (choices()) swipe() }
        assertFalse("from their end it folds them", choices())
    }

    @Test fun scrollingFoldsTheChoicesUnderTheFinger() {
        open()
        tap("Titles: Shows & movies")
        val px = compose.density.density
        val sentence = boxes("filter-line").single()
        fun posterTop() = boxes("section:grid").minOf { it.top }
        compose.onRoot().performTouchInput { down(Offset(center.x, height * 0.8f)); moveBy(Offset(0f, -30f * px)); moveBy(Offset(0f, -30f * px)) }
        compose.waitForIdle()
        repeat(6) {
            val before = posterTop(); val tall = boxes("filter-choices").single().height
            compose.onRoot().performTouchInput { moveBy(Offset(0f, -10f * px), 30) }
            compose.waitForIdle()
            assertEquals("the posters move with the finger", 10f * px, before - posterTop(), 2f)
            assertEquals("and the choices give up as much", 10f * px, tall - boxes("filter-choices").single().height, 2f)
        }
        assertEquals("the sentence stays put", sentence.top, boxes("filter-line").single().top, 1f)
        compose.onRoot().performTouchInput { repeat(6) { advanceEventTime(30); move() }; up() }
        compose.waitForIdle()
        assertFalse("let go: the rest folds away", choices())
        assertEquals("the sentence is still there", sentence.top, boxes("filter-line").single().top, 1f)
        tap("Titles: Shows & movies")
        assertTrue("and it opens again", choices())
    }

    @Test fun backAndTheSameWordAndAnotherPageCloseIt() {
        open()
        tap("Titles: Shows & movies"); tap("Titles: Shows & movies")
        assertFalse(choices())
        tap("Titles: Shows & movies")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse(choices())
        tap("Titles: Shows & movies"); tap("Apps: my apps")
        assertTrue("one word to the next stays open", choices() && compose.onAllNodesWithText("Netflix").fetchSemanticsNodes().isNotEmpty())
        pick("Discover")
        assertFalse(choices())
        assertTrue(says("Sort: Trending"))
    }

    @Test fun everythingOnIsNamed() {
        open()
        tap("Titles: Shows & movies"); pick("New seasons"); pick("Hide what's in My List")
        tap("Apps: my apps"); pick("Include rent or buy"); pick("Netflix"); pick("HBO Max")
        shot("everything-on")
        for (w in listOf("Titles: New seasons", "Apps: Netflix, HBO Max", "Rent or buy: or to buy", "My List: not saved", "Reset filters")) assertTrue(w, says(w))
        pick("Discover")
        // Apps come along; what's only Coming soon's doesn't.
        assertTrue(says("Titles: shows & movies") && says("Apps: Netflix, HBO Max") && !says("Rent or buy: or to buy"))
    }

    @Test fun discoverSorts() {
        open(soon = false)
        shot("discover")
        tap("Sort: Trending"); pick("Newest")
        shot("discover-sort")
        assertTrue(says("Sort: Newest"))
    }

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun nothingCutAtNormalText() = nothingCut(1f)
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun nothingCutAtLargerText() = nothingCut(1.3f)
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun nothingCutAtTheLargestText() = nothingCut(2f)

    private fun nothingCut(scale: Float) {
        open(scale, soon = false)
        val wide = compose.onRoot().fetchSemanticsNode().size.width
        for (w in listOf("Sort: Trending", "Titles: shows & movies", "Apps: my apps")) {
            tap(w)
            shot("text-$scale-${w.substringBefore(':')}")
            assertEquals("", compose.cutText("$w@$scale").joinToString("\n"))
            assertTrue("the choices run behind the button", boxes("filter-choices").single().bottom <= boxes("see-filtered").single().top)
            for (tag in listOf("filter-line", "filter-choices", "see-filtered")) assertTrue("$tag is off the side", boxes(tag).all { it.left >= 0 && it.right <= wide })
        }
    }

    @Test fun itReadsLikeASentence() {
        assertEquals("shows & movies", FilterPicks().titlesOn(false))
        assertEquals("crime shows", FilterPicks(type = "tv", genre = "Crime").titlesOn(false))
        assertEquals("sci-fi titles", FilterPicks(genre = "Sci-Fi").titlesOn(true))
        assertEquals("new drama seasons", FilterPicks(soonKind = "seasons", genre = "Drama").titlesOn(true))
        // There are no Horror shows to ask for: the genre waits until movies are back.
        val horror = FilterPicks(type = "tv", genre = "Horror")
        assertEquals("shows", horror.titlesOn(false)); assertEquals("horror titles", horror.titlesOn(true))
        // Discover has no rent or buy, so it can't be on there without a sign of it.
        // Theaters are in until you say so, and only where they fit: any app, and movies.
        assertTrue(FilterPicks().showsTheaters && FilterPicks(soonKind = "movie").showsTheaters)
        assertFalse(FilterPicks(theaters = false).showsTheaters || FilterPicks(apps = listOf("hbo")).showsTheaters || FilterPicks(soonKind = "seasons").showsTheaters)
        assertTrue(FilterPicks(theaters = false).changedOn(true) && !FilterPicks(theaters = false).changedOn(false))
        val scope = androidx.compose.runtime.saveable.SaverScope { true }
        for (p in listOf(FilterPicks(), FilterPicks(apps = listOf("hbo", "netflix"), theaters = false, hideSaved = true, genre = "Drama"))) assertEquals(p, with(FilterPicks.Saver) { restore(scope.save(p)!!) })
        // Saved before there was a word for theaters.
        assertEquals(FilterPicks(apps = listOf("hbo")), FilterPicks.Saver.restore(listOf("all", "all", "trending", null, false, false, "hbo")))
        assertFalse(FilterPicks(includePaid = true).changedOn(false)); assertTrue(FilterPicks(includePaid = true).changedOn(true))
        assertEquals(FilterPicks(type = "tv", sort = "new"), FilterPicks(type = "tv", sort = "new", soonKind = "movie", apps = listOf("hbo"), includePaid = true, hideSaved = true).clearedOn(true))
    }

    /** Only with LIST_SHOTS=dir in the environment: pictures to look at. */
    private fun shot(name: String) {
        val dir = System.getenv("LIST_SHOTS") ?: return
        val v = compose.activity.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        repeat(4) { repeat(10) { Thread.sleep(8); shadowOf(Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(48) }; compose.waitForIdle(); compose.runOnUiThread { v.draw(android.graphics.Canvas(b)) } }
        java.io.File(dir, "filter-$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
