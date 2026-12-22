package app.tvremote

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.tvremote.devices.Presses
import app.tvremote.ui.ACT_MS
import app.tvremote.ui.AppIcons
import app.tvremote.ui.KeyLight
import app.tvremote.ui.LightBoard
import app.tvremote.ui.LitRemote
import app.tvremote.ui.LocalLightBoard
import app.tvremote.ui.Palette
import app.tvremote.ui.RemoteButton
import app.tvremote.ui.Rocker
import app.tvremote.ui.RockerLabel
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.asLight
import app.tvremote.ui.pose
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import java.io.IOException
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Backlit keys inside the remotes' side-swiping pager, where Android holds back a press until it's
 * sure you aren't swiping: the key must react anyway, and what it sends must stay exactly as before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi", application = StartingPadApp::class)
class BacklitTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private lateinit var board: LightBoard
    private lateinit var pager: PagerState
    private var backs = 0
    private var longs = 0
    private var ups = 0
    private var onBack: () -> Unit = {}

    private fun remote() {
        compose.setContent {
            TvRemoteTheme {
                pager = rememberPagerState { 2 }
                HorizontalPager(pager) { page ->
                    LitRemote(Modifier.fillMaxSize()) {
                        if (page == 0) {
                            board = LocalLightBoard.current!!
                            Row {
                                RemoteButton(AppIcons.ArrowBackIos, "Back", onLongClick = { longs++ }) { backs++; onBack() }
                                RemoteButton(AppIcons.Tv, "Home") { }
                                Rocker("Volume", 64.dp, 142.dp, { ups++ }, { }) { RockerLabel("VOL") }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private val back get() = compose.onNodeWithContentDescription("Back")
    private fun lit(): KeyLight = board.lit.single()
    private fun allUp() = board.keys.forEach { assertEquals(0f, it.depth.value, 0f); assertEquals(0f, it.light.value, 0f) }

    @Test fun theQuickestTapIsAWholePress() {
        remote()
        compose.mainClock.autoAdvance = false
        back.performTouchInput { down(center); up() }
        assertEquals("sent once, on release as before", 1, backs)
        var deepest = 0f; var brightest = 0f
        repeat(12) { compose.mainClock.advanceTimeByFrame(); board.lit.forEach { deepest = maxOf(deepest, it.depth.value); brightest = maxOf(brightest, it.light.value) } }
        assertTrue("went all the way down ($deepest)", deepest > 0.95f)
        assertTrue("lit up ($brightest)", brightest > 0.95f)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue("dark again", board.lit.isEmpty())
        allUp()
    }

    @Test fun itReactsBeforeYouLetGo() {
        remote()
        compose.mainClock.autoAdvance = false
        back.performTouchInput { down(center) }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        assertTrue("within 50 ms of touching it", lit().light.value > 0.6f && lit().depth.value > 0.3f)
        assertEquals("nothing sent yet", 0, backs)
        back.performTouchInput { up() }
        assertEquals(1, backs)
        compose.mainClock.autoAdvance = true
    }

    @Test fun swipingToTheOtherRemoteFromAKeySendsNothing() {
        remote()
        back.performTouchInput { swipe(Offset(centerX, centerY), Offset(centerX - 300.dp.toPx(), centerY), 200) }
        compose.waitForIdle()
        assertEquals("on the other remote", 1, pager.currentPage)
        assertEquals(0, backs)
        assertEquals(0, longs)
        assertTrue(board.lit.isEmpty())
    }

    @Test fun holdingIsTheLongPressOnly() {
        remote()
        back.performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(1, longs)
        assertEquals(0, backs)
        allUp()
    }

    @Test fun volumeStepsAsYouPressAndRepeatsWhileHeld() {
        remote()
        val plus = compose.onNodeWithContentDescription("Volume up")
        plus.performTouchInput { click() }
        compose.waitForIdle()
        assertEquals("one tap, one step", 1, ups)
        compose.mainClock.autoAdvance = false
        plus.performTouchInput { down(center) }
        compose.mainClock.advanceTimeByFrame()
        assertEquals("at once", 2, ups)
        assertEquals("rocks toward +", -1, lit().end)
        compose.mainClock.advanceTimeBy(1_000)
        assertTrue("and again while held ($ups)", ups in 5..8)
        plus.performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val after = ups
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals("stops with your finger", after, ups)
        allUp()
    }

    @Test fun talkBackPressesItToo() {
        remote()
        back.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(1, backs)
        allUp()
    }

    @Test fun aPressTheTvNeverGotTurnsItsKeyRed() {
        remote()
        val hub = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
        fun tapAndSee(send: () -> Unit): Boolean {
            onBack = send
            back.performTouchInput { click() }
            var red = false
            val end = System.currentTimeMillis() + 1_500
            while (!red && System.currentTimeMillis() < end) { compose.mainClock.advanceTimeByFrame(); red = board.lit.any { it.color == Palette.Red }; Thread.sleep(5) }
            return red
        }
        compose.mainClock.autoAdvance = false
        assertFalse("got there", tapAndSee { hub.act { } })
        compose.mainClock.advanceTimeBy(3_000)
        assertTrue("couldn't reach it", tapAndSee { hub.act { throw IOException("Can't reach the TV") } })
        compose.mainClock.advanceTimeBy(3_000)
        assertTrue("asleep", tapAndSee { hub.act { Presses.missed() } })
        compose.mainClock.advanceTimeBy(3_000)
        assertFalse("something else failing isn't this key's fault", tapAndSee { }.also { hub.act { throw IOException("Later") } })
        compose.mainClock.advanceTimeBy(3_000)
        assertFalse("the next press is its own color again", tapAndSee { hub.act { } })
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test fun redIsKeptForAMissedPress() {
        for (brand in listOf(0xFFE50914, 0xFFFF0000, 0xFFC4302B)) {
            val l = asLight(Color(brand))
            assertTrue("$l reads as orange", l.green > l.red * 0.35f)
        }
        assertTrue("dark blues still give light", asLight(Color(0xFF0E1A60)).luminance() >= 0.2f)
    }

    /** Every icon ends its act looking exactly as it started, so nothing jumps when it's over. */
    @Test fun iconsEndWhereTheyBegan() {
        val turnsLookingTheSame = mapOf("Asterisk" to 60f, "Settings" to 60f)
        val icons = with(AppIcons) { listOf(ArrowBackIos, Tv, Home, PowerSettingsNew, Apps, Asterisk, Settings, Replay, Replay10, Forward10, Keyboard, Menu, FastRewind, FastForward, VolumeOff, Add, Remove, KeyboardArrowUp, KeyboardArrowDown, KeyboardArrowLeft, KeyboardArrowRight, PlayArrow, Pause) }
        for (icon in icons) {
            val name = icon.name
            val n = icon.root.count()
            for (i in 0 until n) {
                val p = pose(name, i, n, ACT_MS - 1f)
                val same = turnsLookingTheSame[name] ?: 360f
                val turn = abs(p.turn) % same
                val off = listOf(p.dx, p.dy, minOf(turn, same - turn), p.scale - 1f, p.alpha - 1f, p.draw - 1f, p.fill).maxOf { abs(it) }
                assertTrue("$name stroke $i of $n ends off by $off", off < 0.05f)
            }
        }
    }
}
