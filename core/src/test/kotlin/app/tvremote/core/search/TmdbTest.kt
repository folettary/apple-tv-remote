package app.tvremote.core.search

import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TmdbTest {
    @Test
    fun seriesUsesUpcomingSeasonDatesWhenPremiereEpisodesAreMissingOrUndated() = runBlocking {
        val today = LocalDate.now()
        val announced = today.plusMonths(1)
        val listed = announced.plusDays(1)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.queryParameter("append_to_response")) {
                "external_ids" -> """
                    {"seasons":[
                        {"season_number":0,"air_date":"$announced"},
                        {"season_number":1,"air_date":"${today.minusYears(1)}"},
                        {"season_number":2,"air_date":"$announced"},
                        {"season_number":3,"air_date":"$announced"},
                        {"season_number":4,"air_date":"$announced"},
                        {"season_number":5,"air_date":null}
                    ]}
                """
                "season/1,season/2,season/3,season/4,season/5" -> """
                    {"season/2":{"episodes":[{"season_number":2,"episode_number":1,"name":"Premiere","air_date":null}]},
                     "season/3":{"episodes":[]},
                     "season/4":{"episodes":[{"season_number":4,"episode_number":1,"air_date":"$listed"}]},
                     "season/5":{"episodes":[]}}
                """
                else -> error("Unexpected TMDB request: ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()

        assertEquals(
            listOf(
                TmdbEpisode(season = 2, number = 1, name = "Premiere", airDate = announced.toString()),
                TmdbEpisode(season = 3, number = 1, airDate = announced.toString()),
                TmdbEpisode(season = 4, number = 1, airDate = listed.toString()),
            ),
            Tmdb("test-token", http = http).series(1).episodes,
        )
    }

    @Test fun mapsProviderNames() {
        assertEquals("netflix", Tmdb.serviceId("Netflix"))
        assertEquals("netflix", Tmdb.serviceId("Netflix basic with Ads"))
        assertEquals("hbo", Tmdb.serviceId("HBO Max"))
        assertEquals("hbo", Tmdb.serviceId("Max"))
        assertEquals("apple", Tmdb.serviceId("Apple TV+"))
        assertEquals("disney", Tmdb.serviceId("Disney Plus"))
        assertEquals("paramount", Tmdb.serviceId("Paramount Plus Premium"))
        assertEquals("peacock", Tmdb.serviceId("Peacock Premium"))
        assertEquals("prime", Tmdb.serviceId("Amazon Prime Video"))
        assertEquals("hulu", Tmdb.serviceId("Hulu"))
        assertNull(Tmdb.serviceId("Paramount+ Amazon Channel"))
        assertNull(Tmdb.serviceId("Cinemax Amazon Channel"))
        assertNull(Tmdb.serviceId("Fandango At Home"))
    }

    @Test fun toShowUsesTmdbIds() {
        val tv = TmdbItem(id = 1399, mediaType = "tv", name = "Game of Thrones", firstAirDate = "2011-04-17", posterPath = "/x.jpg", voteAverage = 8.4, voteCount = 2000)
        val s = tv.toShow()
        assertEquals("tv/1399", s.id)
        assertEquals("series", s.showType)
        assertEquals(2011, s.year)
        assertEquals(84, s.rating)
        assertEquals("https://image.tmdb.org/t/p/w342/x.jpg", s.poster)
        assertEquals("movie/603", TmdbItem(id = 603, title = "The Matrix").toShow("movie").id)
    }

    @Test fun ranksExactPopularMatchFirst() {
        val items = listOf(
            TmdbItem(id = 1, mediaType = "tv", name = "The Office Mix", popularity = 2.0),
            TmdbItem(id = 2, mediaType = "tv", name = "The Office", popularity = 250.0, voteAverage = 8.5, voteCount = 4000, firstAirDate = "2005-03-24"),
        )
        assertEquals(2, Tmdb.rank("the office", items).first().id)
    }

    @Test
    fun nextDigitalReleaseSkipsTitlesAlreadyOut() {
        val today = java.time.LocalDate.parse("2026-12-08")
        val upcoming = listOf(
            TmdbReleaseDate(3, "2026-11-20T00:00:00.000Z"),
            TmdbReleaseDate(4, "2026-12-19T00:00:00.000Z", "Netflix"),
        )
        assertEquals(DigitalRelease(java.time.LocalDate.parse("2026-12-19"), "Netflix"), Tmdb.nextDigital(upcoming, today))
        val alreadyOut = listOf(TmdbReleaseDate(4, "2026-11-01T00:00:00.000Z"), TmdbReleaseDate(4, "2026-12-31T00:00:00.000Z"))
        assertEquals(null, Tmdb.nextDigital(alreadyOut, today))
        assertEquals(null, Tmdb.nextDigital(listOf(TmdbReleaseDate(3, "2027-01-01")), today))
    }

    @Test
    fun inTheatersOnlyUntilItsOutDigitally() {
        val today = java.time.LocalDate.parse("2026-12-21")
        val opened = listOf(TmdbReleaseDate(1, "2026-12-14T00:00:00.000Z"), TmdbReleaseDate(3, "2026-12-18T00:00:00.000Z"))
        assertEquals(java.time.LocalDate.parse("2026-12-18"), Tmdb.theatricalSince(opened, today))
        // Out to rent or buy already: no longer only in theaters.
        assertNull(Tmdb.theatricalSince(opened + TmdbReleaseDate(4, "2026-12-20T00:00:00.000Z"), today))
        // A digital date still to come doesn't count yet.
        assertEquals(java.time.LocalDate.parse("2026-12-18"), Tmdb.theatricalSince(opened + TmdbReleaseDate(4, "2027-02-01T00:00:00.000Z"), today))
        // Not open yet, or opened long ago.
        assertNull(Tmdb.theatricalSince(listOf(TmdbReleaseDate(3, "2027-01-09")), today))
        assertNull(Tmdb.theatricalSince(listOf(TmdbReleaseDate(3, "2025-03-01")), today))
    }

    @Test
    fun theatricalMovieWithNoAppComesToRentOrBuy() {
        val today = java.time.LocalDate.parse("2026-12-14")
        val digger = listOf(TmdbReleaseDate(3, "2026-10-02T00:00:00.000Z"), TmdbReleaseDate(4, "2026-12-29T00:00:00.000Z"))
        assertEquals(true, Tmdb.nextDigital(digger, today)?.theatrical)
        val original = listOf(TmdbReleaseDate(4, "2026-12-29T00:00:00.000Z"))
        assertEquals(false, Tmdb.nextDigital(original, today)?.theatrical)
    }

    @Test
    fun paidNowStreamingLaterOnAnApp() {
        val today = java.time.LocalDate.parse("2026-12-14")
        val dates = listOf(
            TmdbReleaseDate(3, "2026-10-02T00:00:00.000Z"),
            TmdbReleaseDate(4, "2026-11-20T00:00:00.000Z"),
            TmdbReleaseDate(4, "2027-01-16T00:00:00.000Z", "Peacock"),
            TmdbReleaseDate(4, "2027-01-10T00:00:00.000Z", "Some Store"),
        )
        assertEquals(listOf(DigitalRelease(java.time.LocalDate.parse("2027-01-16"), "Peacock")), Tmdb.laterOnApps(dates, today))
    }

    @Test
    fun releaseDayCountsAsJustReleased() {
        val today = java.time.LocalDate.parse("2026-12-18")
        val dates = listOf(TmdbReleaseDate(4, "2026-12-18T00:00:00.000Z", "Netflix"))
        assertEquals(DigitalRelease(today, "Netflix"), Tmdb.recentDigital(dates, today))
        assertEquals(null, Tmdb.recentDigital(dates, today.minusDays(1)))
        assertEquals(null, Tmdb.recentDigital(dates, today.plusDays(30)))
    }

    @Test
    fun tvPremiereNeedsItsChannelNamed() {
        val today = java.time.LocalDate.parse("2026-12-11")
        val dates = listOf(
            TmdbReleaseDate(6, "2026-12-20T00:00:00.000Z", "Hallmark Channel"),
            TmdbReleaseDate(6, "2026-12-15T00:00:00.000Z", ""),
            TmdbReleaseDate(6, "2026-11-01T00:00:00.000Z", "NBC"),
            TmdbReleaseDate(4, "2026-12-14T00:00:00.000Z", "Peacock"),
        )
        assertEquals(DigitalRelease(java.time.LocalDate.parse("2026-12-20"), "Hallmark Channel"), Tmdb.nextTv(dates, today))
        assertEquals(null, Tmdb.nextTv(dates.filter { it.type == 4 }, today))
    }
}
