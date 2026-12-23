package app.tvremote

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.tvremote.ui.BoxSet
import app.tvremote.ui.GoodFit
import app.tvremote.ui.SeasonBox
import app.tvremote.ui.SpineArt
import app.tvremote.ui.SpineSlice
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.cropFor
import app.tvremote.ui.judgePicture
import app.tvremote.ui.pictureRuns
import app.tvremote.ui.stripOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** One picture across a show's season spines, or its covers when there are too few seasons or no picture fits. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class SpineArtTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun everySeasonGetsAPlaceInOnePicture() {
        assertTrue("too few seasons wear their covers", (0..5).all { pictureRuns(it).isEmpty() })
        for (n in 6..60) {
            val runs = pictureRuns(n)
            assertEquals("$n seasons", (0 until n).toList(), runs.flatten())
            assertTrue("$n seasons: ${runs.map { it.count() }}", runs.all { it.count() in 6..14 })
        }
        assertEquals("a long show gets two", listOf(14, 14), pictureRuns(28).map { it.count() })
    }

    @Test fun aCropStaysInsideThePictureAndKeepsItsShape() {
        for (n in 6..14) for (left in listOf(0f, 0.5f, 1f)) {
            val c = cropFor(1280, 720, n, left, 0.2f)
            assertTrue(c.x >= 0f && c.y >= 0f && c.x + c.w <= 1280.01f && c.y + c.h <= 720.01f)
            assertEquals(n * 27f / 183f, c.w / c.h, 0.001f)
            assertTrue("$n seasons keep most of its height", c.h >= 720 * 0.85f)
        }
    }

    /** A picture with checks between [from] and [to] (of 96 across), flat grey elsewhere. */
    private fun picture(from: Int, to: Int) = IntArray(96 * 54) { i -> val x = i % 96; val y = i / 96; if (x in from until to && (x + y) % 2 == 0) Color.WHITE else Color.DKGRAY }

    @Test fun aHalfEmptyPictureIsPassedOver() {
        assertTrue("full of things to see", judgePicture(picture(0, 96), 96, 54, 11).score > 0.9f)
        assertTrue("half of it empty", judgePicture(picture(52, 96), 96, 54, 11).score < GoodFit)
        val few = judgePicture(picture(40, 96), 96, 54, 6)
        assertTrue("a few seasons take the full side of it", few.score > 0.9f && few.left > 0.6f)
    }

    @Test fun aCoverIsCutWhereItsColorIs() {
        val w = 122; val h = 183
        val px = IntArray(w * h) { if (it % w in 70..95) Color.RED else Color.GRAY }
        val (x, y) = stripOf(px, w, h)
        assertTrue("at $x", x * w in 68f..82f)
        assertTrue(y in 0f..0.5f)
        assertTrue("seasons sharing a poster take different parts", (0..3).map { stripOf(px, w, h, it).first }.distinct().size == 4)
    }

    @Test fun spinesAreLitAsFarAsYouveWatched() {
        assertEquals(0.3f, SeasonBox(1, null, 10, 3).fill, 0.001f)
        assertEquals("not in My List: all lit", 1f, SeasonBox(1, null, 10, null).fill, 0f)
        assertEquals("not out yet", 0f, SeasonBox(1, null, 0, null).fill, 0f)
    }

    @Test fun thePictureRunsAcrossTheSpines() {
        // Eight seasons, each spine's part of the picture its own shade; 5 facing you, 7 half watched.
        val shades = List(8) { Color.rgb(20, 100 + it * 20, 20) }
        val pic = Bitmap.createBitmap(80, 54, Bitmap.Config.ARGB_8888).apply { for (x in 0 until 80) for (y in 0 until 54) setPixel(x, y, shades[x / 10]) }.asImageBitmap()
        val art = SpineArt().apply { pictures = List(8) { it to SpineSlice(pic, IntOffset(it * 10, 0), IntSize(10, 54)) }.toMap() }
        lateinit var view: android.view.View
        compose.setContent {
            view = LocalView.current
            TvRemoteTheme { BoxSet(List(8) { SeasonBox(it + 1, null, 10, if (it == 6) 5 else 10) }, 5, null, "A Show", art) {} }
        }
        compose.waitForIdle()
        val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(b)) }
        fun green(place: Int, y: Int) = Color.green(b.getPixel(b.width / 2 + ((if (place > 0) 81 + (place - 1) * 29 else -81 + (place + 1) * 29) * 2), y * 2))
        val row = listOf(-4, -3, -2, -1, 1).map { green(it, 40) }
        assertEquals("one shade after the next: $row", row.sorted().distinct(), row)
        assertTrue("season 7 is dark above the line, lit below", green(2, 40) < green(2, 118) - 40)
    }
}
