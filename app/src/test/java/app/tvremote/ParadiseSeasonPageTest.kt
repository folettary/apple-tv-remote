package app.tvremote

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Show
import app.tvremote.ui.ShowDetail
import app.tvremote.ui.TitleRef
import app.tvremote.ui.TvRemoteTheme
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1500dp-xhdpi")
class ParadiseSeasonPageTest {
    @get:Rule val compose = createComposeRule()

    @Test fun seasonThreeAppearsForACaughtUpViewer() {
        if (BuildConfig.TMDB_TOKEN.isBlank()) return
        val hub = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
        val id = "tv/245927"
        val title = "Paradise"
        hub.prefs.myServices = setOf("disney", "hulu")
        hub.myAppsChanged()
        hub.library.add(Show(id = id, showType = "series", title = title))
        val data = runBlocking {
            withTimeout(90_000) { hub.library.episodes(id, null, title, refresh = true, allowPaid = false) }
        }
        hub.library.setWatched(id, data.episodes.filter { it.season <= 2 }.map { it.key }, true)
        val status = hub.library.status(hub.library.byId(id), data)
        val next = status.upcoming
        println("PARADISE library seasons=${data.episodes.map { it.season }.distinct()} next=${next?.code} date=${status.nextDate}")
        assertEquals(3, next?.season)
        assertEquals(1, next?.number)
        compose.setContent { TvRemoteTheme { ShowDetail(hub, TitleRef(id, title, null, null, true, 2025)) {} } }
        compose.waitUntil(30_000) { compose.onAllNodesWithText("Season 3 · Soon").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Season 3 · Soon").assertIsDisplayed()
    }
}
