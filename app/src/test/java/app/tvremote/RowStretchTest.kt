package app.tvremote

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color as Argb
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.widget.EdgeEffect
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.tvremote.ui.LocalPageSwipes
import app.tvremote.ui.pageRow
import app.tvremote.ui.pageSwipes
import app.tvremote.ui.rememberPageSwipes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** Robolectric turns the edge stretch off; this has it behave as on a phone. */
@Implements(EdgeEffect::class)
class RealStretch {
    @Implementation(minSdk = 31) protected fun getCurrentEdgeEffectBehavior(): Int = 1 // EdgeEffect.TYPE_STRETCH
}

/**
 * A poster row pulled past its end stretches, and every poster stays whole while it does. The rows
 * run past the page's side margins to the screen's edges, and the system's stretch used to cut off
 * whatever was in that extra width: the poster peeking in at the right vanished.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi", shadows = [RealStretch::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RowStretchTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var row: LazyListState
    private val copyMode = "robolectric.pixelCopyRenderMode"
    private var copyModeWas: String? = null

    // The stretch is only drawn by the hardware renderer.
    @Before fun hardware() { copyModeWas = System.getProperty(copyMode); System.setProperty(copyMode, "hardware") }
    @After fun restore() { copyModeWas?.let { System.setProperty(copyMode, it) } ?: System.clearProperty(copyMode) }

    /** One page, laid out as My List is: 20dp margins, and a row 40dp wider than what's between them. */
    private fun show() {
        compose.setContent {
            val pager = rememberPagerState { 1 }
            val swipes = rememberPageSwipes(pager)
            CompositionLocalProvider(LocalPageSwipes provides swipes) {
                HorizontalPager(
                    pager, Modifier.background(Color.Black).pageSwipes(swipes).then(swipes.edge).fillMaxSize(), userScrollEnabled = false,
                ) {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp)) {
                        item {
                            BoxWithConstraints(Modifier.fillMaxWidth()) {
                                row = rememberLazyListState()
                                LazyRow(
                                    Modifier.requiredWidth(maxWidth + 40.dp).pageRow(row).testTag("row"), state = row, userScrollEnabled = false,
                                    contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) { items(8) { Box(Modifier.width(111.dp).height(160.dp).background(if (it % 2 == 0) Color.Red else Color.Green)) } }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** The colors across the middle of the row, as runs from left to right: color to width in px. */
    private fun across(): List<Pair<Char, Int>> {
        val activity: Activity = compose.activity
        val view = activity.window.decorView
        val shot = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        var result = -1
        PixelCopy.request(activity.window, shot, { result = it }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("the screen couldn't be read", PixelCopy.SUCCESS, result)
        val y = (100 * activity.resources.displayMetrics.density).toInt()
        val runs = mutableListOf<Pair<Char, Int>>()
        for (x in 0 until shot.width) {
            val p = shot.getPixel(x, y)
            val c = if (Argb.red(p) > 128) 'R' else if (Argb.green(p) > 128) 'G' else '-'
            if (runs.lastOrNull()?.first == c) runs[runs.size - 1] = c to runs.last().second + 1 else runs += c to 1
        }
        return runs
    }

    private fun pull(dx: Float) {
        val px = compose.density.density
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("row").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(dx * px / 10, 0f), 16) }
        }
        compose.mainClock.advanceTimeBy(48)
    }

    @Test fun posterPeekingInAtTheRightStaysWhilePulledPastTheStart() {
        show()
        val still = across()
        pull(150f)
        val pulled = across()
        assertTrue("the row didn't stretch: $pulled", pulled[1].second > still[1].second)
        // Pushed along a little by the stretch, but still there, right up to the screen's edge.
        assertEquals("the poster at the right edge vanished: $pulled", 'G', pulled.last().first)
        assertEquals("a poster is missing: $pulled", still.size, pulled.size)
    }

    @Test fun lastPosterStaysWholeWhilePulledPastTheEnd() {
        show()
        compose.runOnIdle { row.requestScrollToItem(7) }
        compose.waitForIdle()
        val still = across()
        pull(-150f)
        val pulled = across()
        val last = pulled[pulled.size - 2]
        assertTrue("the last poster's right side was cut off: $pulled", last.second > still[still.size - 2].second)
        assertEquals("the last poster left its margin: $pulled", still.last().second.toFloat(), pulled.last().second.toFloat(), 4f)
    }
}
