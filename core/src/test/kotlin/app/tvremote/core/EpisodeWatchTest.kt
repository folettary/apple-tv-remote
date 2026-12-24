package app.tvremote.core

import app.tvremote.core.shuffle.EpisodeWatch
import app.tvremote.core.shuffle.EpisodeWatch.Look
import app.tvremote.core.shuffle.EpisodeWatch.Stage
import app.tvremote.core.shuffle.EpisodeWatch.Why
import app.tvremote.core.shuffle.ShufflePick
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Made-up evenings of TV, one second at a time. */
class EpisodeWatchTest {
    private val min = 60_000L

    /** Asks [w] every second from [from] to [to] (s), with what the TV says then. Returns the first answer that isn't plain playing. */
    private fun EpisodeWatch.run(from: Int, to: Int, listed: Long? = null, tv: (Long) -> Look?): Pair<Int, EpisodeWatch.Now>? {
        for (s in from..to) {
            val t = s * 1000L
            val n = see(tv(t), t, listed)
            if (n.stage != Stage.PLAYING && n.stage != Stage.OPENING && n.stage != Stage.ENDING) return s to n
        }
        return null
    }

    @Test fun oldEpisodeStillShowingIsNotTheNewOne() {
        val w = EpisodeWatch(0, before = Look(0, "Disney+", "Family Guy · S4 E1", 10 * min, 22 * min))
        for (s in 1..6) assertEquals(Stage.OPENING, w.see(Look(s * 1000L, "Disney+", null, 10 * min + s * 1000L, 22 * min), s * 1000L).stage)
        assertEquals(Stage.PLAYING, w.see(Look(7000, "Disney+", null, 1000, 22 * min), 7000).stage)
        assertEquals(7000L, w.startedAt)
    }

    @Test fun newOneResumedMidwayIsStillTheNewOne() {
        val w = EpisodeWatch(0, before = Look(0, "Netflix", null, 10 * min))
        assertEquals(Stage.PLAYING, w.see(Look(5000, "Netflix", null, 4 * min), 5000).stage)
        assertEquals(4 * min, w.startedPositionMs)
    }

    @Test fun jumpsInTheLastSecondsWhenTheLengthIsKnown() {
        val w = EpisodeWatch(0)
        val (s, n) = w.run(1, 2000) { t -> Look(t, "Disney+", "X", t, 22 * min) }!!
        assertEquals(Why.REACHED_END, n.why)
        assertEquals(22 * 60 - 6, s)
    }

    @Test fun countsDownBeforeIt() {
        val w = EpisodeWatch(0)
        w.see(Look(0, "A", null, 0, 22 * min), 0)
        val n = w.see(Look(22 * min - 16_000, "A", null, 22 * min - 16_000, 22 * min), 22 * min - 16_000)
        assertEquals(Stage.ENDING, n.stage); assertEquals(10_000L, n.leftMs)
    }

    @Test fun appStartsItsOwnNextOneAtTheCredits() {
        val w = EpisodeWatch(0)
        val cut = 21 * 60
        val (s, n) = w.run(1, 2000) { t -> if (t < cut * 1000L) Look(t, "Disney+", "Family Guy · S4 E1", t, 22 * min) else Look(t, "Disney+", "Family Guy · S4 E2", t - cut * 1000L, 22 * min) }!!
        assertEquals(Stage.OVER, n.stage); assertEquals(Why.APP_WENT_ON, n.why)
        assertTrue(s - cut <= 4, "noticed after ${s - cut} s")
    }

    @Test fun fireTvNeverCutsALongEpisodeOffAtTheListedTime() {
        // Listed 22 min, really 24: only the app moving on ends it.
        val w = EpisodeWatch(0)
        val real = 24 * 60
        val (s, n) = w.run(1, 3000, listed = 22 * min) { t -> Look(t, "Hulu", null, if (t < real * 1000L) t else t - real * 1000L) }!!
        assertEquals(Why.APP_WENT_ON, n.why)
        assertTrue(s in real..real + 4, "at $s")
    }

    @Test fun commercialsEndNothing() {
        val w = EpisodeWatch(0)
        // A 30 s ad at the start of minute 20, reporting its own position and length.
        val (s, n) = w.run(1, 3000, listed = 22 * min) { t ->
            when { t < 20 * min -> Look(t, "Paramount+", null, t, 22 * min); t < 20 * min + 30_000 -> Look(t, "Paramount+", null, t - 20 * min, 30_000); else -> Look(t, "Paramount+", null, t - 30_000, 22 * min) }
        }!!
        assertEquals(Why.REACHED_END, n.why); assertEquals(22 * 60 + 30 - 6, s)
    }

    /** The TV's own length wins, however far off the listing is (a double episode, or the wrong one). */
    @Test fun aWrongListedLengthChangesNothing() {
        for (listed in listOf(10 * min, 50 * min, 90 * min)) {
            val (s, n) = EpisodeWatch(0).run(1, 2000, listed) { t -> Look(t, "Netflix", null, t, 22 * min) }!!
            assertEquals(Why.REACHED_END, n.why, "listed $listed"); assertEquals(22 * 60 - 6, s)
        }
    }

    @Test fun rewindingToTheStartEndsNothing() {
        val w = EpisodeWatch(0)
        assertNull(w.run(1, 900) { t -> Look(t, "Disney+", "X", if (t < 8 * min) t else t - 8 * min, 22 * min) })
    }

    @Test fun someoneElsesShowIsLeftAlone() {
        for (other in listOf("Netflix" to "Fallout", "Disney+" to "Andor")) {
            val w = EpisodeWatch(0)
            val (_, n) = w.run(1, 900) { t -> if (t < 5 * min) Look(t, "Disney+", "Family Guy", t, 22 * min) else Look(t, other.first, other.second, t - 5 * min, 50 * min) }!!
            assertEquals(Stage.SOMETHING_ELSE, n.stage, "$other")
        }
    }

    /** Another app right after the credits is somebody's choice too. */
    @Test fun anotherAppAtTheEndIsLeftAlone() {
        val w = EpisodeWatch(0)
        val (_, n) = w.run(1, 3000, listed = 22 * min) { t -> if (t < 21 * min) Look(t, "Hulu", null, t) else Look(t, "Netflix", null, t - 21 * min) }!!
        assertEquals(Stage.SOMETHING_ELSE, n.stage)
    }

    @Test fun pausingNearTheEndWaits() {
        val w = EpisodeWatch(0)
        assertNull(w.run(1, 4000) { t -> if (t < 21 * min) Look(t, "Disney+", "X", t, 22 * min) else Look(t, "Disney+", "X", 21 * min, 22 * min, paused = true) })
    }

    @Test fun tvGoingQuietMidEpisodeEndsNothing() {
        val w = EpisodeWatch(0)
        assertNull(w.run(1, 3000) { t -> if (t < 10 * min) Look(t, "Disney+", "X", t, 22 * min) else null })
    }

    @Test fun goingQuietAtTheListedEndIsOnlyAMaybe() {
        val w = EpisodeWatch(0)
        val (_, n) = w.run(1, 3000, listed = 22 * min) { t -> if (t < 22 * min) Look(t, "Hulu", null, t) else null }!!
        assertEquals(Stage.MAYBE_OVER, n.stage)
    }

    private val show = listOf("One", "Two", "Cartoon Wars (1)", "Cartoon Wars (2)", "Five").mapIndexed { i, t -> ShufflePick.Ep("S1E${i + 1}", t) }

    @Test fun partsStayTogether() {
        assertEquals(2, ShufflePick.part("The Best of Both Worlds, Part II")); assertEquals(1, ShufflePick.part("Go God Go (1)"))
        assertNull(ShufflePick.part("Party of Two")); assertNull(ShufflePick.part("The Parting"))
        assertEquals("S1E4", ShufflePick.next(show, listOf("S1E1", "S1E3"))!!.key)
        repeat(200) { assertNotEquals("S1E4", ShufflePick.next(show, listOf("S1E1"), Random(it))!!.key) }
    }

    @Test fun playsEveryOneBeforeRepeating() {
        val r = Random(7); val seen = mutableListOf<String>()
        repeat(40) { seen += ShufflePick.next(show, seen, r)!!.key }
        assertEquals(show.map { it.key }.toSet(), seen.toSet())
        seen.zipWithNext().forEach { (a, b) -> assertNotEquals(a, b) }
        assertEquals("S9E9", ShufflePick.next(listOf(ShufflePick.Ep("S9E9", "Only")), listOf("S9E9"))!!.key)
    }

    /** Next, pressed as soon as an episode starts: both begin near zero, so only time tells them apart. */
    @Test fun nextPressedRightAfterAStart() {
        val w = EpisodeWatch(100_000, EpisodeWatch.Look(100_000, "Netflix", positionMs = 2_000, durationMs = 1_300_000))
        val stages = (1..20L).map { s -> w.see(EpisodeWatch.Look(100_000 + s * 1000, "Netflix", positionMs = s * 1000, durationMs = 1_300_000), 100_000 + s * 1000).stage }
        assertEquals(EpisodeWatch.Stage.OPENING, stages.first(), "the link needs a moment to land")
        assertEquals(EpisodeWatch.Stage.PLAYING, stages[9])
    }
}
