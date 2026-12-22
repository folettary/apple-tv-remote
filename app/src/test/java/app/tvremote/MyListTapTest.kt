package app.tvremote

import android.content.Context
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import app.tvremote.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The whole path that crashed in build 170: start the app with a saved list and My List snapshots
 * written by older builds, go to My List, tap each title, go back. Live TMDB data, as on the phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h8000dp", application = SeededApp::class)
class MyListTapTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    private fun dump() = runCatching { println(compose.onRoot(useUnmergedTree = true).printToString(maxDepth = 40)) }

    private fun tapTitle(title: String, waitFor: String) {
        val card = (hasText(title, substring = true) or hasContentDescription(title, substring = true)) and hasClickAction()
        try {
            compose.reveal(card, 60_000)
            val i = compose.shownIndex(card)
            val nodes = compose.onAllNodes(card).fetchSemanticsNodes()
            println("TAP $title: ${nodes.size} matches, tapping one at ${nodes[i].boundsInRoot}")
            compose.onAllNodes(card)[i].performClick()
            val t0 = System.currentTimeMillis()
            compose.waitForIdle()
            println("TAP $title: idle after ${System.currentTimeMillis() - t0} ms; page open = ${compose.onAllNodes(hasContentDescription("Back")).fetchSemanticsNodes().size}")
            repeat(6) { i ->
                Thread.sleep(2_000)
                val t1 = System.currentTimeMillis()
                compose.waitForIdle()
                println("TAP $title: +${(i + 1) * 2}s idle took ${System.currentTimeMillis() - t1} ms; page open = ${compose.onAllNodes(hasContentDescription("Back")).fetchSemanticsNodes().size}; Season = ${compose.onAllNodesWithText("Season", substring = true).fetchSemanticsNodes().size}")
            }
            compose.waitUntil(60_000) { compose.onAllNodesWithText(waitFor, substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            // Stay on the page while it finishes loading (that's when the crash came).
            compose.mainClock.advanceTimeBy(5_000)
            compose.waitForIdle()
        } catch (e: Throwable) {
            dump(); throw e
        }
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test fun tapEveryTitleInMyList() {
        org.robolectric.shadows.ShadowLog.stream = System.out
        val myList = (hasContentDescription("My List") and hasClickAction())
        compose.waitUntil(30_000) { compose.onAllNodes(myList).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(myList)[0].performClick()
        compose.waitForIdle()
        tapTitle("Saturday Night Live", "Season")
        tapTitle("Abbott Elementary", "Season")
        tapTitle("Stranger Things", "Season")
        tapTitle("The Matrix", "Matrix")
        tapTitle("Dexter: Resurrection", "Season")
        // A pending crash report would mean something died in the background along the way.
        org.junit.Assert.assertNull(CrashLog.pending(compose.activity))
    }
}

/** The app as it is on a phone that has used older builds: saved list, prefs and snapshots on disk. */
class SeededApp : TvRemoteApp() {
    override fun onCreate() {
        seed(this)
        super.onCreate()
    }

    companion object {
        fun seed(c: Context) {
            c.getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit()
                .putBoolean("setup_done", true).putBoolean("battery_asked", true).commit()
            // Saved by builds 163 to 169: TMDB numbering, watched marks, one parked mark, no YouTube TV fields.
            val items = """[
              {"id":"tv/1667","title":"Saturday Night Live","isSeries":true,"year":1975,"watched":["S51E1","S51E2"],"numbering":1,"addedAt":1765000000000},
              {"id":"tv/125935","title":"Abbott Elementary","isSeries":true,"year":2021,"watched":["S1E1"],"numbering":1,"parked":{"S9E9":"Old title"},"addedAt":1765000000001},
              {"id":"tv/66732","title":"Stranger Things","isSeries":true,"year":2016,"aliases":["sa-123"],"watched":["S1E1","S1E2"],"numbering":1,"addedAt":1765000000002},
              {"id":"movie/603","title":"The Matrix","isSeries":false,"year":1999,"addedAt":1765000000003},
              {"id":"tv/259909","title":"Dexter: Resurrection","isSeries":true,"year":2025,"numbering":1,"addedAt":1765000000004}
            ]"""
            c.getSharedPreferences("library", Context.MODE_PRIVATE).edit().putString("items", items).commit()
            // My List snapshots as builds before 170 wrote them (no tvDate / tvChannel / streamDate / recordChannel).
            val dir = File(c.cacheDir, "mylist").apply { mkdirs() }
            File(dir, "tv_1667.json").writeText(
                """{"id":"tv/1667","series":{"show":{"id":"tv/1667","title":"Saturday Night Live","imdbId":null,"showType":"series"},
                "episodes":[{"season":51,"number":1,"title":"Old","airDate":"2025-10-04"},{"season":51,"number":9,"title":"Next","airDate":"2026-12-13"}],
                "tvStatus":"Returning Series"}}""",
            )
            File(dir, "movie_603.json").writeText("""{"id":"movie/603","movie":{"kind":"streaming","options":[]}}""")
        }
    }
}
