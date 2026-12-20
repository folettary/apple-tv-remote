package app.tvremote.core.roku

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Roku deep links for every service's web link, for shows, movies and single episodes alike.
 * The Roku plays only what the link names, so a wrong id or media type opens the wrong thing.
 */
class RokuDeepLinksTest {
    private fun link(service: String, url: String, series: Boolean?, episode: Boolean = false) =
        RokuLinks.fromUrl(service, url, series, episode)!!.let { Triple(it.appId, it.contentId, it.mediaType) }

    @Test fun showsAndMoviesOnEveryService() {
        val cases = listOf(
            // service, show link, movie link, expected show id, expected movie id
            listOf("netflix", "https://www.netflix.com/title/80057281", "https://www.netflix.com/title/81517919", "80057281", "81517919"),
            listOf("hbo", "https://play.hbomax.com/show/urn:hbo:show:GVU2cggagzYNJjhsJATwo", "https://play.hbomax.com/movie/urn:hbo:feature:GYGP7hwhggpsOwwEAAABk", "urn:hbo:show:GVU2cggagzYNJjhsJATwo", "urn:hbo:feature:GYGP7hwhggpsOwwEAAABk"),
            listOf("disney", "https://www.disneyplus.com/browse/entity-8e06a8b7-d667-4e31-939d-f40a6dd78a88", "https://www.disneyplus.com/browse/entity-3c1d4b2a-1111-4e31-939d-f40a6dd78a88", "8e06a8b7-d667-4e31-939d-f40a6dd78a88", "3c1d4b2a-1111-4e31-939d-f40a6dd78a88"),
            listOf("apple", "https://tv.apple.com/us/show/severance/umc.cmc.1srk2goyh2q2zdxcx605w8vtx", "https://tv.apple.com/us/movie/f1-the-movie/umc.cmc.3t6dvnnr87zwd4wmvpdx5came", "umc.cmc.1srk2goyh2q2zdxcx605w8vtx", "umc.cmc.3t6dvnnr87zwd4wmvpdx5came"),
            listOf("prime", "https://www.amazon.com/gp/video/detail/B0B8T7ZHRY", "https://www.amazon.com/gp/video/detail/B0CL5KNB9M", "B0B8T7ZHRY", "B0CL5KNB9M"),
            listOf("peacock", "https://www.peacocktv.com/watch/asset/tv/the-office/8586269176451526112", "https://www.peacocktv.com/watch/asset/movies/oppenheimer/a1b2c3", "8586269176451526112", "a1b2c3"),
            listOf("paramount", "https://www.paramountplus.com/shows/tracker/", "https://www.paramountplus.com/movies/video/abc123/", "tracker", "abc123"),
            listOf("youtube", "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://www.youtube.com/watch?v=abcdEFGhijk", "dQw4w9WgXcQ", "abcdEFGhijk"),
        )
        cases.forEach { (svc, show, movie, showId, movieId) ->
            val app = RokuLinks.channelIds.getValue(svc)
            assertEquals(Triple(app, showId, "series"), link(svc, show, series = true), "$svc show")
            assertEquals(Triple(app, movieId, "movie"), link(svc, movie, series = false), "$svc movie")
            // Netflix plays an episode id only as "movie" (Dec 20: "episode" spun forever).
            assertEquals(if (svc == "netflix") "movie" else "episode", link(svc, show, series = true, episode = true).third, "$svc episode")
        }
    }

    @Test fun netflixWatchLinks() {
        // A /watch/ link plays: an episode for a show, the film for a movie.
        assertEquals("movie", link("netflix", "https://www.netflix.com/watch/80117542", series = true).third)
        assertEquals("movie", link("netflix", "https://www.netflix.com/watch/80117542", series = false).third)
        assertEquals("movie", link("netflix", "https://www.netflix.com/watch/80117542", series = null).third)
    }

    @Test fun unknownTypeOpensAsAShow() = assertEquals("series", link("disney", "https://www.disneyplus.com/browse/entity-8e06a8b7-d667-4e31-939d-f40a6dd78a88", null).third)

    @Test fun noLinkWithoutAnId() {
        assertNull(RokuLinks.fromUrl("netflix", "https://www.netflix.com/browse", true))
        assertNull(RokuLinks.fromUrl("netflix", "not a link", true))
    }

    @Test fun onlyNetflixAndDisneyAreTrusted() {
        // The others fall back to the app's search if the guess doesn't land.
        RokuLinks.channelIds.keys.forEach { svc ->
            val l = RokuLinks.fromUrl(svc, "https://example.com/title/123", true) ?: return@forEach
            assertEquals(svc in setOf("netflix", "disney"), l.confirmed, svc)
        }
    }
}
