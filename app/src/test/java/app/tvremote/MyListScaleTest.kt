package app.tvremote

import android.content.Context
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.tvremote.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A full-size My List (about 35 shows, long-running ones included), opened from a fresh start like
 * after an app update: every show is checked at once while you tap a title. The title page must
 * still load promptly.
 *
 * The app is started by the test rule (as on a phone), with the list saved before it starts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h8000dp", application = BigListApp::class)
class MyListScaleTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    /**
     * Some My List sections are rows you swipe sideways, so a title can be off to the right (not
     * drawn yet). Swipe each scrollable row to it, retrying while the list is still loading.
     */
    /** The first match that's on screen (the pager keeps the Shows and Movies pages drawn off to the side). */
    private fun shownIndex(card: SemanticsMatcher): Int {
        val width = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
        return compose.onAllNodes(card).fetchSemanticsNodes().indexOfFirst {
            val b = it.boundsInRoot
            b.width > 0f && b.left >= 0f && b.right <= width
        }
    }

    private fun reveal(card: SemanticsMatcher) {
        fun found() = shownIndex(card) >= 0
        val end = System.currentTimeMillis() + 120_000
        while (!found()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Never found $card in My List")
            val scrollers = compose.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().size
            for (i in 0 until scrollers) {
                if (found()) break
                runCatching { compose.onAllNodes(hasScrollToNodeAction())[i].performScrollToNode(card) }
            }
            if (!found()) { Thread.sleep(1_000); compose.waitForIdle() }
        }
    }

    @Test fun bigListStillOpensTitlesPromptly() {
        org.robolectric.shadows.ShadowLog.stream = System.out
        val myList = hasText("My List") and hasClickAction()
        compose.waitUntil(30_000) { compose.onAllNodes(myList).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(myList)[0].performClick()
        for (title in listOf("Yellowjackets", "The Simpsons", "Futurama")) {
            val card = (hasText(title, substring = true) or hasContentDescription(title, substring = true)) and hasClickAction()
            reveal(card)
            compose.onAllNodes(card)[shownIndex(card)].performClick()
            val t0 = System.currentTimeMillis()
            compose.waitUntil(120_000) { compose.onAllNodesWithText("Season", substring = true).fetchSemanticsNodes().isNotEmpty() }
            val took = System.currentTimeMillis() - t0
            println("SCALE $title page loaded in $took ms")
            org.junit.Assert.assertTrue("$title took $took ms to load", took < 20_000)
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
        }
    }
}

/** About 35 saved shows (TMDB ids), set up before the app starts. */
class BigListApp : TvRemoteApp() {
    override fun onCreate() {
        getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit()
            .putBoolean("setup_done", true).putBoolean("battery_asked", true).commit()
        val shows = listOf(
            1667 to "Saturday Night Live", 125935 to "Abbott Elementary", 66732 to "Stranger Things", 615 to "Futurama",
            456 to "The Simpsons", 1434 to "Family Guy", 2190 to "South Park", 32726 to "Bob's Burgers",
            1416 to "Grey's Anatomy", 2224 to "The Daily Show", 95396 to "Severance", 100088 to "The Last of Us",
            136315 to "The Bear", 97546 to "Ted Lasso", 111803 to "The White Lotus", 76479 to "The Boys",
            108978 to "Reacher", 106379 to "Fallout", 83867 to "Andor", 95480 to "Slow Horses",
            107113 to "Only Murders in the Building", 105248 to "Hacks", 136311 to "Shrinking", 117488 to "Yellowjackets",
            44006 to "Chicago Fire", 75219 to "9-1-1", 2734 to "Law & Order: Special Victims Unit", 2912 to "Jeopardy!",
            59941 to "The Tonight Show Starring Jimmy Fallon", 61818 to "Late Night with Seth Meyers", 14658 to "Survivor",
            153312 to "Tulsa King", 157741 to "Landman", 259909 to "Dexter: Resurrection",
        )
        val items = shows.mapIndexed { i, (id, t) ->
            """{"id":"tv/$id","title":${org.json.JSONObject.quote(t)},"isSeries":true,"numbering":1,"addedAt":${1765000000000L + i}}"""
        }.joinToString(",", "[", "]")
        getSharedPreferences("library", Context.MODE_PRIVATE).edit().putString("items", items).commit()
        super.onCreate()
    }
}
