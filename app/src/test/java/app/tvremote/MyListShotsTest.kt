package app.tvremote

import android.content.Context
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import app.tvremote.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Audit only (not for merge): pictures of My List with live TMDB, for the Dec 21 UX deep dive. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = MyListShotsApp::class)
class MyListShotsTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val app get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<TvRemoteApp>()

    private fun settle(ms: Long) {
        repeat((ms / 500).toInt()) { Thread.sleep(500); compose.mainClock.advanceTimeBy(500); compose.waitForIdle() }
    }

    private fun shot(tag: String) = runCatching {
        val view = compose.activity.window.decorView.rootView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        val out = java.io.ByteArrayOutputStream()
        val small = if (bmp.height > 3000) android.graphics.Bitmap.createScaledBitmap(bmp, bmp.width / 2, bmp.height / 2, true) else bmp
        small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
        println("IMG $tag ${android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)}")
    }.onFailure { println("SHOT $tag failed $it") }

    private fun openMyList() {
        org.robolectric.shadows.ShadowLog.stream = System.out
        val myList = hasText("My List") and hasClickAction()
        compose.waitUntil(30_000) { compose.onAllNodes(myList).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(myList)[0].performClick()
        settle(2_000)
        // Wait for every show's data, then set watched marks like a real list (behind, caught up, ended).
        val lib = app.hub.library
        val end = System.currentTimeMillis() + 150_000
        while (System.currentTimeMillis() < end && MyListShotsApp.marks.keys.any { lib.cached(it) == null }) settle(2_000)
        println("MISSING " + MyListShotsApp.marks.keys.filter { lib.cached(it) == null })
        for ((id, behind) in MyListShotsApp.marks) {
            val eps = lib.cached(id)?.episodes?.filter { it.aired } ?: continue
            val keys = if (behind < 0) eps.filter { it.season == 1 }.take(-behind).map { it.key } else eps.dropLast(behind).map { it.key }
            compose.runOnUiThread { lib.setWatched(id, keys, true) }
            println("MARK $id behind=$behind marked=${keys.size} of ${eps.size}")
        }
        settle(12_000)
    }

    @Test @Config(qualifiers = "w411dp-h860dp-xhdpi") fun phone() {
        openMyList()
        shot("01-all-top")
        runCatching { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("See all Start watching"))[0].performClick() }.onFailure { println("SHOT seeall click failed $it") }
        settle(3_000)
        shot("01b-see-all-start")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle(2_000)
        repeat(5) { i ->
            compose.onRoot().performTouchInput { swipeUp(startY = bottom * 0.8f, endY = bottom * 0.25f) }
            settle(2_500)
            shot("0${i + 2}-all-scroll$i")
        }
        // See all on Start watching.
        runCatching { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("See all Start watching"))[0].performClick() }
        settle(3_000)
        shot("08-see-all-start")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle(2_000)
        shot("09-after-back")
        runCatching { compose.onAllNodesWithText("Shows", useUnmergedTree = true)[0].performClick() }
        settle(3_000)
        shot("10-shows-top")
        runCatching { compose.onAllNodesWithText("Movies", useUnmergedTree = true)[0].performClick() }
        settle(3_000)
        shot("11-movies-top")
    }

    @Test @Config(qualifiers = "w411dp-h3400dp-xhdpi") fun tall() {
        openMyList()
        shot("20-all-tall")
        runCatching { compose.onAllNodesWithText("Movies", useUnmergedTree = true)[0].performClick() }
        settle(3_000)
        shot("21-movies-tall")
        runCatching { compose.onAllNodesWithText("Shows", useUnmergedTree = true)[0].performClick() }
        settle(3_000)
        shot("22-shows-tall")
    }
}

/** A realistic list: shows you're behind on, caught up on, haven't started, ended; movies in every state. */
class MyListShotsApp : TvRemoteApp() {
    companion object {
        /** Show id to episodes left unwatched (0 = caught up; negative = only the first N of season 1 watched). */
        val marks = mapOf(
            "tv/125935" to 0, "tv/1667" to 0, "tv/2224" to 0, "tv/2734" to 0, "tv/14658" to 0, "tv/59941" to 0,
            "tv/107113" to 3, "tv/95396" to 6, "tv/136315" to 10, "tv/615" to 2, "tv/95480" to 4, "tv/157741" to 5,
            "tv/250307" to 7, "tv/105248" to -3,
            "tv/67070" to 0, "tv/1396" to 0, "tv/97546" to 0,
        )
    }
    override fun onCreate() {
        getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit()
            .putBoolean("setup_done", true).putBoolean("battery_asked", true).commit()
        val shows = listOf(
            125935 to "Abbott Elementary", 1667 to "Saturday Night Live", 2224 to "The Daily Show", 2734 to "Law & Order: Special Victims Unit",
            14658 to "Survivor", 59941 to "The Tonight Show Starring Jimmy Fallon",
            107113 to "Only Murders in the Building", 95396 to "Severance", 136315 to "The Bear", 615 to "Futurama",
            95480 to "Slow Horses", 157741 to "Landman", 250307 to "The Pitt", 105248 to "Cyberpunk: Edgerunners",
            83867 to "Andor", 106379 to "Fallout", 136311 to "Shrinking", 1399 to "Game of Thrones",
            124364 to "From", 100088 to "The Last of Us", 117488 to "Yellowjackets", 111803 to "The White Lotus", 76479 to "The Boys",
            67070 to "Fleabag", 1396 to "Breaking Bad", 97546 to "Ted Lasso",
        )
        val movies = listOf(
            603 to "The Matrix", 1022789 to "Inside Out 2", 872585 to "Oppenheimer", 120 to "The Lord of the Rings: The Fellowship of the Ring",
            1003596 to "Avengers: Doomsday", 693134 to "Dune: Part Two", 550 to "Fight Club", 157336 to "Interstellar",
        )
        val now = System.currentTimeMillis()
        val items = shows.mapIndexed { i, (id, t) ->
            """{"id":"tv/$id","title":${org.json.JSONObject.quote(t)},"isSeries":true,"numbering":1,"addedAt":${1765000000000L + i}}"""
        } + movies.mapIndexed { i, (id, t) ->
            val w = if (id == 120 || id == 550) ""","watched":["MOVIE"],"lastWatchedAt":$now""" else ""
            """{"id":"movie/$id","title":${org.json.JSONObject.quote(t)},"isSeries":false,"numbering":1,"addedAt":${1765000100000L + i}$w}"""
        }
        getSharedPreferences("library", Context.MODE_PRIVATE).edit().putString("items", items.joinToString(",", "[", "]")).commit()
        super.onCreate()
    }
}
