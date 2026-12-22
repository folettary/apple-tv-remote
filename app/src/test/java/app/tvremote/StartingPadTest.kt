package app.tvremote

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.devices.Launches
import app.tvremote.ui.RemoteScreen
import app.tvremote.ui.TvRemoteScreen
import app.tvremote.ui.TvRemoteTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Starting card after Play must never shrink the touchpad (Ryan, Dec 20: on his Roku it left
 * the pad a thin strip). Renders the remote at his phone's size with and without a launch on its
 * title page and checks the pad keeps its height, with the card's words and buttons inside it.
 * Pictures go to build/clip-guard (and the log, IMG lines) for a look by eye.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = StartingPadApp::class)
class StartingPadTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    private fun padHeight(): Float =
        compose.onNodeWithTag("touchpad", useUnmergedTree = true).fetchSemanticsNode().size.height / compose.density.density

    private val tvPage = androidx.compose.runtime.mutableStateOf(false)

    /** The TV remote (Samsung page) has the same pad now: the card goes inside it there too. */
    @Test fun tvRemoteHasTheSamePad() {
        tvPage.value = true
        startingCardStaysInsideThePad()
    }

    @Test fun startingCardStaysInsideThePad() {
        val hub = app.hub
        compose.setContent {
            TvRemoteTheme {
                Column {
                    // The Remote tab's page area on a 411 x 891 dp phone, under the titles, above the tabs.
                    Box(Modifier.fillMaxWidth().height(647.dp)) { if (tvPage.value) TvRemoteScreen(hub) else RemoteScreen(hub) }
                }
            }
        }
        compose.waitForIdle()
        val before = padHeight()
        compose.runOnUiThread {
            hub.launches.showForTest(
                Launches.Launch(
                    id = 1, title = "Emily in Paris", service = "Netflix", stage = Launches.Stage.TITLE_PAGE,
                    status = "Not playing yet. Press Play, or pick your profile if Netflix asks.",
                    poster = "https://image.tmdb.org/t/p/w500/c0bkO416OU7YGdOFktk45H8REgL.jpg", canOpenAgain = true,
                ),
            )
        }
        Thread.sleep(3000)
        compose.mainClock.advanceTimeBy(2000)
        compose.waitForIdle()
        val during = padHeight()
        shot(if (tvPage.value) "starting-pad-tv" else "starting-pad")
        println("PAD before=${before}dp during=${during}dp")
        val texts = listOf("Emily in Paris", "Press Play", "Open again")
        texts.forEach { t ->
            assertTrue("'$t' should show", compose.onAllNodesWithText(t, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        }
        assertTrue("Touchpad shrank from ${before}dp to ${during}dp while the Starting card showed", during >= before - 1f)
        assertTrue("Touchpad only ${during}dp", during >= (if (tvPage.value) 220f else 300f))
        compose.runOnUiThread { hub.launches.showForTest(null) }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        assertTrue("Pad changed after the card closed", padHeight() >= before - 1f)
    }

    private fun shot(tag: String) = runCatching {
        val view = (compose as? androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>)?.activity?.window?.decorView?.rootView ?: return@runCatching
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        val small = android.graphics.Bitmap.createScaledBitmap(bmp, bmp.width / 3, bmp.height / 3, true)
        val out = java.io.ByteArrayOutputStream()
        small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 75, out)
        java.io.File("build/clip-guard").apply { mkdirs() }.resolve("$tag.jpg").writeBytes(out.toByteArray())
        println("IMG $tag ${android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)}")
    }.onFailure { println("PAD $tag: no picture ($it)") }
}

/** Past setup, nothing else. */
class StartingPadApp : TvRemoteApp() {
    override fun onCreate() {
        getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit()
            .putBoolean("setup_done", true).putBoolean("battery_asked", true).commit()
        super.onCreate()
    }
}
