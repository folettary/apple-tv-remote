package app.tvremote

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Show
import app.tvremote.core.search.Tmdb
import app.tvremote.devices.EpisodeItem
import app.tvremote.devices.PosterBook
import app.tvremote.ui.LibraryScreen
import app.tvremote.ui.TvRemoteTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** A title has the same app and the same poster in My List, Coming soon and everywhere else. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xhdpi", application = SameEverywhereApp::class)
class SameEverywhereTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub

    private fun show(id: String, poster: String) = Show(id = id, title = "T", showType = "movie", imageSet = Tmdb.posterSet(poster))
    private fun url(path: String) = Tmdb.posterSet(path).verticalPoster!!.w360

    @Test fun aShowThatIsNotOutYetHasItsNetworksApp() {
        assertEquals(listOf("hbo"), hub.comingApps(listOf(49), "tv/1").map { it.serviceId })
        // Hulu's own shows open in Disney+, and an app you don't have is never shown.
        assertEquals(listOf("disney"), hub.comingApps(listOf(453), "tv/1").map { it.serviceId })
        assertEquals(emptyList<String>(), hub.comingApps(listOf(213), "tv/1").map { it.serviceId })
        val hbo = hub.comingApps(listOf(49), "tv/potter")
        val eps = listOf(EpisodeItem(1, 1, "One", LocalDate.now().plusDays(20), emptyList()))
        hub.library.pretendEpisodes("tv/potter", "Harry Potter", eps, comingOn = hbo)
        assertEquals(hbo, hub.library.status(null, hub.library.cached("tv/potter")!!).comingOn)
        // Once it's out, only the apps its episodes really play on.
        hub.library.pretendEpisodes("tv/potter", "Harry Potter", eps.map { it.copy(airDate = LocalDate.now().minusDays(20)) }, comingOn = hbo)
        assertTrue(hub.library.status(null, hub.library.cached("tv/potter")!!).comingOn.isEmpty())
    }

    @Test fun myListShowsTheAppOfAShowThatIsNotOutYet() {
        val eps = listOf(EpisodeItem(1, 1, "One", LocalDate.now().plusDays(20), emptyList()))
        hub.library.pretendEpisodes("tv/potter", "Harry Potter", eps, comingOn = hub.comingApps(listOf(49), "tv/potter"))
        compose.setContent { TvRemoteTheme { LibraryScreen(hub) {} } }
        compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); compose.onAllNodesWithTag("section:COMING UP").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        val logos = compose.onAllNodes(hasTestTag("app") and hasAnyAncestor(hasTestTag("strip:comingAll")), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("its app's logo is on the card", logos.isNotEmpty())
    }

    @Test fun aNewPosterReachesTheSavedTitleAndTwoAnswersNeverBothShow() {
        fun saved() = hub.library.items.value.first { it.id == "movie/booth" }.poster
        assertEquals("old.jpg", saved()!!.substringAfterLast('/'))
        // Coming soon gets a newer poster: My List has it too.
        assertEquals(url("/new.jpg"), hub.posterSeen(show("movie/booth", "/new.jpg")).poster)
        assertEquals(url("/new.jpg"), saved())
        // TMDB's title page answers with another one the same day: still the one already showing.
        assertEquals(url("/new.jpg"), hub.posterSeen(show("movie/booth", "/other.jpg")).poster)
        assertEquals(url("/new.jpg"), saved())
        // A list saved on the phone before the change shows it as well.
        assertEquals(url("/new.jpg"), hub.posterNow(show("movie/booth", "/old.jpg")).poster)
        assertFalse(hub.posterDue("movie/booth", saved()))
        assertTrue("a saved title left on an older poster is put right", hub.posterDue("movie/booth", url("/old.jpg")))
    }

    @Test fun postersAreLookedAtAgainAfterADay() {
        var now = 1_000_000L
        val book = PosterBook(File.createTempFile("posters", ".json"), CoroutineScope(Dispatchers.Default)) { now }
        assertTrue(book.due("tv/1"))
        assertTrue(book.seen("tv/1", "/a.jpg"))
        now += PosterBook.DAY_MS - 1
        assertFalse(book.due("tv/1"))
        assertFalse(book.seen("tv/1", "/b.jpg"))
        assertEquals("/a.jpg", book.path("tv/1"))
        now += 1
        assertTrue(book.due("tv/1"))
        assertTrue(book.seen("tv/1", "/b.jpg"))
        assertEquals("/b.jpg", book.path("tv/1"))
        // Posters that aren't TMDB's are left alone.
        assertEquals(null, PosterBook.path(Show(id = "tt1", title = "T", showType = "movie")))
    }
}

/** One new show and one movie in My List, with HBO Max and Disney+ among your apps but not Netflix. */
class SameEverywhereApp : TvRemoteApp() {
    override fun onCreate() {
        getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit().putBoolean("setup_done", true).putBoolean("battery_asked", true).commit()
        getSharedPreferences("library", Context.MODE_PRIVATE).edit().putString(
            "items",
            """[{"id":"tv/potter","title":"Harry Potter","isSeries":true,"numbering":1},
                {"id":"movie/booth","title":"Cliff Booth","isSeries":false,"numbering":1,"poster":"https://image.tmdb.org/t/p/w342/old.jpg"}]""",
        ).commit()
        super.onCreate()
        hub.prefs.myServices = setOf("hbo", "disney")
    }
}
