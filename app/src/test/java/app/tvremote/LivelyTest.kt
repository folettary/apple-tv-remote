package app.tvremote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import app.tvremote.ui.AppChip
import app.tvremote.ui.GlideRow
import app.tvremote.ui.GrowPages
import app.tvremote.ui.Leaving
import app.tvremote.ui.LocalLeaving
import app.tvremote.ui.Popping
import app.tvremote.ui.Shuffle
import app.tvremote.ui.TvRemoteTheme
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The shared moves of the "nothing pops" pass: an answered sheet stays until it has slid away and
 * then really goes, a page opened over another comes back to the same scroll place, chips keep
 * working inside a gliding row, and a list that only grew isn't treated as reshuffled.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class LivelyTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private fun shows(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun anAnsweredSheetLeavesThenIsGone() {
        var open by mutableStateOf<String?>("Which room?")
        compose.setContent {
            Leaving(open) { text ->
                val exit = LocalLeaving.current!!
                LaunchedEffect(exit) { if (exit.leaving) { delay(200); exit.done() } }
                Text(text)
            }
        }
        compose.waitForIdle()
        assertTrue(shows("Which room?"))
        compose.mainClock.autoAdvance = false
        open = null
        compose.waitForIdle() // the change reaches the screen on the next frame; the clock below plays it
        compose.mainClock.advanceTimeBy(100)
        assertTrue("still there while it slides away", shows("Which room?"))
        compose.mainClock.advanceTimeBy(400)
        assertTrue("gone once it has", !shows("Which room?"))
        // Opened again with something else: the new one, not the old.
        open = "Which app?"
        compose.waitForIdle() // the change reaches the screen on the next frame; the clock below plays it
        compose.mainClock.advanceTimeBy(100)
        assertTrue(shows("Which app?") && !shows("Which room?"))
    }

    @Test fun backReturnsToTheSameScrollPlace() {
        var page by mutableStateOf("main")
        compose.setContent {
            TvRemoteTheme {
                GrowPages(page, depth = { if (it == "main") 0 else 1 }) { p ->
                    if (p == "main") LazyColumn(Modifier.fillMaxSize().testTag("list")) {
                        items(60) { i -> Text("Row $i", Modifier.height(60.dp).clickable { page = "row $i" }) }
                    } else Text("Page of $p")
                }
            }
        }
        compose.onNodeWithTag("list").performScrollToIndex(40)
        compose.onNodeWithText("Row 41").performClick()
        compose.waitForIdle()
        assertTrue(shows("Page of row 41"))
        assertTrue("the list is gone while its page is open", !shows("Row 41"))
        page = "main"
        compose.waitForIdle()
        assertTrue("back where it was", shows("Row 41"))
        assertTrue(!shows("Row 0"))
    }

    @Test fun chipsWorkInAGlidingRow() {
        var picked by mutableStateOf("All")
        compose.setContent { TvRemoteTheme { GlideRow { listOf("All", "Shows", "Movies").forEach { c -> AppChip(c, picked == c) { picked = c } } } } }
        compose.onNodeWithText("Movies").performClick()
        compose.waitForIdle()
        assertEquals("Movies", picked)
        compose.onNodeWithText("All").performClick()
        compose.waitForIdle()
        assertEquals("All", picked)
    }

    @Test fun aRemovedChipShrinksAwayAndIsGone() {
        var on by mutableStateOf(listOf("Netflix", "Comedy"))
        compose.setContent { androidx.compose.foundation.layout.Row { Popping(on) { Text(it) } } }
        compose.waitForIdle()
        on = listOf("Comedy")
        compose.waitForIdle()
        assertTrue(!shows("Netflix") && shows("Comedy"))
        on = listOf("Comedy", "Netflix")
        compose.waitForIdle()
        assertTrue(shows("Netflix"))
    }

    @Test fun moreAtTheEndIsNotAReshuffle() {
        val s = Shuffle()
        s.listChanged(null)
        s.listChanged(listOf("a", "b"))
        val first = s.stage
        s.listChanged(listOf("a", "b", "c"))
        assertEquals("loading more fades in the usual way", first + 1, s.stage)
        s.listChanged(listOf("c", "a"))
        assertEquals("a filter has its own motion", first + 1, s.stage)
    }

    @Test fun reshuffledTilesEndUpInPlace() {
        val s = Shuffle()
        var ids by mutableStateOf(listOf("a", "b", "c"))
        compose.setContent {
            s.listChanged(ids)
            Column { ids.forEachIndexed { i, id -> androidx.compose.runtime.key(id) { Box(Modifier.offset(x = 10.dp).testTag(id).then(s.tile(id, i)).size(50.dp)) } } }
        }
        compose.waitForIdle()
        ids = listOf("c", "d")
        compose.waitForIdle()
        fun top(id: String) = compose.onNodeWithTag(id).fetchSemanticsNode().boundsInRoot.top / compose.density.density
        assertEquals(0f, top("c"), 0.5f)
        assertEquals(50f, top("d"), 0.5f)
        assertEquals(0, compose.onAllNodesWithTag("a").fetchSemanticsNodes().size)
    }
}
