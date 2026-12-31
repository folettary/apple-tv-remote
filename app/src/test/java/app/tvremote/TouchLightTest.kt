package app.tvremote

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.ui.PadKind
import app.tvremote.ui.PadState
import app.tvremote.ui.Touchpad
import app.tvremote.ui.TvRemoteTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The light under your finger on the swipe pad (Ryan, Dec 31: blue dots stayed on the pad after
 * you let go). Whatever the touches, the pad must end up looking untouched.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi", application = StartingPadApp::class)
class TouchLightTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    private val pad get() = compose.onNodeWithTag("touchpad")

    private fun show() {
        val hub = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
        compose.mainClock.autoAdvance = false
        compose.setContent { TvRemoteTheme { Box(Modifier.size(368.dp, 310.dp)) { Touchpad(hub, PadKind.REMOTE, Modifier.matchParentSize(), state = PadState.Empty) } } }
        pass(1000)
    }

    /** Time for the screen and for the phone's clock alike, a frame at a time. */
    private fun pass(ms: Long) {
        repeat((ms / 16).toInt()) { SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 16); compose.mainClock.advanceTimeByFrame() }
    }

    private fun picture(): IntArray {
        val view = compose.activity.window.decorView.rootView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        return IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
    }

    private fun changed(a: IntArray, b: IntArray) = a.indices.count { a[it] != b[it] }

    @Test fun nothingStaysOnThePad() {
        show()
        val before = picture()
        // Every gap between touches around the moment the last one has faded.
        for (gap in 160L..480L step 16) {
            pad.performTouchInput { down(Offset(width * 0.7f, height * 0.6f)); up() }
            pass(gap)
        }
        pass(3000)
        assertEquals("pixels still lit", 0, changed(before, picture()))
    }

    @Test fun aQuickTapAndASwipeAreSeen() {
        show()
        val before = picture()
        pad.performTouchInput { down(center); up() }
        pass(64)
        assertTrue("a tap shows", changed(before, picture()) > 5000)
        pass(3000)
        pad.performTouchInput { down(center) }
        repeat(6) { pad.performTouchInput { moveBy(Offset(40f, 0f)) }; pass(16) }
        assertTrue("a swipe shows", changed(before, picture()) > 5000)
        pad.performTouchInput { up() }
        pass(3000)
        assertEquals("pixels still lit", 0, changed(before, picture()))
    }
}
