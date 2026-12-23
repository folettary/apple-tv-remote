package app.tvremote

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import app.tvremote.devices.EpisodeItem
import app.tvremote.ui.Palette
import app.tvremote.ui.ShowDetail
import app.tvremote.ui.TitleRef
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.appWords
import app.tvremote.ui.episodeWords
import app.tvremote.ui.usualApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

private fun on(id: String) = Services.byApiId(id)!!.let { WatchOption(it.apiId, it.displayName, it, "https://example.com/$id", "subscription", null, true) }

/**
 * The title page's episode list as a line of light: what each row says, where the light stops, and
 * that nothing in it is cut off. Offline. Set LINE_SHOTS to a folder to get pictures, and LINE_ART
 * to a folder of posters and stills to have them in.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp-xhdpi", application = EpisodeLineApp::class)
class EpisodeLineTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()

    private fun open(k: String, title: String, scale: Float = 1f) {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                TvRemoteTheme { Box(Modifier.background(Palette.Background)) { ShowDetail(app.hub, TitleRef("tv/$k", title, null, art("$k-poster"), true, 2024)) {} } }
            }
        }
        compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); compose.onAllNodesWithTag("number:1", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        settle()
    }

    private fun settle() { repeat(10) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(200) }; compose.waitForIdle() }

    private fun number(n: Int) = compose.onNodeWithTag("number:$n", useUnmergedTree = true)
    private fun says(n: Int) = number(n).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
    private fun shown(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes()

    @Test fun tickingANumberMovesOnToTheNextEpisode() {
        open("severance", "Severance")
        shot("midway")
        assertEquals("Episode 4, watched", says(4))
        assertEquals("Episode 5, not watched", says(5))
        assertTrue("the next one is open", shown("What happens in 5").isNotEmpty())
        assertTrue("the others are closed", shown("What happens in 6").isEmpty())
        number(5).performClick()
        settle()
        shot("ticked")
        assertEquals("Episode 5, watched", says(5))
        assertTrue("and now it's the one after", shown("What happens in 6").isNotEmpty() && shown("What happens in 5").isEmpty())
        number(5).performClick()
        settle()
        assertEquals("tapping again takes it back", "Episode 5, not watched", says(5))
    }

    @Test fun skippingAheadOffersTheOnesBefore() {
        open("severance", "Severance")
        number(7).performClick()
        settle()
        shot("offer", 2)
        compose.onAllNodesWithText("Mark").onFirst().performClick()
        settle()
        assertEquals("Episode 6, watched", says(6))
    }

    @Test fun aSeasonThatIsntOutLeadsWithItsDates() {
        open("potter", "Harry Potter")
        shot("not-out")
        assertEquals("nothing to tick", "Episode 1", says(1))
        assertEquals("both that come out together", 2, shown("5 days").size)
        assertTrue(shown("Episode 3").isNotEmpty())
    }

    @Test fun airingWithTheNextOneDated() {
        open("abbott", "Abbott Elementary")
        shot("airing")
        assertTrue(shown("21 days").isNotEmpty())
    }

    @Test fun nothingIsCutOffAtAnyTextSize() {
        val scale = androidx.compose.runtime.mutableFloatStateOf(1f)
        val which = androidx.compose.runtime.mutableStateOf("severance")
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale.floatValue)) {
                TvRemoteTheme { androidx.compose.runtime.key(which.value) { ShowDetail(app.hub, TitleRef("tv/${which.value}", "Show", null, null, true, 2024)) {} } }
            }
        }
        val problems = mutableListOf<String>()
        for (k in listOf("severance", "potter", "abbott", "long")) for (s in listOf(1f, 1.3f, 2f)) {
            which.value = k; scale.floatValue = s
            compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); compose.onAllNodesWithTag("section:episodes", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            settle()
            shot("text-$k-$s")
            problems += compose.cutText("$k at $s")
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun ep(title: String, date: LocalDate?, vararg o: WatchOption, minutes: Int? = null) = EpisodeItem(1, 3, title, date, o.toList(), minutes = minutes)

    @Test fun whatARowSays() {
        val old = LocalDate.of(2020, 1, 30)
        episodeWords(ep("Who Is Alive?", old, on("apple"), minutes = 57), null).let {
            assertEquals("Who Is Alive?", it.head); assertEquals("E3 · Jan 30, 2020 · 57\u00A0min", it.sub); assertEquals(null, it.wait)
        }
        assertEquals("Episode 3 · 1h\u00A020m · Netflix", episodeWords(ep("Episode 3", old, on("netflix"), minutes = 80), "Netflix").sub)
        val soon = LocalDate.now().plusDays(9)
        episodeWords(ep("Episode 3", soon), null).let { assertEquals("Episode 3", it.sub); assertEquals("9 days", it.wait) }
        assertEquals("Tomorrow says it all", null, episodeWords(ep("Episode 3", LocalDate.now().plusDays(1)), null).wait)
        episodeWords(ep("Episode 3", null), null).let { assertEquals("Episode 3", it.head); assertEquals("E3 · No date yet", it.sub) }
    }

    @Test fun theAppIsNamedOnlyWhenItsAnotherOne() {
        val old = LocalDate.of(2020, 1, 30)
        val n = ep("A", old, on("netflix")); val p = ep("B", old, on("prime")); val rent = ep("C", old, on("prime").copy(kind = "rent", included = false))
        assertEquals("Netflix", usualApp(listOf(n, n, p)))
        assertEquals(null, appWords(n, "Netflix"))
        assertEquals(p.options[0].serviceName, appWords(p, "Netflix"))
        assertTrue(appWords(rent, p.options[0].serviceName)!!.startsWith(p.options[0].serviceName + " · "))
        assertTrue(appWords(ep("D", old, on("prime").copy(channel = "MGM+")), p.options[0].serviceName)!!.endsWith("MGM+"))
    }

    private fun shot(name: String, settles: Int = 6) {
        val dir = System.getenv("LINE_SHOTS") ?: return
        val v = compose.activity.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        // A picture's fade starts at its first drawing: the last copy counts.
        repeat(settles) { settle(); compose.runOnUiThread { v.draw(android.graphics.Canvas(b)) } }
        java.io.File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}

private fun art(key: String) = System.getenv("LINE_ART")?.let { "file://$it/$key.jpg" }

/** Four shows, set up before the app starts: midway, not out yet, airing, and one with long names, no pictures and mixed apps. */
class EpisodeLineApp : TvRemoteApp() {
    override fun onCreate() {
        getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit().putBoolean("setup_done", true).putBoolean("battery_asked", true).commit()
        val today = LocalDate.now()
        val items = mutableListOf<String>()
        val shows = mutableListOf<Triple<String, String, List<EpisodeItem>>>()
        fun save(k: String, title: String, season: Int, seen: Int, eps: List<EpisodeItem>) {
            shows += Triple("tv/$k", title, eps)
            val watched = (1..seen).joinToString(",") { "\"${EpisodeItem.key(season, it)}\"" }
            items += """{"id":"tv/$k","title":"$title","isSeries":true,"numbering":1,"addedAt":${1765000000000L - items.size}${art("$k-poster")?.let { ",\"poster\":\"$it\"" } ?: ""},"watched":[$watched]}"""
        }
        val names = listOf("Hello, Ms. Cobel", "Goodbye, Mrs. Selvig", "Who Is Alive?", "Woe's Hollow", "Trojan's Horse", "Attila", "Chikhai Bardo", "Sweet Vitriol", "The After Hours", "Cold Harbor")
        save("severance", "Severance", 2, 4, names.mapIndexed { i, t ->
            EpisodeItem(2, i + 1, t, today.minusDays(700L - i * 7), listOf(on("apple")), summary = "What happens in ${i + 1}", still = art("sv${i + 1}"), minutes = 50 + i * 3)
        })
        save("potter", "Harry Potter", 1, 0, listOf(5L, 5L, 11L, 18L, 25L, 32L, 39L, 46L).mapIndexed { i, d -> EpisodeItem(1, i + 1, "Episode ${i + 1}", today.plusDays(d), emptyList()) })
        val abbott = listOf("Jungle Classroom", "Check-Ins", "Tryouts", "Halloween Party", "Courtney", "Competition", "One Hundred", "Parents")
        save("abbott", "Abbott Elementary", 6, 6, abbott.mapIndexed { i, t ->
            EpisodeItem(6, i + 1, t, today.minusDays(60L - i * 7), listOf(on("disney")), summary = "What happens in ${i + 1}", still = art("ab${i + 1}"), minutes = 22)
        } + EpisodeItem(6, 9, "Viral", today.plusDays(21), emptyList()) + EpisodeItem(6, 10, "Episode 10", null, emptyList()))
        save("long", "Long names", 1, 1, listOf(
            EpisodeItem(1, 1, "Chapter One: The Vanishing of Will Byers", today.minusDays(900), listOf(on("netflix")), minutes = 49),
            EpisodeItem(1, 2, "The Return of the King of the Hill Country Fair", today.minusDays(3), listOf(on("prime").copy(channel = "MGM+")), summary = "Things happen.", minutes = 80),
            EpisodeItem(1, 1103, "Supercalifragilistic", today.minusDays(800), listOf(on("netflix"), on("prime").copy(kind = "rent", included = false))),
            EpisodeItem(1, 1104, "Rented", today.minusDays(800), listOf(on("prime").copy(kind = "rent", included = false))),
        ))
        getSharedPreferences("library", Context.MODE_PRIVATE).edit().putString("items", items.joinToString(",", "[", "]")).commit()
        super.onCreate()
        shows.forEach { (id, t, eps) -> hub.library.pretendEpisodes(id, t, eps) }
    }
}
