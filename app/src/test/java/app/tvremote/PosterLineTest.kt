package app.tvremote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import app.tvremote.ui.Palette
import app.tvremote.ui.PaidStamp
import app.tvremote.ui.PosterLine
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
 * The one line on a poster's strip, at the narrowest poster there is (a swipe row on a 360dp phone),
 * with the longest things it has to say. Nothing is cut or overlaps at any text size, the check and
 * the $ keep their size, and there's always at least one app.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h1400dp-xhdpi")
class PosterLineTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val apps = listOf("netflix", "hbo", "hulu", "apple", "prime").mapNotNull { id ->
        Services.all.firstOrNull { it.apiId == id }?.let { WatchOption(id, it.displayName, it, "", "subscription", null, included = true) }
    }

    private class Case(val words: String, val short: String = words, val more: String? = null, val moreShort: String? = null, val inList: Boolean = false, val paid: Boolean = false, val apps: Int = 1, val gold: Boolean = false, val moreGold: Boolean = false,
        /** In Continue watching the ring takes 4dp on each side. */
        val ring: Boolean = false)

    private val cases = listOf(
        Case("S22 E10", more = "111 left", moreShort = "111", ring = true), Case("S6 E5", more = "1 left", moreShort = "1", ring = true),
        Case("Jan 24", more = "32 days"), Case("Date TBA", more = "New show", moreShort = "New"),
        Case("10 episodes", "10 eps", "Tomorrow", "Thu"), Case("S12 premiere"), Case("Season 12", "S12", inList = true, apps = 3),
        Case("New show", "New", inList = true), Case("Movie", inList = true, paid = true, apps = 3), Case("2017–2022", "2017–22", inList = true, paid = true), Case("Movie", paid = true, apps = 0),
        Case("Rent now", "Rent", gold = true), Case("Rent now", "Rent", gold = true, inList = true), Case("Rent or buy", "Rent", gold = true, apps = 0), Case("Adventure", inList = true),
        Case("Jan 24", more = "Rent now", moreShort = "Rent", moreGold = true), Case("Jan 24", more = "Rent or buy", moreShort = "Rent", moreGold = true, apps = 0), Case("Rent now", "Rent", more = "Tue", gold = true), Case("Gabriel Iglesias"),
    )

    private fun render(scale: Float) {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                TvRemoteTheme {
                    Column(Modifier.background(Palette.Background).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        cases.forEachIndexed { i, c ->
                            PosterLine(
                                c.words, Modifier.width(if (c.ring) 83.dp else 91.dp).testTag("line-$i"), short = c.short, more = c.more, moreShort = c.moreShort, apps = apps.take(c.apps),
                                gold = c.gold, moreGold = c.moreGold, inList = c.inList, paidKnown = c.paid, paid = if (c.paid) ({ PaidStamp(inFoot = true) }) else null,
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals("", compose.cutText("line@$scale").joinToString("\n"))
        val dp = compose.density.density
        fun boxes(what: String) = compose.onAllNodesWithContentDescription(what, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        val logos = compose.onAllNodesWithTag("app", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        val checks = boxes("In My List")
        val coins = boxes("Rent or buy")
        assertEquals(cases.count { it.inList }, checks.size)
        assertEquals(cases.count { it.paid }, coins.size)
        // Pay now, then the app: the arrow is between them, only where there's an app to go to.
        val arrows = boxes("then on")
        assertTrue("arrows at $scale: ${arrows.size}", arrows.size in cases.count { it.apps > 0 && (it.gold || it.moreGold) }..cases.count { it.apps > 0 && (it.gold || it.moreGold || it.paid) })
        for (a in arrows) assertTrue("no app after the arrow at $scale", logos.any { it.left >= a.right && it.center.y in a.top..a.bottom })
        // The icon inside the green dot is 70% of 16dp.
        for (b in checks) assertTrue("the check is shrunk at $scale: ${b.width / dp}dp", b.width / dp > 10.5f)
        for (b in coins + logos) assertEquals("a mark is shrunk at $scale", 16f, b.width / dp, 0.6f)
        cases.forEachIndexed { i, c ->
            val line = compose.onNodeWithTag("line-$i", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val mine = (logos + checks + coins).filter { it.top >= line.top - 1 && it.bottom <= line.bottom + 1 }
            for (m in mine) assertTrue("a mark is outside line $i at $scale: $m vs $line", m.left >= line.left && m.right <= line.right + 1)
            if (c.apps > 0) assertTrue("no app on line $i at $scale", logos.any { it.top >= line.top - 1 && it.bottom <= line.bottom + 1 })
            if (scale == 1f) assertEquals("line $i is one line", 16f, line.height / dp, 0.6f)
        }
    }

    /** Every line is the same size, unless its words don't fit; then nothing is left out until it can't be helped. */
    @Test fun oneSizeForAll() {
        val same = listOf("Rent now" to null, "Season 12" to null, "New show" to null, "5 seasons" to null, "2h 47m" to null, "S5 E3" to "10 left", "S1 E4" to "14 left", "Jan 4" to "12 days")
        compose.setContent {
            TvRemoteTheme {
                Column {
                    same.forEach { (w, m) -> PosterLine(w, Modifier.width(99.dp), more = m, apps = apps.take(1), gold = w == "Rent now") }
                    PosterLine("S22 E10", Modifier.width(91.dp).testTag("long"), more = "111 left", moreShort = "111", apps = apps.take(1))
                }
            }
        }
        compose.waitForIdle()
        fun size(text: String): Float {
            val out = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(out)
            return out.first().layoutInput.style.fontSize.value
        }
        assertEquals(same.associateWith { 11f }, same.associateWith { size(it.first) })
        assertEquals(size("S22 E10"), size("111 left"), 0f)
        assertTrue("a long line gets smaller, but not tiny: ${size("111 left")}", size("111 left") in 8f..10.5f)
    }

    @Test fun normalText() = render(1.0f)
    @Test fun largerText() = render(1.3f)
    @Test fun largestText() = render(2.0f)
}
