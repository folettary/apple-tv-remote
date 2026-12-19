package app.tvremote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import app.tvremote.ui.Palette
import app.tvremote.ui.PaidStamp
import app.tvremote.ui.PosterFoot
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
 * The My List check in a Discover poster's foot, at the narrowest tile (3 across on a 360dp
 * phone) with the most it can share the foot with: a Coming soon date, the $ and three app
 * logos. The check must keep its full size and stay inside the foot at every text size; logos
 * give way first. Saves a picture of each for a look by eye.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class InListFootTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val apps = listOf("netflix", "hbo", "hulu", "apple", "prime").mapNotNull { id ->
        Services.all.firstOrNull { it.apiId == id }?.let { WatchOption(id, it.displayName, it, "", "subscription", null, included = true) }
    }

    private fun render(scale: Float) {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                TvRemoteTheme {
                    Column(Modifier.background(Palette.Background).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // (tag, paid, apps) at the 3-across tile width on a 360dp phone.
                        val cases = listOf(
                            Triple("FRI · 4 DAYS", true, 3), Triple("DEC 26", false, 3), Triple(null, true, 3), Triple(null, false, 1),
                        )
                        cases.forEachIndexed { i, (tag, paid, n) ->
                            Row {
                                PosterFoot(
                                    null, Modifier.width(100.dp).testTag("in-$i"), tag = tag, options = apps.take(n),
                                    paid = if (paid) ({ PaidStamp(inFoot = true) }) else null, inList = true,
                                )
                                Spacer(Modifier.width(8.dp))
                                PosterFoot(null, Modifier.width(100.dp), tag = tag, options = apps.take(n), paid = if (paid) ({ PaidStamp(inFoot = true) }) else null)
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val checks = compose.onAllNodesWithContentDescription("In My List", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("one check per in-list foot at ${(scale * 100).toInt()}%", 4, checks.size)
        val dp = compose.density.density
        checks.forEachIndexed { i, n ->
            val foot = compose.onNodeWithTag("in-$i", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val b = n.boundsInRoot
            // The icon inside the green dot is 70% of 16dp.
            assertTrue("check $i is shrunk or cut at ${(scale * 100).toInt()}%: ${b.width / dp}dp", b.width / dp > 10.5f)
            assertTrue("check $i is outside its foot at ${(scale * 100).toInt()}%: $b vs $foot", b.left >= foot.left && b.right <= foot.right && b.top >= foot.top && b.bottom <= foot.bottom)
        }
        shot("w360@${(scale * 100).toInt()}")
    }

    private fun shot(name: String) = runCatching {
        val view = compose.activity.window.decorView.rootView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        val crop = android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, (bmp.height / 3).coerceAtLeast(1))
        val out = java.io.ByteArrayOutputStream()
        crop.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        java.io.File("build/in-list-foot").apply { mkdirs() }.resolve("$name.png").writeBytes(out.toByteArray())
        println("IMG inlist-$name ${android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)}")
    }

    @Test fun normalText() = render(1.0f)
    @Test fun largerText() = render(1.3f)
    @Test fun largestText() = render(2.0f)
}
