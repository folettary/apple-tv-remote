package app.tvremote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.test.core.app.ApplicationProvider
import app.tvremote.data.House
import app.tvremote.ui.PageTabs
import app.tvremote.ui.Palette
import app.tvremote.ui.PlayTargetButton
import app.tvremote.ui.RoomPicker
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The house indicator on the top bars, on a narrow and a wide phone, with short and long house
 * names: nothing may overlap or run off the screen. Saves a picture of each for a look by eye.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class HouseIndicatorLayoutBase {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()
    abstract val tag: String

    private fun at(name: String?, ready: Boolean?) {
        val hub = app.hub
        hub.prefs.houses = listOf(House("home", "Home"), House("dad", name ?: "Dad's House"))
        hub.moveRoom("living", "dad")
        hub.pretendAt(if (name == null) null else "dad", ready)
    }

    private fun bounds(text: String, sub: Boolean = true): List<Rect> =
        compose.onAllNodesWithText(text, substring = sub, useUnmergedTree = true).fetchSemanticsNodes().map(SemanticsNode::boundsInRoot)

    private fun tv(): Rect = compose.onAllNodesWithContentDescription("Play in", substring = true, useUnmergedTree = true)
        .fetchSemanticsNodes().first().boundsInRoot

    /** A picture for a look by eye; best effort, the bounds checks below are what pass or fail. */
    private fun shot(name: String) = runCatching {
        compose.waitForIdle()
        val view = compose.activity.window.decorView.rootView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        val dir = java.io.File("build/house-indicator").apply { mkdirs() }
        java.io.FileOutputStream(java.io.File(dir, "$tag-$name.png")).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }.onFailure { println("$tag-$name: no picture ($it)") }

    private fun screenWidth(): Float = compose.onNodeWithTag("screen").fetchSemanticsNode().boundsInRoot.right

    private fun noOverlap(a: Rect, b: Rect, what: String) =
        assertTrue("$tag: $what overlap: $a vs $b", a.right <= b.left + 0.5f)

    private fun overlaps(a: Rect, b: Rect) = a.left < b.right - 0.5f && b.left < a.right - 0.5f && a.top < b.bottom - 0.5f && b.top < a.bottom - 0.5f

    private fun topBars(house: String?, ready: Boolean?, label: String) {
        at(house, ready)
        compose.setContent {
            Column(Modifier.testTag("screen").fillMaxWidth().background(Palette.Background)) {
                // Remote, as in RemotePager.
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PageTabs(listOf("Apple TV", "TV"), rememberPagerState { 2 }, Modifier.weight(1f))
                    RoomPicker(app.hub)
                }
                // Discover, on its Coming soon page (the widest titles), as in WatchScreen.
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    PageTabs(listOf("Discover", "Coming soon"), rememberPagerState(initialPage = 1) { 2 }, Modifier.weight(1f).padding(top = 8.dp, bottom = 4.dp))
                    PlayTargetButton(app.hub)
                }
                // My List, as in LibraryScreen.
                Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PageTabs(listOf("All", "Shows", "Movies"), rememberPagerState { 3 }, Modifier.weight(1f))
                    PlayTargetButton(app.hub, Modifier.padding(end = 12.dp))
                }
                // Title page, as in ShowDetail.
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {}) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                    Spacer(Modifier.weight(1f))
                    PlayTargetButton(app.hub)
                }
                Spacer(Modifier.padding(8.dp))
            }
        }
        compose.waitForIdle()
        shot(label)
        val w = screenWidth()
        val dp = compose.density.density
        val tvs = compose.onAllNodesWithContentDescription("in ", substring = true, useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.boundsInRoot }.filter { it.width < 30f * dp }
        assertTrue("$tag: four TV buttons, got ${tvs.size}", tvs.size == 4)
        // Every TV button in the same place from the right edge.
        tvs.forEach { assertTrue("$tag: TV button squeezed, off screen or moved $it", it.right <= w + 0.5f && it.width >= 19.5f * dp && kotlin.math.abs(it.right - tvs[0].right) < 1f) }
        val titles = listOf("TV", "Coming soon", "Movies").flatMap { bounds(it, sub = false) }
        val names = if (house == null && ready != false) emptyList() else bounds(house ?: "No house", sub = false)
        assertTrue("$tag: the house shows under every TV button (${names.size})", names.size == 4)
        names.forEach { r ->
            assertTrue("$tag: house name off screen $r", r.right <= w + 0.5f && r.left >= 0f)
            assertTrue("$tag: house name wider than allowed $r", r.width <= 70.5f * dp)
            titles.forEach { t -> assertTrue("$tag: house name $r runs into title $t", !overlaps(r, t)) }
            tvs.forEach { t -> assertTrue("$tag: house name $r covers the TV button $t", !overlaps(r, t)) }
        }
    }

    @Test fun shortName() = topBars("Home", true, "short")
    @Test fun usualName() = topBars("Dad's House", true, "usual")
    @Test fun longName() = topBars("Grandmother's Lake House Upstairs", false, "long")
    @Test fun noHouse() = topBars(null, false, "none")
}

@Config(sdk = [34], qualifiers = "w360dp-h780dp")
class HouseIndicatorLayoutSmallTest : HouseIndicatorLayoutBase() { override val tag = "w360" }

@Config(sdk = [34], qualifiers = "w411dp-h900dp")
class HouseIndicatorLayoutWideTest : HouseIndicatorLayoutBase() { override val tag = "w411" }
