package app.tvremote

import app.tvremote.devices.EpisodeItem
import app.tvremote.ui.ArrivalOrder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArrivalOrderTest {
    private val zone = ZoneId.systemDefault()
    private val now = Instant.now()
    private fun ep(n: Int, day: LocalDate, outAt: Instant? = null) = EpisodeItem(1, n, "E$n", day, emptyList(), outAt = outAt)

    /** Listed tomorrow but already out tonight (9 PM PT for a midnight ET drop): counts from tonight. */
    @Test fun listedTomorrowButOutNowCountsAsNewest() {
        val tonight = now.minus(20, ChronoUnit.MINUTES)
        val eps = listOf(ep(1, LocalDate.now().minusDays(7)), ep(2, LocalDate.now().plusDays(1), outAt = tonight))
        assertEquals(tonight, ArrivalOrder.newestOutAt(eps, zone))
    }

    @Test fun notOutYetIsIgnored() {
        val eps = listOf(ep(1, LocalDate.now().minusDays(3)), ep(2, LocalDate.now().plusDays(1), outAt = now.plus(2, ChronoUnit.HOURS)))
        assertEquals(LocalDate.now().minusDays(3), ArrivalOrder.newestOutDay(eps, zone))
    }

    @Test fun watchedSinceOrOldIsNotJustArrived() {
        val out = now.minus(1, ChronoUnit.HOURS)
        assertEquals(out, ArrivalOrder.arrivedAt(out, lastWatchedAt = out.toEpochMilli() - 60_000, now = now))
        assertNull(ArrivalOrder.arrivedAt(out, lastWatchedAt = out.toEpochMilli() + 60_000, now = now))
        assertNull(ArrivalOrder.arrivedAt(now.minus(8, ChronoUnit.DAYS), lastWatchedAt = null, now = now))
    }

    /** The one that came out last leads, then the usual order for everything else. */
    @Test fun newestArrivalFirstThenTheRest() {
        val arrivals = mapOf("murders" to now.minus(20, ChronoUnit.MINUTES), "reggie" to now.minus(6, ChronoUnit.DAYS))
        val usual = listOf("jonbenet", "reggie", "futurama", "murders")
        val sorted = ArrivalOrder.arrivalsFirst(usual, { arrivals[it] }, compareBy { usual.indexOf(it) })
        assertEquals(listOf("murders", "reggie", "jonbenet", "futurama"), sorted)
    }
}
