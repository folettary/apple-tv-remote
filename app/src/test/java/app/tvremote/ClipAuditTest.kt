package app.tvremote

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Show
import app.tvremote.ui.LibraryScreen
import app.tvremote.ui.PersonPage
import app.tvremote.ui.RemoteScreen
import app.tvremote.ui.SettingsScreen
import app.tvremote.ui.ShowDetail
import app.tvremote.ui.TitleRef
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.WatchScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * DIAGNOSTIC (not for main): renders the real screens with live data at a narrow width and
 * several font sizes, and prints every text that is cut short ("…"), runs past its box, or
 * any element cut off by a parent's clip. Pictures go to the log as base64.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h6000dp-xhdpi", application = ClipAuditApp::class)
class ClipAuditTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    @Test fun scale100() = runAll(1.0f)
    @Test fun scale130() = runAll(1.3f)
    @Test fun scale200() = runAll(2.0f)

    private var scale = 1f
    private val page = androidx.compose.runtime.mutableStateOf<@Composable () -> Unit>({})

    private fun runAll(s: Float) {
        scale = s
        val hub = app.hub
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { TvRemoteTheme { page.value() } }
        }
        val pages: List<Triple<String, String?, @Composable () -> Unit>> = listOf(
            Triple("mylist", "WATCH", @Composable { LibraryScreen(hub) {} }),
            Triple("discover", null, @Composable { WatchScreen(hub) {} }),
            Triple("remote", null, @Composable { RemoteScreen(hub) }),
            Triple("settings", null, @Composable { SettingsScreen(hub) }),
            Triple("westwing", "Season", @Composable { ShowDetail(hub, TitleRef("tv/688", "The West Wing", null, null, true, 1999)) {} }),
            Triple("svu", "Season", @Composable { ShowDetail(hub, TitleRef("tv/2734", "Law & Order: Special Victims Unit", null, null, true, 1999)) {} }),
            Triple("from", "Season", @Composable { ShowDetail(hub, TitleRef("tv/124364", "From", null, null, true, 2022)) {} }),
            Triple("snl", "Season", @Composable { ShowDetail(hub, TitleRef("tv/1667", "Saturday Night Live", null, null, true, 1975)) {} }),
            Triple("movie", "Cast", @Composable { ShowDetail(hub, TitleRef("movie/120", "The Lord of the Rings: The Fellowship of the Ring", null, null, false, 2001)) {} }),
        )
        for ((name, waitFor, content) in pages) audit(name, waitFor, content)
        // An actor page: Martin Sheen (long character names).
        val f = runCatching { kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(60_000) { hub.filmography(8349) } } }.getOrNull()
        if (f != null) audit("actor", null) { PersonPage(hub, f.person, onOpen = {}, onClose = {}) }
    }

    private fun audit(name: String, waitFor: String?, content: @Composable () -> Unit) {
        val tag = "${name}@${(scale * 100).toInt()}"
        try {
            compose.runOnUiThread { page.value = {} }
            compose.waitForIdle()
            compose.runOnUiThread { page.value = content }
            compose.waitForIdle()
            if (waitFor != null) runCatching {
                compose.waitUntil(60_000) { compose.onAllNodesWithText(waitFor, substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            }.onFailure { println("CLIP $tag: never showed '$waitFor'") }
            Thread.sleep(4000)
            compose.mainClock.advanceTimeBy(3000)
            compose.waitForIdle()
            scan(tag)
            shot(tag)
        } catch (e: Throwable) {
            println("CLIP $tag: failed ${e.javaClass.simpleName}: ${e.message?.take(200)}")
        }
    }

    private fun scan(tag: String) {
        val root = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        val seen = HashSet<String>()
        fun label(n: SemanticsNode): String =
            n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
                ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
                ?: "#${n.id}"
        fun walk(n: SemanticsNode, viewport: Rect?) {
            val dp = compose.density.density
            val pos = n.positionInRoot
            val full = Rect(pos.x, pos.y, pos.x + n.size.width, pos.y + n.size.height)
            val c = n.config
            val scrolls = c.contains(SemanticsProperties.HorizontalScrollAxisRange) || c.contains(SemanticsProperties.VerticalScrollAxisRange)
            if (c.contains(SemanticsActions.GetTextLayoutResult)) {
                val results = mutableListOf<TextLayoutResult>()
                c[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
                results.firstOrNull()?.let { r ->
                    val ell = (0 until r.lineCount).any { r.isLineEllipsized(it) }
                    val kinds = listOfNotNull(
                        if (ell) "ELLIPSIS" else null,
                        if (r.didOverflowWidth) "RUNS-PAST-WIDTH" else null,
                        if (r.didOverflowHeight) "RUNS-PAST-HEIGHT" else null,
                    )
                    if (kinds.isNotEmpty()) {
                        val msg = "CLIP $tag ${kinds.joinToString("+")} '${label(n)}' box=${(n.size.width / dp).toInt()}x${(n.size.height / dp).toInt()}dp lines=${r.lineCount}"
                        if (seen.add(msg)) println(msg)
                    }
                }
            }
            // Cut by a parent's clip: the drawn part is smaller than the node, beyond what a
            // scrolling list's own edge explains.
            if (n.size.width > 0 && n.size.height > 0) {
                val expected = viewport?.let { full.intersect(it) } ?: full
                val got = n.boundsInRoot
                if (!expected.isEmpty && (got.width < expected.width - 1.5f || got.height < expected.height - 1.5f)) {
                    val msg = "CLIP $tag CUT-BY-PARENT '${label(n)}' node=${(full.width / dp).toInt()}x${(full.height / dp).toInt()}dp shown=${(got.width / dp).toInt()}x${(got.height / dp).toInt()}dp"
                    if (seen.add(msg)) println(msg)
                }
            }
            val vp = if (scrolls) n.boundsInRoot.let { b -> viewport?.intersect(b) ?: b } else viewport
            n.children.forEach { walk(it, vp) }
        }
        walk(root, null)
    }

    private fun shot(tag: String) = runCatching {
        val root = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        fun bottom(n: SemanticsNode): Float = maxOf(n.boundsInRoot.bottom, n.children.maxOfOrNull(::bottom) ?: 0f)
        val h = (bottom(root).toInt() + 20).coerceAtMost(root.size.height)
        val view = (compose as? androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>)?.activity?.window?.decorView?.rootView ?: return@runCatching
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        val crop = android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, h.coerceIn(1, bmp.height))
        val small = android.graphics.Bitmap.createScaledBitmap(crop, crop.width / 2, crop.height / 2, true)
        val out = java.io.ByteArrayOutputStream()
        small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, out)
        java.io.File("build/clip-audit").apply { mkdirs() }.resolve("$tag.jpg").writeBytes(out.toByteArray())
        println("IMG $tag ${android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)}")
    }.onFailure { println("CLIP $tag: no picture ($it)") }
}

/** A saved list with long titles and a mix of states, set up before the app starts. */
class ClipAuditApp : TvRemoteApp() {
    override fun onCreate() {
        getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit()
            .putBoolean("setup_done", true).putBoolean("battery_asked", true).commit()
        val shows = listOf(
            "tv/1667" to "Saturday Night Live", "tv/125935" to "Abbott Elementary", "tv/2734" to "Law & Order: Special Victims Unit",
            "tv/107113" to "Only Murders in the Building", "tv/124364" to "From", "tv/59941" to "The Tonight Show Starring Jimmy Fallon",
            "tv/117488" to "Yellowjackets", "tv/66732" to "Stranger Things", "tv/615" to "Futurama", "tv/95396" to "Severance",
            "tv/136315" to "The Bear", "tv/157741" to "Landman", "tv/83867" to "Andor", "tv/2224" to "The Daily Show",
        )
        val movies = listOf("movie/120" to "The Lord of the Rings: The Fellowship of the Ring", "movie/603" to "The Matrix", "movie/1022789" to "Inside Out 2")
        val items = (shows.map { it to true } + movies.map { it to false }).mapIndexed { i, (p, series) ->
            """{"id":"${p.first}","title":${org.json.JSONObject.quote(p.second)},"isSeries":$series,"numbering":1,"addedAt":${1765000000000L + i}}"""
        }.joinToString(",", "[", "]")
        getSharedPreferences("library", Context.MODE_PRIVATE).edit().putString("items", items).commit()
        super.onCreate()
    }
}
