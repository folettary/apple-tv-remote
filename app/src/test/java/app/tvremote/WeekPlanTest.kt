package app.tvremote

import app.tvremote.ui.WeekPlan
import app.tvremote.ui.dayName
import app.tvremote.ui.dayNameShort
import app.tvremote.ui.daysLeft
import app.tvremote.ui.ringLight
import app.tvremote.ui.sunAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Which day This week's light is on, wherever the row is swiped. Sizes are a 411dp phone's, in dp. */
class WeekPlanTest {
    private fun plan(vararg counts: Int) = WeekPlan(counts.toList(), card = 113, gap = 8, dayGap = 20, pad = 20, view = 411, step = 24)

    @Test fun theLightIsExactlyAsWideAsItsDay() {
        for (p in listOf(plan(1, 1, 2, 1), plan(2, 1, 1), plan(1, 4, 1), plan(1, 1, 1, 1, 1, 1, 1, 1))) for (n in 0 until p.days) {
            val s = p.rest[n]
            assertEquals("day $n is in focus at rest", n.toFloat(), p.focus(s), 0.001f)
            val (l, r) = p.light(s)
            assertEquals(p.pad + p.left[n] - s, l, 0.01f)
            assertEquals(p.width[n].toFloat(), r - l, 0.01f)
            for (o in 0 until p.days) assertEquals(if (o == n) 1f else 0f, p.lit(o, s), 0.001f)
        }
    }

    @Test fun aDayAtRestIsOnTheScreen() {
        for (p in listOf(plan(1, 1, 2, 1), plan(1, 1, 3, 1), plan(3, 3, 1))) for (n in 0 until p.days) {
            val x = p.pad + p.left[n] - p.rest[n]
            assertTrue("day $n at $x", x >= 0f && x + p.width[n] <= 411f)
        }
    }

    @Test fun aDayWiderThanTheScreenStaysLitThroughout() {
        val p = plan(1, 5, 1)
        val start = p.rest[1]
        // Until its last poster is on the screen.
        val through = p.width[1] - 411f + 40f
        var s = start
        while (s <= start + through - 1f) { assertEquals(1f, p.lit(1, s), 0.001f); assertEquals("free to stop anywhere in it", s, p.settle(s), 0.01f); s += 10f }
        assertTrue(p.focus(p.rest[2]) == 2f)
    }

    @Test fun lettingGoAlwaysEndsOnADay() {
        val p = plan(1, 2, 1, 1)
        var s = 0f
        while (s <= p.rest.last()) { assertTrue("$s", p.settle(s) in p.rest); s += 7f }
        // A light flick is one day on, and one day back; a hard one goes as far as it goes.
        assertEquals(p.rest[1], p.land(p.rest[0] + 5f, p.rest[0] + 20f, 1), 0.01f)
        assertEquals(p.rest[1], p.land(p.rest[2] - 5f, p.rest[2] - 20f, -1), 0.01f)
        assertEquals(p.rest[3], p.land(0f, 5000f, 1), 0.01f)
        assertEquals(p.rest[0], p.land(p.rest[1], -5000f, -1), 0.01f)
    }

    @Test fun whenEveryDayFitsEveryDayIsLit() {
        val p = plan(1, 1)
        assertTrue(p.fits)
        assertEquals(1f, p.lit(0, 0f), 0f); assertEquals(1f, p.lit(1, 0f), 0f)
        assertEquals(0, p.extra)
        // One poster too many to fit: there's still a real swipe to the last day.
        val q = plan(1, 1, 1)
        assertTrue(!q.fits && q.rest.zipWithNext().all { (a, b) -> b - a >= 24f })
        assertEquals(2f, q.focus(q.rest[2]), 0f)
        val one = plan(5)
        assertEquals(1f, one.lit(0, 300f), 0f)
    }

    @Test fun daysAreNamedSoTheyCantBeMixedUp() {
        val tue = LocalDate.of(2026, 12, 22)
        assertEquals(listOf("Today", "Tomorrow", "Thursday", "Monday", "Next Tue"), listOf(0L, 1, 2, 6, 7).map { dayName(tue.plusDays(it), tue) })
        assertEquals(listOf("Today", "Wed", "Thu", "Mon", "Dec 29"), listOf(0L, 1, 2, 6, 7).map { dayNameShort(tue.plusDays(it), tue) })
    }

    @Test fun theSunIsUpOnTheDay() {
        assertEquals(1f, sunAt(0), 0f)
        assertTrue(sunAt(14) > sunAt(40) && sunAt(400) > 0f)
        assertEquals(listOf("Out now", "1 day", "14 days", "4 mo"), listOf(0L, 1, 14, 120).map(::daysLeft))
    }

    @Test fun theRingFadesAtBothEnds() {
        for (at in listOf(0.08f, 0.3f, 0.62f, 0.96f)) {
            assertEquals("starts from nothing", 0f, ringLight(at, 0f), 0f)
            assertEquals("ends at nothing", 0f, ringLight(at, at), 0.001f)
            assertEquals("dark past the end", 0f, ringLight(at, at + 0.03f), 0f)
            assertEquals("fully lit in the middle", 1f, ringLight(at, at / 2), 0.001f)
            // No sudden step anywhere.
            val steps = (0..200).map { ringLight(at, it / 200f) }
            assertTrue(steps.zipWithNext().all { (a, b) -> kotlin.math.abs(a - b) < 0.25f })
        }
    }
}
