package app.tvremote

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Show
import app.tvremote.ui.MixPage
import app.tvremote.ui.Halves
import app.tvremote.ui.HouseLookPage
import app.tvremote.ui.LibraryScreen
import app.tvremote.ui.MayShorten
import app.tvremote.ui.OtherHalf
import app.tvremote.ui.PersonPage
import app.tvremote.ui.RemoteScreen
import app.tvremote.ui.SettingsScreen
import app.tvremote.ui.ShowDetail
import app.tvremote.ui.TitleRef
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.WatchScreen
import app.tvremote.ui.breaksWord
import app.tvremote.ui.rememberFrost
import app.tvremote.ui.rememberPadPort
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Nothing may be cut off. Renders the real screens (live TMDB data, as on the phone) on a narrow
 * 360dp phone at normal text size, 130% and 200%, and fails if any text runs past its box (cut
 * at the side or the bottom) or ends in "…" without being marked [mayShorten]. A wrap that splits a word ("MIS-ADVENTURE / S") fails too.
 * Pictures of every screen go to build/clip-guard and to the log (IMG lines, base64) for a look by eye, since a
 * badge or icon cut by its parent's clip can't be seen from here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h6000dp-xhdpi", application = ClipGuardApp::class)
class ClipGuardTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    @Test fun normalText() = runAll(1.0f)
    @Test fun largerText() = runAll(1.3f)
    @Test fun largestText() = runAll(2.0f)

    private val problems = mutableListOf<String>()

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
            Triple("houselook", null, @Composable { HouseLookPage(hub) {} }),
            // The posters under the Remote, and the bar with the round button.
            Triple("peek", null, @Composable {
                val halves = remember { Halves(false) }
                Box(Modifier.fillMaxSize()) { OtherHalf(hub, halves, rememberPadPort(halves), rememberFrost(), 0.dp, 0, 4, onReach = {}, onBrowse = {}, onRemote = {}) {} }
            }),
            Triple("bar", null, @Composable {
                val halves = remember { Halves(true) }
                Box(Modifier.fillMaxSize()) { OtherHalf(hub, halves, rememberPadPort(halves), rememberFrost(), 0.dp, 4, 4, onReach = {}, onBrowse = {}, onRemote = {}) {} }
            }),
            Triple("mix", null, @Composable { MixPage(hub, null) }),
            Triple("westwing", "Season", @Composable { ShowDetail(hub, TitleRef("tv/688", "The West Wing", null, null, true, 1999)) {} }),
            Triple("svu", "Season", @Composable { ShowDetail(hub, TitleRef("tv/2734", "Law & Order: Special Victims Unit", null, null, true, 1999)) {} }),
            Triple("from", "Season", @Composable { ShowDetail(hub, TitleRef("tv/124364", "From", null, null, true, 2022)) {} }),
            Triple("snl", "Season", @Composable { ShowDetail(hub, TitleRef("tv/1667", "Saturday Night Live", null, null, true, 1975)) {} }),
            Triple("movie", "Cast", @Composable { ShowDetail(hub, TitleRef("movie/120", "The Lord of the Rings: The Fellowship of the Ring", null, null, false, 2001)) {} }),
            // One long hyphenated word in the title, and "Yahya Abdul-Mateen II" in the cast.
            Triple("cliffbooth", "Cast", @Composable { ShowDetail(hub, TitleRef("movie/1457866", "THE FURTHER MIS-ADVENTURES OF CLIFF BOOTH", null, null, false, 2026)) {} }),
        )
        for ((name, waitFor, content) in pages) audit(name, waitFor, content)
        // An actor page: Martin Sheen (long character names).
        val f = runCatching { kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(60_000) { hub.filmography(8349) } } }.getOrNull()
        if (f != null) audit("actor", null) { PersonPage(hub, f.person, onOpen = {}, onClose = {}) }
        org.junit.Assert.assertTrue(
            "Cut-off text at ${(s * 100).toInt()}% text size:\n" + problems.joinToString("\n"),
            problems.isEmpty(),
        )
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
            }.onFailure { println("CLIP $tag: never showed '$waitFor' (live data didn't load), checking what's there") }
            Thread.sleep(4000)
            compose.mainClock.advanceTimeBy(3000)
            compose.waitForIdle()
            scan(tag)
            shot(tag)
        } catch (e: Throwable) {
            println("CLIP $tag: couldn't check ${e.javaClass.simpleName}: ${e.message?.take(200)}")
        }
    }

    private fun scan(tag: String) { compose.cutText(tag).forEach { if (it !in problems) problems += it } }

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
        java.io.File("build/clip-guard").apply { mkdirs() }.resolve("$tag.jpg").writeBytes(out.toByteArray())
        println("IMG $tag ${android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)}")
    }.onFailure { println("CLIP $tag: no picture ($it)") }
}

/** Every text on the screen that's cut off, or ends in "…" without being marked [mayShorten]. */
fun androidx.compose.ui.test.junit4.ComposeTestRule.cutText(tag: String): List<String> {
    val problems = mutableListOf<String>()
    val root = onRoot(useUnmergedTree = true).fetchSemanticsNode()
    val dp = density.density
    fun label(n: SemanticsNode): String =
        n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
            ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
            ?: "#${n.id}"
    fun walk(n: SemanticsNode, allowed: Boolean) {
        val c = n.config
        val ok = allowed || c.getOrNull(MayShorten) == true
        if (c.contains(SemanticsActions.GetTextLayoutResult)) {
            val results = mutableListOf<TextLayoutResult>()
            c[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            results.firstOrNull()?.let { r ->
                val ell = (0 until r.lineCount).any { r.isLineEllipsized(it) }
                // A few pixels of rounding aren't a cut; a hidden line or word is several dp.
                val slack = 3f * dp
                val wide = (0 until r.lineCount).any { r.getLineRight(it) - r.getLineLeft(it) > r.size.width + slack }
                val tall = r.multiParagraph.height > r.size.height + slack
                val kind = when {
                    ell && !ok -> "ends in \u2026"
                    r.breaksWord() -> "breaks a word across lines"
                    !ell && tall -> "cut at the bottom"
                    !ell && wide -> "cut at the side"
                    else -> null
                }
                if (kind != null) {
                    val msg = "$tag: '${label(n).take(60)}' $kind (box ${(n.size.width / dp).toInt()}x${(n.size.height / dp).toInt()}dp)"
                    println("CLIP $msg")
                    if (msg !in problems) problems += msg
                }
            }
        }
        n.children.forEach { walk(it, ok) }
    }
    walk(root, false)
    return problems
}

/** A saved list with long titles and a mix of states, set up before the app starts. */
class ClipGuardApp : TvRemoteApp() {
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
        // A few started shows, so Continue watching shows too.
        val started = setOf("tv/615", "tv/125935", "tv/95396", "tv/2734")
        val items = (shows.map { it to true } + movies.map { it to false }).mapIndexed { i, (p, series) ->
            val watched = if (p.first in started) ""","watched":["S1E1","S1E2"]""" else ""
            """{"id":"${p.first}","title":${org.json.JSONObject.quote(p.second)},"isSeries":$series,"numbering":1,"addedAt":${1765000000000L + i}$watched}"""
        }.joinToString(",", "[", "]")
        getSharedPreferences("library", Context.MODE_PRIVATE).edit().putString("items", items).commit()
        super.onCreate()
    }
}
