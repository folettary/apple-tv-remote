package app.tvremote.core.search

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TmdbPeopleTest {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Test fun searchKeepsActorsOnly() {
        val body = """{"results":[
            {"id":1,"media_type":"person","name":"Pedro Pascal","known_for_department":"Acting","popularity":80,
             "profile_path":"/p.jpg","known_for":[{"id":100088,"media_type":"tv","name":"The Last of Us"},{"id":558449,"media_type":"movie","title":"Gladiator II"},{"id":3,"media_type":"tv","name":"Third"}]},
            {"id":2,"media_type":"person","name":"Some Director","known_for_department":"Directing","popularity":90},
            {"id":3,"media_type":"tv","name":"A Show"},
            {"id":4,"media_type":"person","name":"Minor Actor","known_for_department":"Acting","popularity":1}
        ]}"""
        val people = People.actors(json.decodeFromString<TmdbPeoplePage>(body).results)
        assertEquals(listOf("Pedro Pascal", "Minor Actor"), people.map { it.name })
        assertEquals(listOf("The Last of Us", "Gladiator II"), people[0].knownFor)
        assertEquals("https://image.tmdb.org/t/p/w185/p.jpg", people[0].photo)
    }

    @Test fun selfRoles() {
        assertTrue(People.playsSelf("Self"))
        assertTrue(People.playsSelf("Self - Guest"))
        assertTrue(People.playsSelf("Himself (archive footage)"))
        assertTrue(People.playsSelf("Herself"))
        assertFalse(People.playsSelf("Joel Miller"))
        assertFalse(People.playsSelf("Selfridge"))
        assertFalse(People.playsSelf("Ghost Host Hank"))
    }

    @Test fun filmographyDropsGuestSpotsAndSortsNewestFirst() {
        val cast = listOf(
            TmdbCastCredit(1, "movie", title = "Old Movie", releaseDate = "2014-05-01", character = "Max"),
            TmdbCastCredit(2, "tv", name = "Big Show", firstAirDate = "2023-01-15", character = "Joel", episodeCount = 16),
            TmdbCastCredit(2, "tv", name = "Big Show", firstAirDate = "2023-01-15", character = "Joel (voice)", episodeCount = 1),
            TmdbCastCredit(3, "tv", name = "Late Night", firstAirDate = "2015-01-01", character = "Guest", genreIds = listOf(10767)),
            TmdbCastCredit(4, "movie", title = "Awards Night", releaseDate = "2024-03-01", character = "Self"),
            TmdbCastCredit(5, "movie", title = "Announced", character = "Lead"),
            TmdbCastCredit(6, "movie", title = "New Movie", releaseDate = "2025-07-25", character = "Reed"),
        )
        val f = People.filmography(cast)
        assertEquals(listOf("New Movie", "Big Show", "Old Movie", "Announced"), f.map { it.item.name ?: it.item.title })
        assertEquals("Joel / Joel (voice)", f[1].character)
    }

    @Test fun seriesCastIsWhoIsInItMost() {
        val members = listOf(
            TmdbCastMember(1, "Guest Star", order = 0, totalEpisodes = 1, roles = listOf(TmdbRole("Visitor", 1))),
            TmdbCastMember(2, "Lead", order = 3, totalEpisodes = 16, roles = listOf(TmdbRole("Joel", 16))),
            TmdbCastMember(3, "Second", order = 1, totalEpisodes = 16, roles = listOf(TmdbRole("Ellie", 16))),
        )
        val c = People.cast(members, series = true)
        assertEquals(listOf("Second", "Lead", "Guest Star"), c.map { it.name })
        assertEquals("Ellie", c[0].character)
        val movie = People.cast(members.map { it.copy(character = "Part ${it.id}") }, series = false, max = 2)
        assertEquals(listOf("Guest Star", "Second"), movie.map { it.name })
    }

    /** SNL lists its own cast as "Self - Various Characters"; they were dropped for a few uncredited writers. */
    @Test fun sketchShowPlayersAreItsCast() {
        val members = listOf(
            TmdbCastMember(1, "Kenan Thompson", order = 0, totalEpisodes = 460, roles = listOf(TmdbRole("Self - Various Characters", 460))),
            TmdbCastMember(2, "Musical Guest", order = 1, totalEpisodes = 500, roles = listOf(TmdbRole("Self - Musical Guest", 500))),
            TmdbCastMember(3, "A Writer", order = 2, totalEpisodes = 80, roles = listOf(TmdbRole("Bank Robber / Clerk (uncredited)", 80))),
        )
        val c = People.cast(members, series = true)
        assertEquals(listOf("Kenan Thompson", "A Writer"), c.map { it.name })
        // A player has no one part.
        assertEquals(listOf("", "Bank Robber"), c.map { it.character })
        assertEquals("Passerby", People.shortPart("Passerby (uncredited)"))
        val films = People.filmography(listOf(
            TmdbCastCredit(1667, "tv", name = "Saturday Night Live", firstAirDate = "1975-10-11", character = "Self - Various Characters", episodeCount = 460),
            TmdbCastCredit(2, "tv", name = "One Night", firstAirDate = "2015-01-01", character = "Self - Various Characters", episodeCount = 1),
        ))
        assertEquals(listOf("Saturday Night Live"), films.map { it.item.name })
    }

    @Test fun seriesRunYears() {
        assertEquals("2017–2022", TmdbItem(1, "tv", firstAirDate = "2017-07-21", status = "Ended", lastAirDate = "2022-04-29").runYears())
        assertEquals("2020", TmdbItem(1, "tv", firstAirDate = "2020-01-12", status = "Ended", lastAirDate = "2020-03-08").runYears())
        assertEquals("2023–", TmdbItem(1, "tv", firstAirDate = "2023-01-15", status = "Returning Series", lastAirDate = "2025-05-25").runYears())
        assertEquals("2014–2015", TmdbItem(1, "tv", firstAirDate = "2014-01-01", status = "Canceled", lastAirDate = "2015-06-01").runYears())
    }
}
