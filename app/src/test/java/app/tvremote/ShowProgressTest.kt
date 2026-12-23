package app.tvremote

import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Show
import app.tvremote.core.search.WatchOption
import app.tvremote.devices.EpisodeItem
import app.tvremote.devices.SavedTitle
import app.tvremote.devices.SeriesData
import app.tvremote.ui.showProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Continue watching's line says the same as the "6 left" beside it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = StartingPadApp::class)
class ShowProgressTest {
    private val app = WatchOption("hbo", "HBO Max", null, "https://example.com", "subscription", null, true)
    /** Four seasons of ten, and two more episodes that aren't out. */
    private val episodes = (1..4).flatMap { s -> (1..10).map { EpisodeItem(s, it, "$it", LocalDate.now().minusDays(500L - s * 10 - it), listOf(app)) } } +
        (11..12).map { EpisodeItem(4, it, "$it", LocalDate.now().plusDays(it.toLong()), listOf(app)) }

    private fun progress(watched: List<EpisodeItem>): Float {
        val data = SeriesData(Show(id = "tv/1", title = "Show", showType = "series"), episodes, null, null)
        val t = SavedTitle("tv/1", "Show", isSeries = true, watched = watched.map { it.key }.toSet())
        return showProgress(ApplicationProvider.getApplicationContext<TvRemoteApp>().hub.library.status(t, data))
    }

    @Test fun aNewSeasonDoesntStartItOver() {
        // S4 E1 next, 10 left of the 40 that are out.
        assertEquals(0.75f, progress(episodes.take(30)), 0.001f)
        assertEquals(0.775f, progress(episodes.take(31)), 0.001f)
    }

    @Test fun itGrowsWithEveryEpisode() {
        val all = (1..40).map { progress(episodes.take(it)) }
        assertTrue(all.zipWithNext().all { (a, b) -> b > a })
        assertEquals("nothing left that's out", 1f, all.last(), 0f)
    }

    @Test fun seasonsYouSkippedArentLeft() {
        // Started at season 4: one watched, nine left, as the card says.
        assertEquals(1f - 9 / 40f, progress(listOf(episodes[30])), 0.001f)
    }
}
