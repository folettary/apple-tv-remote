package app.tvremote

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import app.tvremote.ui.LibraryScreen
import app.tvremote.ui.LocalRevealCapMs
import app.tvremote.ui.WatchScreen
import app.tvremote.ui.PersonPage
import app.tvremote.ui.ShowDetail
import app.tvremote.ui.TitleRef
import app.tvremote.ui.TvRemoteTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Nothing on a page may jump while it loads. Opens real title and actor pages cold (live TMDB,
 * nothing cached) and checks two things:
 * - Once the page has revealed its content, no section moves again (nothing pops in above it).
 * - Each section starts where its loading skeleton was (within [SkeletonSlackDp]).
 * Pictures of the skeleton, the reveal and the final page go to build/loading-frames and the log.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h3000dp-xhdpi")
class LoadingJumpTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    @Test fun streamingShow() = checkTitle("strangerthings", TitleRef("tv/66732", "Stranger Things", null, null, true, 2016))
    @Test fun channelShow() = checkTitle("from", TitleRef("tv/124364", "From", null, null, true, 2022))
    @Test fun movie() = checkTitle("matrix", TitleRef("movie/603", "The Matrix", null, null, false, 1999))

    @Test fun actor() {
        val f = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(60_000) { app.hub.filmography(6384) } }!!
        // Forget it again, so the page loads it cold like a first visit.
        runCatching { app.hub.javaClass.getDeclaredField("filmographyCache").apply { isAccessible = true }.get(app.hub).let { (it as? MutableMap<*, *>)?.clear() } }
        check("actor") { PersonPage(app.hub, f.person, onOpen = {}, onClose = {}) }
    }

    /** My List from a cold start (nothing saved from last time): sections stay put once it shows. */
    @Test @Config(application = ClipGuardApp::class) fun myList() {
        check("mylist") { LibraryScreen(app.hub) {} }
    }

    /** Discover's first grid: lands where its skeleton was and doesn't move after. */
    @Test fun discover() = check("discover") { WatchScreen(app.hub) {} }

    private fun checkTitle(name: String, ref: TitleRef) = check(name) { ShowDetail(app.hub, ref) {} }

    private val sections = SemanticsMatcher("a page section") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("section:") == true }

    private fun tops(): Map<String, Float> {
        val dp = compose.density.density
        return compose.onAllNodes(sections, useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNull { node ->
                val bounds = node.boundsInRoot
                // My List keeps adjacent tabs composed. Their clipped headings can share a tag
                // with a visible heading and would otherwise overwrite its position.
                if (bounds.width <= 0f || bounds.height <= 0f) null
                else node.config[SemanticsProperties.TestTag].removePrefix("section:") to bounds.top / dp
            }.toMap()
    }

    private fun isOpen() = compose.onAllNodesWithTag("reveal:open", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()


    // PROBE (audit only): who keeps changing state while the page should be idle.
    private val probeCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    @Volatile private var probing = false
    @Volatile private var current = ""
    private fun startProbe(name: String) {
        current = name
        androidx.compose.runtime.snapshots.Snapshot.registerApplyObserver { changed, _ ->
            if (!probing) return@registerApplyObserver
            val where = Thread.currentThread().stackTrace.firstOrNull { it.className.startsWith("app.tvremote") && !it.className.contains("LoadingJumpTest") }?.toString() ?: "?"
            for (o in changed) {
                val k = "APPLY ${o.javaClass.simpleName}=${o.toString().take(140)} @ $where"
                probeCounts.merge(k, 1, Int::plus)
            }
        }
        androidx.compose.runtime.snapshots.Snapshot.registerGlobalWriteObserver { o ->
            if (!probing) return@registerGlobalWriteObserver
            val st = Thread.currentThread().stackTrace.filter { it.className.startsWith("app.tvremote") && !it.className.contains("LoadingJumpTest") }.take(4).joinToString(" < ")
            probeCounts.merge("WRITE[${Thread.currentThread().name.take(30)}] ${o.toString().take(120)} @ $st", 1, Int::plus)
        }
        Thread {
            while (true) {
                Thread.sleep(5000)
                if (!probing) continue
                val top = probeCounts.entries.sortedByDescending { it.value }.take(12)
                println("PROBE $name ${top.sumOf { it.value }} changes in 5s")
                top.forEach { println("PROBE   ${it.value}x ${it.key.replace("\n", " ")}") }
                if (top.isEmpty() && name == current) {
                    val seen = HashMap<String, Int>()
                    repeat(40) {
                        Thread.getAllStackTraces().entries.firstOrNull { it.key.name.contains("Main Thread") }?.value
                            ?.take(18)?.joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                            ?.let { st -> seen.merge(st, 1, Int::plus) }
                        Thread.sleep(25)
                    }
                    seen.entries.sortedByDescending { it.value }.take(4).forEach { println("PROBE   MAIN ${it.value}/40 ${it.key}") }
                    runCatching {
                        val q = android.os.Looper.getMainLooper().queue
                        var m = q.javaClass.getDeclaredField("mMessages").apply { isAccessible = true }.get(q) as android.os.Message?
                        var n = 0
                        val now = android.os.SystemClock.uptimeMillis()
                        while (m != null && n < 12) { println("PROBE   QUEUE when+${m.`when` - now} ${m}"); m = m.javaClass.getDeclaredField("next").apply { isAccessible = true }.get(m) as android.os.Message?; n++ }
                        println("PROBE   QUEUE shown $n")
                    }.onFailure { println("PROBE   QUEUE ? $it") }
                }
                probeCounts.clear()
            }
        }.apply { isDaemon = true }.start()
    }
    private fun check(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        startProbe(name)
        org.robolectric.shadows.ShadowLog.stream = System.out
        compose.setContent {
            // Held until everything is in, however slow CI's network is: the check is about where
            // things land, not how fast.
            CompositionLocalProvider(LocalRevealCapMs provides 120_000L) { TvRemoteTheme { content() } }
        }
        compose.waitForIdle()
        val skeleton = tops()
        println("JUMP $name skeleton: $skeleton (open=${isOpen()})")
        shot("$name-1-skeleton")

        compose.waitUntil(120_000) { isOpen() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        val revealed = tops()
        println("JUMP $name revealed: $revealed")
        probing = true
        shot("$name-2-revealed")

        // Late answers (prices, run years, pictures) must not move anything.
        val problems = mutableListOf<String>()
        repeat(12) {
            Thread.sleep(500)
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()
            val now = tops()
            for ((k, top) in revealed) {
                val t = now[k] ?: continue
                if (kotlin.math.abs(t - top) > 2f) {
                    val msg = "$name: '$k' moved ${"%.0f".format(t - top)}dp after the page was shown"
                    if (msg !in problems) { problems += msg; println("JUMP $msg") }
                }
            }
        }
        val final = tops()
        shot("$name-3-final")
        for ((k, top) in skeleton) {
            val t = final[k] ?: continue
            val d = t - top
            println("JUMP $name '$k' skeleton→final ${"%.0f".format(d)}dp")
            if (kotlin.math.abs(d) > SkeletonSlackDp) problems += "$name: '$k' starts ${"%.0f".format(d)}dp away from its skeleton"
        }
        assertTrue("Loading jumps:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    private fun shot(tag: String) = runCatching {
        val root = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        fun bottom(n: androidx.compose.ui.semantics.SemanticsNode): Float = maxOf(n.boundsInRoot.bottom, n.children.maxOfOrNull(::bottom) ?: 0f)
        val h = (bottom(root).toInt() + 20).coerceAtMost(root.size.height).coerceAtMost((1600 * compose.density.density).toInt())
        val view = (compose as? androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>)?.activity?.window?.decorView?.rootView ?: return@runCatching
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        val crop = android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, h.coerceIn(1, bmp.height))
        val small = android.graphics.Bitmap.createScaledBitmap(crop, crop.width / 2, crop.height / 2, true)
        val out = java.io.ByteArrayOutputStream()
        small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, out)
        java.io.File("build/loading-frames").apply { mkdirs() }.resolve("$tag.jpg").writeBytes(out.toByteArray())
        println("IMG $tag ${android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)}")
    }.onFailure { println("JUMP $tag: no picture ($it)") }

    private companion object {
        /** A skeleton can't know how many lines a name wraps to; more than this is a missing or misplaced spot. */
        const val SkeletonSlackDp = 24f
    }
}
