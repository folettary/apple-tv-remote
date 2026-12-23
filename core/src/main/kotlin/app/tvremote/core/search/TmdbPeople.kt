package app.tvremote.core.search

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A person as TMDB's search lists them, with the titles they're best known for. */
@Serializable
data class TmdbPersonHit(
    val id: Int,
    @SerialName("media_type") val mediaType: String? = null,
    val name: String? = null,
    @SerialName("profile_path") val profilePath: String? = null,
    @SerialName("known_for_department") val department: String? = null,
    val popularity: Double = 0.0,
    val adult: Boolean = false,
    @SerialName("known_for") val knownFor: List<TmdbItem> = emptyList(),
)

@Serializable
internal data class TmdbPeoplePage(val results: List<TmdbPersonHit> = emptyList())

/** One actor, for a search result, a title page's cast row or the top of their page. */
data class Person(
    val id: Int,
    val name: String,
    /** A small square-ish headshot, or null when TMDB has none. */
    val photo: String?,
    /** The character they play ("Joel Miller"), on a title's cast row; empty elsewhere. */
    val character: String = "",
    /** Two or three titles they're known for ("The Last of Us, Gladiator II"), in search. */
    val knownFor: List<String> = emptyList(),
    /** TMDB popularity and how well the name matched the search (0-100), for ranking against titles. */
    val popularity: Double = 0.0,
    val match: Int = 0,
)

/** One title in an actor's filmography, with the part they played. */
data class Credit(val item: TmdbItem, val character: String)

/** An actor and everything they've acted in, newest first. */
data class Filmography(val person: Person, val credits: List<Credit>)

@Serializable
internal data class TmdbCastCredit(
    val id: Int,
    @SerialName("media_type") val mediaType: String? = null,
    val title: String? = null,
    val name: String? = null,
    val overview: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    val popularity: Double = 0.0,
    @SerialName("vote_average") val voteAverage: Double = 0.0,
    @SerialName("vote_count") val voteCount: Int = 0,
    @SerialName("genre_ids") val genreIds: List<Int> = emptyList(),
    val character: String? = null,
    @SerialName("episode_count") val episodeCount: Int = 0,
) {
    fun toItem() = TmdbItem(
        id = id, mediaType = mediaType, title = title, name = name, overview = overview, releaseDate = releaseDate,
        firstAirDate = firstAirDate, posterPath = posterPath, popularity = popularity, voteAverage = voteAverage,
        voteCount = voteCount, genreIds = genreIds,
    )
}

@Serializable
internal data class TmdbCombinedCredits(val cast: List<TmdbCastCredit> = emptyList())

@Serializable
internal data class TmdbPersonDetails(
    val id: Int,
    val name: String? = null,
    @SerialName("profile_path") val profilePath: String? = null,
    @SerialName("combined_credits") val credits: TmdbCombinedCredits = TmdbCombinedCredits(),
)

@Serializable
internal data class TmdbRole(val character: String? = null, @SerialName("episode_count") val episodeCount: Int = 0)

@Serializable
internal data class TmdbCastMember(
    val id: Int,
    val name: String? = null,
    @SerialName("profile_path") val profilePath: String? = null,
    @SerialName("known_for_department") val department: String? = null,
    val character: String? = null,
    val roles: List<TmdbRole> = emptyList(),
    val order: Int = 999,
    @SerialName("total_episode_count") val totalEpisodes: Int = 0,
)

@Serializable
internal data class TmdbCast(val cast: List<TmdbCastMember> = emptyList())

object People {
    /** TMDB's genres for talk shows, news and reality TV: guest spots there aren't acting roles. */
    private val notActing = setOf(10767, 10763, 10764)

    fun photo(path: String?): String? = path?.takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/w185$it" }

    /** "Himself", "Self - Guest", "Herself (archive footage)": playing themselves, not a role. */
    fun playsSelf(character: String): Boolean {
        val c = character.lowercase()
        return Regex("""\b(self|himself|herself|themselves|themself)\b""").containsMatchIn(c) ||
            c.contains("archive footage") || c == "host" || c.startsWith("host ")
    }

    /** Playing themselves, and not one of the show's own players ("Self - Various Characters" is how SNL's cast is listed). */
    private fun onlyThemselves(character: String) = playsSelf(character) && !inTheCompany(character)
    private fun inTheCompany(character: String) = character.contains("Various Characters", ignoreCase = true)

    /** The part as it's said on a cast card: the first of several, without "(uncredited)"; none for a sketch show's players. */
    internal fun shortPart(character: String): String =
        if (inTheCompany(character)) "" else character.substringBefore(" / ").replace(Regex("""\s*\(uncredited\)""", RegexOption.IGNORE_CASE), "").trim()

    /**
     * How well [query] names a person: as [Ranking.match], but a whole surname ("pacino" for Al
     * Pacino) counts as much as the start of a name (Pacino Khan), so the famous one comes first.
     */
    fun nameMatch(query: String, name: String): Int {
        val m = Ranking.match(query, name)
        val q = Ranking.norm(query)
        return if (m < 75 && ' ' !in q && q.length >= 3 && Ranking.norm(name).split(' ').drop(1).contains(q)) 75 else m
    }

    /**
     * People from a search: actors only, at most [max]. With the typed [query], only names that
     * really match it (every word, a typo allowed) are kept, closest and best-known first.
     */
    fun actors(hits: List<TmdbPersonHit>, max: Int = 3, query: String? = null): List<Person> =
        hits.filter { it.mediaType == "person" && !it.adult && it.department == "Acting" && !it.name.isNullOrBlank() }
            .map { it to (query?.let { q -> nameMatch(q, it.name!!) } ?: 0) }
            .filter { (_, m) -> query == null || m >= 50 }
            // In a search, someone with no photo and hardly any following is almost never who's
            // meant (the animals credited as "The Bear", a crew member named Dexter).
            .filter { (h, _) -> query == null || h.profilePath != null || h.popularity >= 5.0 }
            .sortedByDescending { (h, m) -> m + minOf(60.0, kotlin.math.ln(1 + h.popularity) * 12.0) }
            .map { it.first }
            .take(max)
            .map { h ->
                Person(
                    id = h.id, name = h.name!!, photo = photo(h.profilePath),
                    knownFor = h.knownFor.mapNotNull { it.name ?: it.title }.filter { it.isNotBlank() }.distinct().take(2),
                    popularity = h.popularity,
                    match = query?.let { q -> nameMatch(q, h.name!!) } ?: 0,
                )
            }

    /**
     * Their acting roles as a filmography: no talk, news or reality shows, no playing themselves,
     * each title once (with every part they played in it), newest first, undated ones last.
     */
    internal fun filmography(cast: List<TmdbCastCredit>): List<Credit> =
        cast.asSequence()
            .filter { it.mediaType == "tv" || it.mediaType == "movie" }
            .filter { c -> c.genreIds.none { it in notActing } }
            .filter { c -> c.character.orEmpty().let { !playsSelf(it) || (inTheCompany(it) && c.episodeCount >= 10) } }
            .filter { !(it.name ?: it.title).isNullOrBlank() }
            .groupBy { "${it.mediaType}/${it.id}" }
            .map { (_, same) ->
                val first = same.maxBy { it.episodeCount }
                val parts = same.mapNotNull { it.character?.trim()?.takeIf { c -> c.isNotEmpty() } }.distinct()
                Credit(first.toItem(), parts.joinToString(" / "))
            }
            .sortedWith(
                compareBy<Credit> { (it.item.releaseDate ?: it.item.firstAirDate).isNullOrBlank() }
                    .thenByDescending { it.item.releaseDate ?: it.item.firstAirDate ?: "" }
                    .thenByDescending { it.item.popularity },
            )

    /** A title's main cast, billing order, at most [max]: for a series, who's in it most across every season. */
    internal fun cast(members: List<TmdbCastMember>, series: Boolean, max: Int = 10): List<Person> =
        members.asSequence()
            .filter { !it.name.isNullOrBlank() }
            .filter { m -> !onlyThemselves(m.character ?: m.roles.maxByOrNull { it.episodeCount }?.character.orEmpty()) }
            .let { s -> if (series) s.sortedWith(compareByDescending<TmdbCastMember> { it.totalEpisodes }.thenBy { it.order }) else s.sortedBy { it.order } }
            .distinctBy { it.id }
            .take(max)
            .map { m ->
                val part = m.character?.takeIf { it.isNotBlank() }
                    ?: m.roles.sortedByDescending { it.episodeCount }.mapNotNull { it.character?.takeIf { c -> c.isNotBlank() } }.firstOrNull()
                    ?: ""
                Person(m.id, m.name!!, photo(m.profilePath), character = shortPart(part))
            }
            .toList()
}
