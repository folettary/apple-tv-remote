package app.tvremote

import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.ApplePages
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Dexter: Resurrection on Paramount+ (Dec 26): no Apple TV page came with it, so Play opened the app
 * and asked you to open its search. The page is now looked up, for shows and movies alike.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ApplePageTest {
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
    private val show = "https://tv.apple.com/us/show/dexter-resurrection/umc.cmc.res"
    private val movie = "https://tv.apple.com/us/movie/top-gun-maverick/umc.cmc.top"
    private val asked = mutableListOf<String>()

    @Before fun apple() {
        hub.applePages = ApplePages { url ->
            asked += url
            if ("/search" in url) """{"data":{"canvas":{"shelves":[{"items":[
                {"type":"Show","title":"Dexter: Resurrection","url":"$show"},{"type":"Movie","title":"Top Gun: Maverick","url":"$movie"}]}]}}}"""
            else null
        }
    }

    private fun page(saved: String?, id: String?, title: String, series: Boolean?, ep: Pair<Int, Int>? = null) =
        runBlocking { hub.applePage(saved, id, title, series, ep) }

    @Test fun aShowAndAMovieWithNoPageInTheCatalog() {
        assertEquals(show, page(null, null, "Dexter: Resurrection", true))
        assertEquals(movie, page(null, null, "Top Gun: Maverick", false))
    }

    @Test fun anEpisodeThatCantBeToldOpensItsShow() = assertEquals(show, page(null, "x1", "Dexter: Resurrection", true, 2 to 3))

    @Test fun foundOnceThenKept() {
        page(null, "x2", "Dexter: Resurrection", true)
        val n = asked.size
        assertEquals(show, page(null, "x2", "Dexter: Resurrection", true))
        assertEquals(n, asked.size)
    }

    @Test fun theCatalogsOwnPageIsUsedAsItIs() {
        val ep = "https://tv.apple.com/us/episode/camera-shy/umc.cmc.e2?showId=umc.cmc.res"
        assertEquals(ep, page(ep, "x3", "Dexter: Resurrection", true, 1 to 2))
        assertEquals(show, page(show, "x3", "Dexter: Resurrection", true))
        assertEquals(movie, page(movie, "x4", "Top Gun: Maverick", false))
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun nothingAtApple() {
        assertNull(page(null, "x5", "No Such Title", true))
        hub.applePages = ApplePages { null }
        assertEquals("the catalog's show page still opens", show, page(show, "x6", "Dexter: Resurrection", true, 1 to 2))
    }
}
