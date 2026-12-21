package app.tvremote

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.ui.LocalRevealCapMs
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.WatchScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Audit only (not for merge): pictures of Discover's states with live TMDB, for the Dec 21 UX review. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class DiscoverShotsTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    private fun settle(ms: Long = 4_000) {
        repeat((ms / 500).toInt()) { Thread.sleep(500); compose.mainClock.advanceTimeBy(500); compose.waitForIdle() }
    }

    private fun shot(tag: String) = runCatching {
        val view = (compose as? androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>)?.activity?.window?.decorView?.rootView ?: return@runCatching
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        val small = android.graphics.Bitmap.createScaledBitmap(bmp, bmp.width / 2, bmp.height / 2, true)
        val out = java.io.ByteArrayOutputStream()
        small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 78, out)
        println("IMG $tag ${android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)}")
    }.onFailure { println("SHOT $tag failed $it") }

    private fun type(q: String, wait: Long = 6_000) {
        compose.onNode(hasSetTextAction(), useUnmergedTree = true).performTextReplacement(q)
        settle(wait)
    }

    @Test fun states() {
        org.robolectric.shadows.ShadowLog.stream = System.out
        compose.setContent { CompositionLocalProvider(LocalRevealCapMs provides 120_000L) { TvRemoteTheme { WatchScreen(app.hub) {} } } }
        compose.waitUntil(120_000) { compose.onAllNodesWithTag("reveal:open", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        settle(8_000)
        shot("01-discover")
        runCatching { compose.onAllNodesWithText("Coming soon", useUnmergedTree = true)[0].performClick() }
        settle(25_000)
        shot("02-coming-soon")
        compose.onRoot().performTouchInput { swipeUp() }
        settle(3_000)
        shot("02b-coming-soon-scrolled")
        runCatching { compose.onAllNodesWithText("Discover", useUnmergedTree = true)[0].performClick() }
        settle(1_500)
        for ((i, q) in listOf("sev", "pitt", "the bear", "tom hanks", "the office", "severance").withIndex()) {
            type(q, 9_000)
            shot("1$i-search-${q.replace(' ', '_')}")
        }
        type("zzqxv nothing", 7_000)
        shot("20-search-nothing")
        type("", 2_000)
        shot("21-cleared")
    }
}
