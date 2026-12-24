package app.tvremote

import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import app.tvremote.ui.LocalPlayLight
import app.tvremote.ui.Moonlight
import app.tvremote.ui.Palette
import app.tvremote.ui.PlayButton
import app.tvremote.ui.PlayLamp
import app.tvremote.ui.PlayPill
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.lightOf
import app.tvremote.ui.litLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun opt(id: String, kind: String = "subscription", price: String? = null) =
    Services.byApiId(id)!!.let { WatchOption(it.apiId, it.displayName, it, "https://example.com/$id", kind, price, kind == "subscription") }

/** The Play buttons ([PlayPill], [PlayButton], [PlayLamp]): what a tap does, that nothing is cut off, and that the play mark reads on every light. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1500dp-xhdpi", application = BigPictureApp::class)
class LampTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val scale = mutableFloatStateOf(1f)
    private val tapped = mutableListOf<String>()

    private fun board() {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale.floatValue), LocalPlayLight provides Color(0xFFCFAD4E)) {
                TvRemoteTheme {
                    Column(Modifier.background(Palette.Background).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        PlayPill(opt("peacock")) { tapped += "pill" }
                        PlayPill(opt("prime", "buy", "$14.99")) { tapped += "buy" }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PlayButton("Play", Modifier.weight(1f), Color(0xFF57ABCE)) { tapped += "blue" }
                            PlayButton("Play S12 E10", Modifier.weight(1f), Color(0xFFE73743), small = true) { tapped += "red" }
                        }
                        PlayButton("Turn on & play", Modifier.fillMaxWidth(), Color(0xFFF1552D)) { tapped += "wide" }
                        PlayButton("Turn on & resume", light = Moonlight, pill = true) { tapped += "round" }
                        PlayButton("Not now", light = Color(0xFF51CD71), enabled = false) { tapped += "off" }
                        PlayLamp(Color(0xFF4B72D3), 34.dp, "Play it") { tapped += "lamp" }
                    }
                }
            }
        }
        settle()
    }

    private fun settle() { repeat(4) { shadowOf(Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(200) }; compose.waitForIdle() }

    @Test fun everyShapePlays() {
        board()
        shot("lamps")
        for (t in listOf("Play on Peacock", "Buy on Prime Video", "Play", "Play S12 E10", "Turn on & play", "Turn on & resume")) compose.onNodeWithText(t).performClick()
        compose.onNodeWithContentDescription("Play it").performClick()
        compose.onNodeWithText("Not now").assertIsNotEnabled()
        assertEquals(listOf("pill", "buy", "blue", "red", "wide", "round", "lamp"), tapped)
        compose.onNodeWithText("Play on Peacock").assertHeightIsAtLeast(52.dp)
    }

    @Test fun nothingIsCutOffAtAnyTextSize() {
        board()
        val cut = listOf(1f, 1.3f, 2f).flatMap { s -> scale.floatValue = s; settle(); shot("lamps-$s"); compose.cutText("lamps at $s") }
        assertTrue(cut.joinToString("\n"), cut.isEmpty())
    }

    /** Posters of every hue, as strong and as weak as they come. 3 to 1 is what a mark needs to be seen; the weakest, pure blue, has 4.47. */
    @Test fun thePlayMarkReadsOnEveryPostersLight() {
        for (h in 0 until 360 step 10) for (s in listOf(0.2f, 0.6f, 1f)) for (v in listOf(0.25f, 0.6f, 1f)) {
            val poster = android.graphics.Bitmap.createBitmap(40, 60, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.HSVToColor(floatArrayOf(h.toFloat(), s, v))) }
            val contrast = (litLine(lightOf(poster)).luminance() + 0.05f) / (Color(0xFF0B0A0C).luminance() + 0.05f)
            assertTrue("hue $h, $s, $v: $contrast", contrast >= 3f)
        }
    }

    private fun shot(name: String) {
        val dir = System.getenv("LINE_SHOTS") ?: return
        val v = compose.activity.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        java.io.File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
