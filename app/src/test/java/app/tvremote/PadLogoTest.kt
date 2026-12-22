package app.tvremote

import androidx.activity.ComponentActivity
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tvremote.core.search.Services
import app.tvremote.devices.DeviceHub
import app.tvremote.ui.Corners
import app.tvremote.ui.MINI_ARROWS
import app.tvremote.ui.PadApp
import app.tvremote.ui.PadLitLogo
import app.tvremote.ui.PadNowPlaying
import app.tvremote.ui.PadState
import app.tvremote.ui.TvMiniArrows
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.nowService
import app.tvremote.ui.padIcon
import app.tvremote.ui.padLogo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The lit logos on the touchpad (Ryan, Dec 21: no more square tile when only the app is known).
 * Every app has one, and it never touches the ring, the TV pad's small arrows, Starting's ✕ or
 * the pad's edges, at any pad size. Pictures go to the log (IMG lines) for a look by eye.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w800dp-h1000dp-xhdpi", application = StartingPadApp::class)
class PadLogoTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { TvRemoteTheme { content() } }
        compose.mainClock.advanceTimeBy(1000)
    }

    private fun shot(name: String) = runCatching {
        val view = compose.activity.window.decorView.rootView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out)
        println("IMG $name ${android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)}")
    }.onFailure { println("$name: no picture ($it)") }

    /** A pad as the Remote page draws it: rounded, with the ring in the middle. */
    @Composable
    private fun Pad(w: Dp = 368.dp, h: Dp = 310.dp, ring: Boolean = true, content: @Composable BoxScope.() -> Unit) {
        Box(Modifier.size(w, h).clip(Corners.Card), contentAlignment = Alignment.Center) {
            content()
            if (ring) Box(Modifier.size(76.dp).border(1.5.dp, Color.White.copy(alpha = 0.22f), CircleShape).testTag("ring"))
        }
    }

    private fun roku(app: String, icon: ByteArray? = null) =
        DeviceHub.NowPlaying(device = "Office", paused = false, app = app, positionMs = 363_000, title = app, artwork = icon)

    /** A Roku channel icon: wide, one color to the edge, with a white shape in the middle. */
    private fun channelIcon(): ByteArray {
        val bmp = android.graphics.Bitmap.createBitmap(290, 218, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawColor(android.graphics.Color.rgb(244, 117, 33))
        c.drawCircle(145f, 109f, 55f, android.graphics.Paint().apply { color = android.graphics.Color.WHITE; isAntiAlias = true })
        return java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun apart(a: Rect, b: Rect, what: String) = assertTrue("$what: $a vs $b", !a.overlaps(b))

    @Test fun everyAppHasALogo() = Services.all.forEach { assertNotNull("${it.displayName} has no lit logo", padLogo(it)) }

    /** An app without a built-in logo: its icon's edges are see-through, its middle whole. */
    @Test fun rokuIconMeltsIntoThePad() {
        val icon = padIcon(channelIcon())!!
        assertEquals("The pad takes the icon's own color", Color(244, 117, 33), icon.edge)
        val px = icon.image.asAndroidBitmap()
        fun alpha(x: Int, y: Int) = android.graphics.Color.alpha(px.getPixel(x, y))
        assertEquals("The logo itself stays", 255, alpha(px.width / 2, px.height / 2))
        assertEquals("The flat tile around it goes", 0, alpha(px.width / 6, px.height / 2))
        for ((x, y) in listOf(0 to px.height / 2, px.width - 1 to px.height / 2, px.width / 2 to 0, px.width / 2 to px.height - 1)) assertEquals("Edge $x,$y", 0, alpha(x, y))
    }

    @Test fun huluLooksLikeHulu() {
        assertEquals("hulu", nowService("Hulu")?.apiId)
        assertEquals("hulu", nowService("com.hulu.plus")?.apiId)
        assertEquals("disney", nowService("Disney+")?.apiId)
    }

    /** Pads two to a row; [draw] fills the one for a name. */
    @Composable
    private fun Grid(apps: List<String>, draw: @Composable BoxScope.(String) -> Unit) =
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            apps.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { a -> Pad { draw(a) } } } }
        }

    @Test fun pictures1() {
        show { Grid(listOf("Netflix", "HBO Max", "Apple TV", "Disney+", "Paramount+", "Peacock")) { PadNowPlaying(roku(it), 0f) } }
        shot("pads1")
    }

    @Test fun pictures2() {
        val icon = channelIcon()
        show {
            Grid(listOf("Prime Video", "YouTube TV", "YouTube", "Hulu", "Crunchyroll", "The Roku Channel")) {
                if (it == "Crunchyroll") PadNowPlaying(roku(it, icon), 0f) else PadApp(PadState.InApp(it), 0f, false)
            }
        }
        shot("pads2")
    }

    /** The tall Apple TV pad, the quick remote, the TV pad with its small arrows, and Starting with its ✕. */
    @Test fun otherPadSizes() {
        show {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pad(h = 408.dp) { PadApp(PadState.InApp("Disney+"), 0f, false) }
                    Pad(h = 250.dp) { PadNowPlaying(roku("Netflix"), 0f) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pad(ring = false) { PadApp(PadState.InApp("YouTube TV"), 0f, false, MINI_ARROWS + 12.dp); TvMiniArrows(null) }
                    Pad(ring = false) { PadApp(PadState.InApp("Some Long App Name"), 0f, false, MINI_ARROWS + 12.dp); TvMiniArrows(null) }
                }
            }
        }
        shot("pads3")
    }

    @Test fun logosKeepClear() {
        val app = androidx.compose.runtime.mutableStateOf("Netflix")
        val height = androidx.compose.runtime.mutableStateOf(310.dp)
        show {
            Column {
                Box(Modifier.testTag("pad")) { Pad(h = height.value) { PadLitLogo(app.value, nowService(app.value), 0f, "logo") } }
                Box(Modifier.width(368.dp).height(300.dp)) {
                    PadLitLogo(app.value, nowService(app.value), 0f, "tv-logo", reserveTop = MINI_ARROWS + 12.dp, clearEnd = 58.dp)
                    Box(Modifier.align(Alignment.TopStart).size(MINI_ARROWS + 12.dp).testTag("arrows"))
                    Box(Modifier.align(Alignment.TopEnd).size(50.dp).testTag("close"))
                }
            }
        }
        for (a in Services.all.map { it.displayName } + "Some Very Long App Name") for (h in listOf(220.dp, 310.dp, 408.dp)) {
            app.value = a; height.value = h
            compose.mainClock.advanceTimeBy(200)
            val logo = bounds("logo"); val pad = bounds("pad")
            apart(logo, bounds("ring"), "$a on a $h pad touches the ring")
            assertTrue("$a on a $h pad sticks out: $logo in $pad", logo.top >= pad.top && logo.left >= pad.left && logo.right <= pad.right)
            apart(bounds("tv-logo"), bounds("arrows"), "$a touches the small arrows")
            apart(bounds("tv-logo"), bounds("close"), "$a touches the ✕")
        }
    }
}
