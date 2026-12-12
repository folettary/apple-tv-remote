package app.tvremote

import android.content.Context
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Show
import app.tvremote.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A full-size My List (about 40 shows, long-running ones included), opened from a fresh start like
 * after an app update: every show is checked at once while you tap a title. The title page must
 * still load promptly and the screen must keep answering.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h8000dp")
class MyListScaleTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val titles = listOf(
        "Phony", "Yellowjackets", "Dexter: Resurrection", "Futurama", "Saturday Night Live", "Abbott Elementary",
        "Stranger Things", "The Bear", "Severance", "The Last of Us", "Only Murders in the Building", "Ted Lasso",
        "The White Lotus", "Hacks", "Shrinking", "Slow Horses", "Andor", "The Boys", "Reacher", "Fallout",
        "Tracker", "Matlock", "Brilliant Minds", "Grey's Anatomy", "The Simpsons", "Family Guy", "South Park",
        "Bob's Burgers", "Survivor", "Jeopardy!", "The Tonight Show Starring Jimmy Fallon", "Late Night with Seth Meyers",
        "The Daily Show", "Law & Order: Special Victims Unit", "Chicago Fire", "9-1-1", "High Potential", "Landman",
        "Tulsa King", "Will Trent",
    )

    @Test fun bigListStillOpensTitlesPromptly() {
        org.robolectric.shadows.ShadowLog.stream = System.out
        val app = ApplicationProvider.getApplicationContext<TvRemoteApp>()
        app.getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit()
            .putBoolean("setup_done", true).putBoolean("battery_asked", true).commit()
        val ids = kotlinx.coroutines.runBlocking {
            titles.mapNotNull { t -> app.hub.tmdbSeriesIdByTitle(t, null)?.let { it to t } }
        }
        println("Saved ${ids.size} of ${titles.size} shows")
        ids.forEach { (id, t) -> app.hub.library.add(Show(id = id, title = t, imdbId = null, showType = "series")) }

        ActivityScenario.launch(MainActivity::class.java).use {
            val myList = hasText("My List") and hasClickAction()
            compose.waitUntil(30_000) { compose.onAllNodes(myList).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(myList)[0].performClick()
            for (title in listOf("Phony", "Yellowjackets", "The Simpsons")) {
                val card = (hasText(title, substring = true) or hasContentDescription(title, substring = true)) and hasClickAction()
                compose.waitUntil(120_000) { compose.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
                compose.onAllNodes(card)[0].performClick()
                val t0 = System.currentTimeMillis()
                compose.waitUntil(120_000) { compose.onAllNodesWithText("Season", substring = true).fetchSemanticsNodes().isNotEmpty() }
                val took = System.currentTimeMillis() - t0
                println("SCALE $title page loaded in $took ms")
                org.junit.Assert.assertTrue("$title took $took ms to load", took < 20_000)
                it.onActivity { a -> a.onBackPressedDispatcher.onBackPressed() }
                compose.waitForIdle()
            }
        }
    }
}
