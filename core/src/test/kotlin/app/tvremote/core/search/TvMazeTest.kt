package app.tvremote.core.search

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals

class TvMazeTest {
    private val show = """{"id":82,"name":"Game of Thrones","status":"Ended","premiered":"2011-04-17","externals":{"imdb":"tt0944947"}"""
    private val eps = """[{"id":1,"name":"Winter Is Coming","season":1,"number":1,"airdate":"2011-04-17"},{"id":2,"name":"The Kingsroad","season":1,"number":2,"airdate":"2011-04-24"}]"""

    @Test fun knownIdIsOneCallWithEpisodes() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("$show,\"_embedded\":{\"episodes\":$eps}}"))
            val s = TvMaze(OkHttpClient(), server.url("").toString().trimEnd('/')).series(null, "", 82)!!
            assertEquals("Game of Thrones", s.show.name)
            assertEquals("tt0944947", s.show.imdbId)
            assertEquals(2, s.episodes.size)
            assertEquals(1, server.requestCount)
            assertEquals("/shows/82?embed=episodes", server.takeRequest().path)
        }
    }

    @Test fun waitsAndRetriesWhenRateLimited() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setBody("$show}"))
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setBody(eps))
            val s = TvMaze(OkHttpClient(), server.url("").toString().trimEnd('/')).series("tt0944947", "Game of Thrones")!!
            assertEquals(82, s.show.id)
            assertEquals(2, s.episodes.size)
            assertEquals(4, server.requestCount)
        }
    }
}
