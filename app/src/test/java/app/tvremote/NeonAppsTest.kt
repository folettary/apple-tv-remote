package app.tvremote

import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Services
import app.tvremote.ui.Guard
import app.tvremote.ui.MainActivity
import app.tvremote.ui.NeonApps
import app.tvremote.ui.PadLitLogo
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.flickerOff
import app.tvremote.ui.flickerOn
import app.tvremote.ui.neonPlan
import app.tvremote.ui.neonRows
import app.tvremote.ui.padLogo
import app.tvremote.ui.padLogoSpot
import app.tvremote.ui.signLogo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Apps button's neon signs, against a Roku that really answers: what it was told is what the app would do to yours. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h860dp", application = HouseApp::class)
class NeonAppsTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val tvs = RoomHouseTest.Tvs()
    @get:Rule(order = 2) val compose = createAndroidComposeRule<MainActivity>()
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub

    @Before fun atHome() { hub.pretendAt("home", true) }
    @After fun down() { NeonApps.up.value = false; NeonApps.opening.value = null; Guard.pending.value = null; hub.launches.dismiss() }

    private fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(what: String, until: () -> Boolean) =
        runCatching { compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); until() } }.onFailure { throw AssertionError("Never happened: $what (told ${tvs.bed.told}, opening ${NeonApps.opening.value?.name}, asking ${Guard.pending.value?.action})", it) }

    private fun openSigns() {
        compose.waitForIdle()
        compose.onNode(hasContentDescription("Apps") and hasClickAction()).performClick()
        compose.waitForIdle()
        assertTrue("the signs are up", shows("neon") && shows("sign-netflix"))
    }

    private fun tap(sign: String) = compose.onNode(hasClickAction() and hasAnyAncestor(hasTestTag("sign-$sign"))).performClick()
    private fun launched(id: String) = tvs.bed.told.any { it.startsWith("/launch/$id") }

    @Test fun aSignOpensItsAppAndThePadSaysSo() {
        openSigns()
        compose.mainClock.autoAdvance = false
        tap("disney")
        var flew = false
        // Frame by frame, so the flight is seen, while the Roku answers on its own time.
        wait("the logo is off to the pad") { compose.mainClock.advanceTimeBy(32); flew = flew || shows("neon-flight"); flew }
        compose.mainClock.autoAdvance = true
        wait("the wall is gone") { !shows("neon") }
        assertTrue("Disney+ was opened: ${tvs.bed.told}", launched("291097"))
        assertTrue("and the pad shows its logo", shows("pad-app-logo"))
        assertEquals("only that", 1, tvs.bed.told.count { it.startsWith("/launch/") })
    }

    @Test fun somethingPlayingAsksFirst() {
        tvs.bed.app = "12" to "Netflix"
        compose.waitForIdle()
        wait("the pad knows something plays") { hub.nowPlaying.value != null }
        openSigns()
        val on = compose.onNode(hasClickAction() and hasAnyAncestor(hasTestTag("sign-netflix"))).fetchSemanticsNode()
        assertEquals("On now", on.config.getOrNull(SemanticsProperties.StateDescription))
        tap("disney")
        wait("it asks") { Guard.pending.value != null }
        wait("and the wall steps aside") { !shows("neon") }
        assertFalse("nothing opened yet", launched("291097"))
        assertNull("and the pad doesn't claim it did", NeonApps.opening.value)
        val ask = Guard.pending.value!!
        compose.runOnUiThread { Guard.pending.value = null; ask.run() }
        wait("a yes opens it") { launched("291097") }
        assertNotNull(NeonApps.opening.value)
    }

    @Test fun lookingChangesNothing() {
        openSigns()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        wait("Back puts it away") { !shows("neon") }
        openSigns()
        compose.onNodeWithTag("neon").performTouchInput { down(Offset(width / 2f, 60.dp.toPx())); up() }
        wait("so does the dimmed remote") { !shows("neon") }
        openSigns()
        compose.onNodeWithTag("sign-netflix").performTouchInput { down(center); repeat(12) { moveBy(Offset(0f, 20.dp.toPx())) }; up() }
        wait("and pulling it down, even by a sign") { !shows("neon") }
        assertFalse(tvs.bed.told.any { it.startsWith("/launch/") || it.startsWith("/keypress/") })
        assertNull(NeonApps.opening.value)
    }

    @Test fun everyOtherAppIsOneTapAway() {
        openSigns()
        compose.onNode(hasText("All Roku apps") and hasClickAction()).performClick()
        wait("the TV's own list") { compose.onAllNodes(hasText("Disney Plus") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertTrue("Back goes to the signs first", shows("neon") && !shows("all-apps"))
        compose.onNode(hasText("All Roku apps") and hasClickAction()).performClick()
        wait("the list again") { compose.onAllNodes(hasText("Disney Plus") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Disney Plus") and hasClickAction()).performClick()
        wait("it opens") { launched("291097") }
        wait("and the wall is gone") { !shows("neon") }
    }

    @Test fun aRefusalGivesThePadBack() {
        openSigns()
        // Not installed on this Roku.
        tap("peacock")
        wait("the wall is gone") { !shows("neon") }
        wait("the pad stops saying it opens") { NeonApps.opening.value == null }
        assertFalse(tvs.bed.told.any { it.startsWith("/launch/") })
    }
}

/** Where the signs hang, for any number of apps on any phone, and the light. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w800dp-h1000dp")
class NeonPlanTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun everyAppHasASignOfItsOwn() {
        for (n in 0..14) for (w in listOf(320f, 360f, 411f, 600f, 900f)) for (h in listOf(560f, 700f, 915f)) {
            val foot = 66f + 48f
            val plan = neonPlan(n, w, h * 0.8f, foot, 1f)
            val at = "$n apps on ${w.toInt()}x${h.toInt()}"
            assertEquals(at, n, neonRows(n).sum())
            assertEquals(at, n, plan.signs.size)
            assertTrue("$at: the wall fits (${plan.height})", plan.height <= h * 0.8f + 0.5f || n > 10)
            plan.signs.forEachIndexed { i, a ->
                assertTrue("$at: sign $i $a on the wall", a.left >= 15f && a.right <= w - 15f && a.top >= 30f && a.bottom < plan.street)
                if (n <= 10) assertTrue("$at: sign $i $a is easy to hit", a.width >= 76f && a.height >= 34f)
                plan.signs.drop(i + 1).forEach { b -> assertFalse("$at: $a over $b", a.inflate(5f).overlaps(b)) }
            }
        }
    }

    @Test fun logosStayInsideTheirSigns() {
        for (svc in Services.all) for (n in 1..10) for (sign in neonPlan(n, 360f, 600f, 114f, 1f).signs) {
            val l = signLogo(sign, padLogo(svc)!!, 1f)
            assertTrue("${svc.apiId}: $l in $sign", l.left >= sign.left + 10 && l.right <= sign.right - 10 && l.top >= sign.top + 4 && l.bottom <= sign.bottom - 4)
        }
    }

    @Test fun theFlightEndsWhereThePadPutsTheLogo() {
        val pads = listOf(371f to 330f, 371f to 408f, 320f to 240f)
        compose.setContent {
            TvRemoteTheme {
                androidx.compose.foundation.layout.Column {
                    pads.forEachIndexed { i, (w, h) -> Box(Modifier.size(w.dp, (h / 2).dp)) { PadLitLogo("Disney+", Services.byApiId("disney"), 0f, "logo$i") } }
                }
            }
        }
        val u = compose.density.density
        var top = 0f
        pads.forEachIndexed { i, (w, h) ->
            val want = padLogoSpot(padLogo(Services.byApiId("disney"))!!, w, h / 2).let { Rect(it.left * u, it.top * u + top, it.right * u, it.bottom * u + top) }
            val got = compose.onNodeWithTag("logo$i").fetchSemanticsNode().boundsInRoot
            assertEquals("pad $i x", want.center.x, got.center.x, 1.5f); assertEquals("pad $i y", want.center.y, got.center.y, 1.5f)
            assertEquals("pad $i width", want.width, got.width, 2f)
            top += h / 2 * u
        }
    }

    @Test fun tubesStartDarkAndEndSteady() {
        assertEquals(0f, flickerOn(-1f), 0f); assertEquals(0f, flickerOn(0f), 0f); assertEquals(1f, flickerOn(1f), 0f); assertEquals(1f, flickerOn(9f), 0f)
        assertEquals(1f, flickerOff(-1f), 0f); assertEquals(0f, flickerOff(1f), 0f); assertEquals(0f, flickerOff(9f), 0f)
        for (i in 0..100) { assertTrue(flickerOn(i / 100f) in 0f..1f); assertTrue(flickerOff(i / 100f) in 0f..1f) }
    }
}
