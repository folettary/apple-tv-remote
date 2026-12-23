package app.tvremote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.tvremote.ui.Palette
import app.tvremote.ui.TheatersPicture
import app.tvremote.ui.dayAfterWord
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.friendlyDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** A title page's picture for a movie on its way to theaters, and once it's there. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h1800dp-xhdpi")
class TheatersPictureTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun normalText() = card(1f)
    @Test fun largestText() = card(2f)

    private fun card(scale: Float) {
        val today = LocalDate.now()
        val opens = today.plusDays(23)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                TvRemoteTheme {
                    Column(Modifier.background(Palette.Background).padding(20.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        TheatersPicture(opens, 121, null)
                        TheatersPicture(today.plusDays(1), null, null)
                        TheatersPicture(today, null, null)
                        TheatersPicture(today.minusDays(5), null, null)
                    }
                }
            }
        }
        compose.waitForIdle()
        fun count(t: String) = compose.onAllNodesWithText(t, useUnmergedTree = true).fetchSemanticsNodes().size
        for (t in listOf("In theaters ${dayAfterWord(opens)}", "In 23 days · 2h\u00A01m", "In theaters tomorrow", "Opened today", "Since ${friendlyDate(today.minusDays(5))}")) assertEquals(t, 1, count(t))
        assertEquals("a day in theaters is never a day at home", 4, count("No date announced yet"))
        assertEquals("", compose.cutText("theaters@$scale").joinToString("\n"))
        System.getenv("LIST_SHOTS")?.let { dir ->
            val v = compose.activity.window.decorView
            val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
            compose.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
            java.io.File(dir, "card-$scale.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
