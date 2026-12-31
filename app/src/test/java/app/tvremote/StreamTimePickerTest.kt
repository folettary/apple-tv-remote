package app.tvremote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.tvremote.ui.Palette
import app.tvremote.ui.StreamTimePicker
import app.tvremote.ui.TvRemoteTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** The day and time wheels for when a show's new episodes are out (its dialog hangs a Compose test, so its contents). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StreamTimePickerTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private var pick by mutableStateOf<Int?>(null)
    private val sunday = LocalDate.of(2027, 1, 3)

    private fun open(at: Int?, now: Int = 18 * 60, scale: Float = 1f) {
        pick = at
        compose.setContent {
            TvRemoteTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    // As wide as it is in the dialog.
                    Box(Modifier.background(Palette.Surface).fillMaxWidth().padding(horizontal = 46.dp, vertical = 22.dp)) {
                        StreamTimePicker("HBO Max", sunday, now, pick) { pick = it }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun tap(wheel: String, value: String) {
        compose.onNode(hasText(value) and hasAnyAncestor(hasTestTag("wheel:$wheel"))).performClick()
        compose.waitForIdle()
    }

    @Test fun sundayAtFive() {
        open(18 * 60) // Sun 6 PM, as it was
        tap("Hour", "5")
        assertEquals(17 * 60, pick)
        compose.onNodeWithText("Sun 5 PM").assertExists()
        shot("set")
        tap("Minute", "05")
        assertEquals(17 * 60 + 5, pick)
        tap("Day", "Sat")
        assertEquals(17 * 60 + 5 - 24 * 60, pick)
        tap("AM or PM", "AM")
        assertEquals(5 * 60 + 5 - 24 * 60, pick)
        compose.onNodeWithText("Automatic").performClick()
        compose.waitForIdle()
        assertEquals(null, pick)
    }

    @Test fun automaticStaysUntilYouTouchIt() {
        open(null, now = -180)
        assertEquals(null, pick)
        shot("automatic")
        compose.onNodeWithText("Sat 9 PM").performClick()
        compose.waitForIdle()
        assertEquals(-180, pick)
    }

    @Test fun spinningAWheelSettlesOnAValue() {
        open(18 * 60)
        compose.onNodeWithTag("wheel:Hour").performTouchInput {
            down(center); repeat(8) { moveBy(Offset(0f, -12f * density), 30) }; repeat(6) { advanceEventTime(30); move() }; up()
        }
        compose.waitForIdle()
        val p = pick!!
        assertEquals("on the hour, that evening", 0, p % 60)
        assert(p in 19 * 60..21 * 60) { "it's at $p" }
    }

    @Test fun nothingCutAtTheLargestText() {
        open(17 * 60 + 55, scale = 2f)
        shot("large")
        assertEquals("", compose.cutText("times@2").joinToString("\n"))
    }

    /** Only with LIST_SHOTS=dir in the environment: pictures to look at. */
    private fun shot(name: String) {
        val dir = System.getenv("LIST_SHOTS") ?: return
        val v = compose.activity.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        java.io.File(dir, "times-$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
