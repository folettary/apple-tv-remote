package app.tvremote

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import app.tvremote.ui.GLASS_BRIGHTEST
import app.tvremote.ui.GLASS_H
import app.tvremote.ui.GLASS_W
import app.tvremote.ui.glassOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The strip under a poster: the words on it are readable whatever the poster looks like. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class PosterGlassTest {
    private fun poster(color: (Int, Int) -> Int) = Bitmap.createBitmap(IntArray(64 * 96) { color(it % 64, it / 64) }, 64, 96, Bitmap.Config.ARGB_8888)
    private fun Bitmap.all() = (0 until height).flatMap { y -> (0 until width).map { getPixel(it, y) } }
    private fun brightest(b: Bitmap) = b.all().maxOf { ColorUtils.calculateLuminance(it) }

    @Test fun wordsAreReadableOnAnyPoster() {
        val posters = mapOf(
            "white" to poster { _, _ -> Color.WHITE },
            "yellow" to poster { _, _ -> Color.YELLOW },
            "checks" to poster { x, y -> if ((x / 8 + y / 8) % 2 == 0) Color.WHITE else Color.BLACK },
            "bright corner" to poster { x, y -> if (x > 40 && y > 80) Color.WHITE else Color.rgb(10, 10, 30) },
            "neon" to poster { x, _ -> if (x < 32) Color.GREEN else Color.MAGENTA },
            "photo" to poster { x, y -> Color.rgb(x * 4, y * 2, 255 - x * 3) },
        )
        for ((name, p) in posters) {
            val glass = glassOf(p)
            assertEquals(GLASS_W to GLASS_H, glass.width to glass.height)
            assertTrue("$name is too bright: ${brightest(glass)}", brightest(glass) <= GLASS_BRIGHTEST * 1.1)
            for (c in glass.all()) {
                assertTrue("$name: white words", ColorUtils.calculateContrast(Color.WHITE, c) >= 6.5)
                val quiet = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(Color.WHITE, 199), c)
                assertTrue("$name: quiet words ${ColorUtils.calculateContrast(quiet, c)}", ColorUtils.calculateContrast(quiet, c) >= 4.5)
                assertTrue("$name: gold words", ColorUtils.calculateContrast(Color.rgb(255, 216, 74), c) >= 4.5)
            }
        }
    }

    @Test fun itIsThePostersOwnBottomEdge() {
        // Blue above, dark red on the left and dark green on the right along the bottom.
        val glass = glassOf(poster { x, y -> if (y < 60) Color.BLUE else if (x < 32) Color.rgb(90, 10, 10) else Color.rgb(10, 70, 10) })
        val left = glass.getPixel(1, 0)
        val right = glass.getPixel(GLASS_W - 2, 0)
        assertTrue(Color.red(left) > 3 * Color.green(left) && Color.red(left) > 3 * Color.blue(left))
        assertTrue(Color.green(right) > 3 * Color.red(right) && Color.green(right) > 3 * Color.blue(right))
        assertTrue("a dark poster keeps its color", Color.red(left) > 60)
    }
}
