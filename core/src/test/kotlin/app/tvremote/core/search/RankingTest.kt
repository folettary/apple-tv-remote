package app.tvremote.core.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RankingTest {
    private val svu = "Law & Order: Special Victims Unit"

    @Test fun abbreviations() {
        assertEquals(80, Ranking.match("SVU", svu))
        assertEquals(80, Ranking.match("got", "Game of Thrones"))
        assertEquals(80, Ranking.match("himym", "How I Met Your Mother"))
        assertEquals(80, Ranking.match("lotr", "The Lord of the Rings: The Fellowship of the Ring"))
        assertEquals(80, Ranking.match("twd", "The Walking Dead"))
        assertEquals(10, Ranking.match("svu", "Law & Order"))
    }

    @Test fun andMatchesAmpersand() {
        assertEquals(100, Ranking.match("law and order", "Law & Order"))
        assertEquals(55, Ranking.match("law and order svu", svu))
        assertEquals(10, Ranking.match("law and order svu", "Law & Order"))
    }

    @Test fun typos() {
        assertEquals(70, Ranking.match("brekaing bad", "Breaking Bad"))
        assertEquals(70, Ranking.match("seinfled", "Seinfeld"))
        assertTrue(Ranking.match("yelowstone 1923", "1923") < 50)
        assertEquals(70, Ranking.match("pedro pasal", "Pedro Pascal"))
        assertEquals(50, Ranking.match("pedro pasal law", "Law Pedro Pascal"))
        assertEquals(10, Ranking.match("bad", "Good Omens"))
    }

    @Test fun plainMatchesKeepTheirOrder() {
        assertEquals(100, Ranking.match("The Office", "The Office"))
        assertEquals(75, Ranking.match("the off", "The Office"))
        assertEquals(55, Ranking.match("thrones", "Game of Thrones"))
    }

    @Test fun loosenedRetry() {
        assertEquals("law & order", Ranking.loosen("law and order svu"))
        assertEquals("bad", Ranking.loosen("brekaing bad"))
        assertEquals("seinf", Ranking.loosen("seinfled"))
        assertEquals("matr", Ranking.loosen("matrx"))
        assertEquals("pedro", Ranking.loosen("pedro pasal"))
        assertNull(Ranking.loosen("svu"))
    }

    @Test fun famousShowByAbbreviationBeatsObscureExactTitle() {
        val items = listOf(
            TmdbItem(id = 1, mediaType = "movie", title = "SVU", popularity = 0.8, voteCount = 1, releaseDate = "2009-01-01"),
            TmdbItem(id = 2734, mediaType = "tv", name = svu, popularity = 180.0, voteAverage = 7.9, voteCount = 4000, firstAirDate = "1999-09-20"),
            TmdbItem(id = 3, mediaType = "tv", name = "SVU Stories", popularity = 3.0, voteCount = 2, firstAirDate = "2015-01-01"),
        )
        assertEquals(2734, Tmdb.rank("SVU", items).first().id)
        assertEquals(2734, Tmdb.rank("law and order svu", items).first().id)
    }

    @Test fun knownAbbreviations() {
        assertEquals("game of thrones", Ranking.alias("GOT"))
        assertNull(Ranking.alias("svu"))
        val items = listOf(
            TmdbItem(id = 1, mediaType = "tv", name = "Have I Got News for You", popularity = 111.0, voteCount = 200, voteAverage = 7.0, firstAirDate = "1990-01-01"),
            TmdbItem(id = 1399, mediaType = "tv", name = "Game of Thrones", popularity = 150.0, voteCount = 20000, voteAverage = 8.4, firstAirDate = "2011-04-17"),
        )
        assertEquals(1399, Tmdb.rank("got", items, alias = Ranking.alias("got")).first().id)
    }

    @Test fun myListNudge() {
        val items = listOf(
            TmdbItem(id = 1, mediaType = "tv", name = "From", popularity = 60.0, voteCount = 900, voteAverage = 7.7, firstAirDate = "2022-02-20"),
            TmdbItem(id = 2, mediaType = "movie", title = "From", popularity = 60.0, voteCount = 900, voteAverage = 7.7, releaseDate = "2022-02-20"),
        )
        assertEquals(2, Tmdb.rank("from", items, saved = setOf("movie/2")).first().id)
    }

    @Test fun actorsMustMatchTheName() {
        val hits = listOf(
            TmdbPersonHit(1, "person", "Pedro Pascal", department = "Acting", popularity = 80.0),
            TmdbPersonHit(2, "person", "Someone Else", department = "Acting", popularity = 300.0),
            TmdbPersonHit(3, "person", "Pedro Almodovar Lookalike", department = "Acting", popularity = 2.0),
        )
        assertEquals(listOf("Pedro Pascal", "Pedro Almodovar Lookalike"), People.actors(hits, query = "pedro").map { it.name })
        assertEquals(listOf("Pedro Pascal"), People.actors(hits, query = "pedro pasal").map { it.name })
    }
}
