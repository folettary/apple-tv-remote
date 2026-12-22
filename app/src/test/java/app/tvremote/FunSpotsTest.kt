package app.tvremote

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Show
import app.tvremote.devices.MOVIE_KEY
import app.tvremote.devices.SavedTitle
import app.tvremote.ui.BoxSet
import app.tvremote.ui.MoveInScene
import app.tvremote.ui.MovieTicket
import app.tvremote.ui.SeasonBox
import app.tvremote.ui.TearAt
import app.tvremote.ui.Tonight
import app.tvremote.ui.TonightLayer
import app.tvremote.ui.TonightPick
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.Typing
import app.tvremote.ui.VolumeGlass
import app.tvremote.ui.boxAt
import app.tvremote.ui.boxPose
import app.tvremote.ui.seatAt
import app.tvremote.ui.stopFor
import app.tvremote.ui.stubsOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/** The fun spots: what each one does to your list, your volume and what plays, however playful it looks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class FunSpotsTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val dp get() = compose.density.density

    @After fun down() { Tonight.close() }

    // ------------------------------------------------------------ the box set

    private fun shelf(count: Int, start: Int, list: LazyListState = LazyListState()): () -> Int {
        var season by mutableIntStateOf(start)
        compose.setContent {
            TvRemoteTheme {
                LazyColumn(Modifier.fillMaxSize(), list) {
                    item { BoxSet(List(count) { SeasonBox(it + 1, null, 10, 0) }, season, null, "A Show") { season = it } }
                    items(20) { Box(Modifier.fillMaxWidth().height(90.dp)) }
                }
            }
        }
        compose.waitForIdle()
        return { season }
    }

    @Test fun tapASpineOrSlideToTheNextSeason() {
        val season = shelf(5, 3)
        val s = compose.onNodeWithTag("shelf")
        s.performTouchInput { down(center + Offset(81.dp.toPx(), 0f)); up() }
        compose.waitForIdle()
        assertEquals("the spine beside it", 4, season())
        s.performTouchInput { down(center - Offset(110.dp.toPx(), 0f)); up() }
        compose.waitForIdle()
        assertEquals("two along the other way", 2, season())
        s.performTouchInput { down(center); up() }
        compose.waitForIdle()
        assertEquals("the one facing you stays", 2, season())
        s.performTouchInput { swipe(center, center - Offset(90.dp.toPx(), 0f), 900) }
        compose.waitForIdle()
        assertEquals("slid along one", 3, season())
    }

    @Test fun aLongShowIsAFewFlicksFromEndToEnd() {
        val season = shelf(51, 51)
        repeat(3) {
            compose.onNodeWithTag("shelf").performTouchInput { swipe(Offset(60.dp.toPx(), center.y), Offset(340.dp.toPx(), center.y), 140) }
            compose.waitForIdle()
        }
        assertEquals(1, season())
    }

    @Test fun thePageStillScrollsFromTheShelf() {
        val list = LazyListState()
        val season = shelf(5, 3, list)
        compose.onNodeWithTag("shelf").performTouchInput { swipe(center, center - Offset(4.dp.toPx(), 90.dp.toPx()), 300) }
        compose.waitForIdle()
        assertTrue("the page moved", list.firstVisibleItemScrollOffset > 0 || list.firstVisibleItemIndex > 0)
        assertEquals("the shelf didn't", 3, season())
    }

    @Test fun aScreenReaderCanSetTheSeason() {
        val season = shelf(8, 1)
        compose.onNodeWithTag("shelf").performSemanticsAction(SemanticsActions.SetProgress) { it(5f) }
        compose.waitForIdle()
        assertEquals(6, season())
    }

    @Test fun boxesNeverOverlapAtRest() {
        for (at in 0..9) for (i in 0..9) if (i != at) assertEquals("season $i with $at out", i, boxAt(boxPose((i - at).toFloat()).x, at, 10))
        assertEquals("Soon", SeasonBox(5, null, 0, 0).note)
        assertEquals("3 of 10 watched", SeasonBox(5, null, 10, 3).note)
        assertEquals("All 10 watched", SeasonBox(5, null, 10, 10).note)
        assertEquals("10 episodes out", SeasonBox(5, null, 10, null).note)
    }

    // ------------------------------------------------------------ the ticket

    private var seen by mutableStateOf(false)
    private var marks = 0
    private fun ticket(list: LazyListState = LazyListState()) {
        compose.setContent {
            TvRemoteTheme {
                LazyColumn(Modifier.fillMaxSize(), list) {
                    item { MovieTicket("Dune: Part Two", null, seen, null, emptyList()) { seen = it; marks++ } }
                    items(20) { Box(Modifier.fillMaxWidth().height(90.dp)) }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun pullTheStubOffThenTapToUndo() {
        ticket()
        val t = compose.onNodeWithTag("ticket")
        t.performTouchInput { down(Offset(width * 0.86f, centerY)); repeat(4) { moveBy(Offset(TearAt * 0.18f * dp, 0f)) }; up() }
        compose.waitForIdle()
        assertFalse("not far enough: it swings back", seen)
        t.performTouchInput { down(Offset(width * 0.86f, centerY)); repeat(6) { moveBy(Offset(TearAt * 0.25f * dp, 4f)) }; up() }
        compose.waitForIdle()
        assertTrue("torn", seen)
        assertEquals("once", 1, marks)
        t.performClick()
        compose.waitForIdle()
        assertFalse("put back", seen)
        t.performClick()
        compose.waitForIdle()
        assertTrue("a tap tears it too", seen)
        assertEquals(3, marks)
    }

    @Test fun scrollingOverTheTicketTearsNothing() {
        val list = LazyListState()
        ticket(list)
        compose.onNodeWithTag("ticket").performTouchInput { swipe(Offset(width * 0.86f, centerY), Offset(width * 0.88f, centerY - 100 * dp), 250) }
        compose.waitForIdle()
        assertEquals(0, marks)
        assertTrue(list.firstVisibleItemScrollOffset > 0 || list.firstVisibleItemIndex > 0)
    }

    @Test fun aTicketKeepsTheDayYouTore() {
        val lib = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub.library
        lib.add(Show(id = "movie/1", title = "Dune", imdbId = null, showType = "movie"))
        lib.setWatched("movie/1", listOf(MOVIE_KEY), true)
        val at = lib.byId("movie/1")!!.seenAt
        assertTrue(at != null && abs(System.currentTimeMillis() - at) < 60_000)
        lib.setWatched("movie/1", listOf(MOVIE_KEY), false)
        assertNull(lib.byId("movie/1")!!.seenAt)
        fun t(id: String, at: Long, series: Boolean = false) = SavedTitle(id, id, null, null, series, null, watched = setOf(MOVIE_KEY), seenAt = at)
        assertEquals(listOf("c", "a"), stubsOf(listOf(t("a", 1), t("b", 9), t("c", 5), t("show", 7, true)), except = "b").map { it.id })
    }

    // ------------------------------------------------------------ tonight

    @Test fun theWheelDealsATitleAndPlaysThatOne() {
        val played = mutableListOf<String>()
        compose.setContent { TvRemoteTheme { Box(Modifier.fillMaxSize()) { TonightLayer() } } }
        Tonight.open(List(3) { TonightPick("$it", "Title $it", "Movie", null, {}, { played += "Title $it" }) })
        compose.waitForIdle()
        compose.onNodeWithTag("tonight").performTouchInput { swipe(center, center + Offset(150 * dp, 0f), 120) }
        compose.waitForIdle()
        fun dealt() = (0..2).map { "Title $it" }.single { t -> runCatching { compose.onNodeWithText(t).assertExists() }.isSuccess }
        val first = dealt()
        compose.onNodeWithText("Spin again").performClick()
        compose.waitForIdle()
        val second = dealt()
        assertNotEquals("never the same twice running", first, second)
        assertTrue("nothing plays by itself", played.isEmpty())
        compose.onNodeWithText("Play").performClick()
        compose.waitForIdle()
        assertEquals(listOf(second), played)
        assertNull("the wheel is away", Tonight.wheel.value)
        compose.onNodeWithTag("tonight").assertDoesNotExist()
    }

    @Test fun everySpinStopsOnItsSeat() {
        for (seats in 8..12) for (seat in 0 until seats) for (way in listOf(-1, 1)) for (from in listOf(0f, 2.2f, -5f)) {
            val to = stopFor(seat, seats, from, way, 1.3f)
            assertEquals(seat, seatAt(to, seats))
            assertTrue("goes round, the way it was flicked", (to - from) * way > 8f)
        }
        Tonight.open(listOf(TonightPick("1", "Only", "", null, {}, {})))
        assertNull("one title is no choice", Tonight.wheel.value)
    }

    // ------------------------------------------------------------ volume, letters, the house

    @Test fun tapStepsAndHoldingSlides() {
        val steps = mutableListOf<Int>(); val levels = mutableListOf<Int>()
        var level by mutableIntStateOf(24)
        compose.setContent {
            TvRemoteTheme { Box(Modifier.fillMaxSize(), Alignment.BottomEnd) { VolumeGlass(level, 68.dp, 150.dp, { steps += it; level += it }) { levels += it; level = it } } }
        }
        val glass = compose.onNodeWithTag("volume-glass")
        glass.performTouchInput { down(Offset(centerX, height * 0.2f)); up() }
        glass.performTouchInput { down(Offset(centerX, height * 0.8f)); up() }
        compose.waitForIdle()
        assertEquals(listOf(1, -1), steps)
        assertTrue(levels.isEmpty())
        glass.performTouchInput { down(Offset(centerX, height * 0.2f)); advanceEventTime(500) }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertTrue("taking hold doesn't jump: $levels", levels.isEmpty())
        glass.performTouchInput { repeat(10) { moveBy(Offset(0f, -6.4f * dp)) } }
        compose.waitForIdle()
        assertEquals("one step, then 64dp of 320 is a fifth of the glass", 45, level)
        glass.performTouchInput { moveBy(Offset(0f, -600f * dp)); up() }
        compose.waitForIdle()
        assertEquals("never past the top", 100, level)
        assertEquals("holding doesn't also repeat the button", 3, steps.size)
    }

    @Test fun lettersKeepUpWithTypingAndDeleting() {
        lateinit var typing: Typing
        compose.setContent { val scope = rememberCoroutineScope(); typing = remember { Typing(scope, true) } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        typing.type("the bear")
        assertEquals(listOf(0, 1, 2, 4, 5, 6, 7), typing.flying.map { it.at })
        typing.type("the b")
        assertEquals("deleted ones are gone from the air", listOf(0, 1, 2, 4), typing.flying.map { it.at })
        typing.type("a very long title pasted in one go")
        assertTrue(typing.flying.size <= 14)
        compose.mainClock.advanceTimeBy(1_500)
        assertTrue("all landed", typing.flying.isEmpty())
        assertEquals("a very long title pasted in one go", typing.text)
    }

    @Test fun anyHouseCanBeMovedInto() {
        val names = listOf("Living Room", "Bedroom", "Office", "Upstairs", "Kitchen", "Garage", "Guest Room", "Den", "Loft")
        var n by mutableIntStateOf(1)
        compose.setContent { TvRemoteTheme { key(n) { val rooms = names.take(n).map { it to it }; MoveInScene(rooms, rooms.last().first, fresh = true, news = true) } } }
        for (i in 1..names.size) { n = i; compose.waitForIdle(); compose.onNodeWithTag("move-in").assertExists() }
    }
}
