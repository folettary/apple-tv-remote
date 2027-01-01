package app.tvremote.core.search

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.LocalDate

/** One movie or series from TMDB. */
@Serializable
data class TmdbItem(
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
    /** Series details only: "Ended", "Canceled", "Returning Series"... */
    val status: String? = null,
    @SerialName("last_air_date") val lastAirDate: String? = null,
    /** Where a series was made ("US", "GB"); tells same-named titles apart. */
    @SerialName("origin_country") val originCountry: List<String> = emptyList(),
    @SerialName("backdrop_path") val backdropPath: String? = null,
    /** Movie details only: how long it runs, in minutes. */
    val runtime: Int? = null,
    /** Details only; lists give [genreIds]. */
    val genres: List<TmdbGenre> = emptyList(),
) {
    val isCartoon: Boolean get() = genres.any { it.id == ANIMATION } || ANIMATION in genreIds

    fun isSeries(fallbackType: String? = null) = (mediaType ?: fallbackType) == "tv"

    /**
     * A series' run from its details: "2017–2022" once it has ended, "2023–" while it runs,
     * "2009" for one that ended the year it began. Null without a first air date.
     */
    fun runYears(): String? {
        val from = firstAirDate?.take(4)?.toIntOrNull() ?: return null
        val ended = status == "Ended" || status == "Canceled"
        val to = lastAirDate?.take(4)?.toIntOrNull()
        return when {
            !ended || to == null -> "$from–"
            to <= from -> "$from"
            else -> "$from–$to"
        }
    }

    /**
     * As a catalog [Show]. Its id is TMDB's ("tv/1399", "movie/603"), which the Streaming
     * Availability API also accepts, so where-to-watch links can be looked up later.
     */
    fun toShow(fallbackType: String? = null): Show {
        val series = isSeries(fallbackType)
        val year = (if (series) firstAirDate else releaseDate)?.take(4)?.toIntOrNull()
        return Show(
            id = "${if (series) "tv" else "movie"}/$id",
            title = (if (series) name else title) ?: name ?: title ?: "",
            showType = if (series) "series" else "movie",
            overview = overview.orEmpty(),
            releaseYear = if (series) null else year,
            firstAirYear = if (series) year else null,
            rating = if (voteCount >= 20) (voteAverage * 10).toInt() else null,
            imageSet = posterPath?.let(Tmdb::posterSet),
            country = originCountry.firstOrNull(),
            kind = if (series) null else Tmdb.movieKind(genreIds, title ?: name ?: ""),
            premiered = if (series) firstAirDate?.takeIf { it.isNotBlank() } else null,
            wide = backdropPath?.takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/w1280$it" },
            minutes = runtime?.takeIf { it > 0 },
        )
    }
}

/** TMDB's genre id for animation, for shows and movies alike. */
private const val ANIMATION = 16

@Serializable
data class TmdbGenre(val id: Int = 0, val name: String = "")

@Serializable
internal data class TmdbPage(val results: List<TmdbItem> = emptyList())

/** A channel sold inside Prime Video: its name ("MGM+"), TMDB's provider id for it, and its logo. */
/** A search's answer: titles best first, matching actors, and whether the actors go above the titles. */
data class SearchResults(val titles: List<TmdbItem>, val people: List<Person>, val peopleFirst: Boolean)

data class PrimeChannel(val name: String, val providerId: Int, val logo: String?)

@Serializable
data class TmdbProvider(
    @SerialName("provider_id") val id: Int,
    @SerialName("provider_name") val name: String,
    @SerialName("logo_path") val logoPath: String? = null,
    @SerialName("display_priority") val displayPriority: Int = 999,
)

@Serializable
internal data class TmdbRegionProviders(
    val flatrate: List<TmdbProvider> = emptyList(),
    val free: List<TmdbProvider> = emptyList(),
    val ads: List<TmdbProvider> = emptyList(),
    val rent: List<TmdbProvider> = emptyList(),
    val buy: List<TmdbProvider> = emptyList(),
)

@Serializable
internal data class TmdbProviders(val results: Map<String, TmdbRegionProviders> = emptyMap())

@Serializable
internal data class TmdbProviderList(val results: List<TmdbProvider> = emptyList())

/** A genre as one chip, with its TMDB ids for series and for movies (they differ). */
data class Genre(val label: String, val tv: List<Int>, val movie: List<Int>) {
    fun matches(item: TmdbItem, type: String): Boolean {
        val ids = if (type == "tv") tv else movie
        return item.genreIds.any { it in ids }
    }
}

@Serializable
internal data class TmdbFind(
    @SerialName("tv_results") val tv: List<TmdbItem> = emptyList(),
    @SerialName("movie_results") val movie: List<TmdbItem> = emptyList(),
)

@Serializable
internal data class TmdbReleaseDate(
    val type: Int = 0,
    @SerialName("release_date") val releaseDate: String? = null,
    val note: String? = null,
)

@Serializable
internal data class TmdbCountryReleases(@SerialName("iso_3166_1") val country: String = "", @SerialName("release_dates") val dates: List<TmdbReleaseDate> = emptyList())

@Serializable
internal data class TmdbReleaseDates(val results: List<TmdbCountryReleases> = emptyList())

@Serializable
internal data class TmdbEpisodeRef(
    @SerialName("air_date") val airDate: String? = null,
    @SerialName("season_number") val season: Int = 0,
    @SerialName("episode_number") val episode: Int = 0,
)

@Serializable
internal data class TmdbTvSeasons(
    @SerialName("next_episode_to_air") val nextEpisodeToAir: TmdbEpisodeRef? = null,
    val seasons: List<TmdbSeasonRef> = emptyList(),
)

/**
 * A series' seasons by date: [nextSeason] premieres on [nextDate] (its first episode, still to
 * come; null when no new season is dated), and the latest season that has started began on
 * [latestStart] ("2026-12-04"), or null.
 */
data class SeasonDates(val nextSeason: Int?, val nextDate: String?, val latestStart: String?)

@Serializable
internal data class TmdbTvDetails(
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("last_episode_to_air") val lastEpisodeToAir: TmdbEpisodeRef? = null,
    @SerialName("next_episode_to_air") val nextEpisodeToAir: TmdbEpisodeRef? = null,
    val networks: List<TmdbNetwork> = emptyList(),
)

@Serializable
data class TmdbEpisode(
    @SerialName("season_number") val season: Int = 0,
    @SerialName("episode_number") val number: Int = 0,
    val name: String? = null,
    val overview: String? = null,
    @SerialName("air_date") val airDate: String? = null,
    @SerialName("still_path") val stillPath: String? = null,
    @SerialName("runtime") val minutes: Int? = null,
) {
    /** The episode's still, sharp at phone width. */
    val still: String? get() = stillPath?.takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/w780$it" }
}

@Serializable
data class TmdbImage(
    @SerialName("file_path") val path: String = "",
    /** null: no language, meaning no title printed on it. */
    @SerialName("iso_639_1") val lang: String? = null,
    @SerialName("vote_average") val votes: Double = 0.0,
    val width: Int = 0,
    val height: Int = 0,
)

@Serializable
internal data class TmdbImages(val backdrops: List<TmdbImage> = emptyList(), val stills: List<TmdbImage> = emptyList())

@Serializable
internal data class TmdbPosters(val posters: List<TmdbImage> = emptyList())

@Serializable
internal data class TmdbNoteDetails(
    @SerialName("last_episode_to_air") val lastEpisodeToAir: TmdbEpisodeRef? = null,
    @SerialName("number_of_seasons") val seasonCount: Int? = null,
    val images: TmdbPosters = TmdbPosters(),
)

/** What a title's card says beyond its list entry: how many seasons are out (series), and its posters with no name printed on them. */
data class TitleFacts(val seasonsOut: Int?, val barePosters: List<String>)

@Serializable
internal data class TmdbRuntime(val runtime: Int? = null)

@Serializable
internal data class TmdbSeasonRef(
    @SerialName("season_number") val number: Int = 0,
    @SerialName("air_date") val airDate: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
)

@Serializable
internal data class TmdbSeasonDetail(val episodes: List<TmdbEpisode> = emptyList())

@Serializable
internal data class TmdbNetwork(val name: String? = null, val id: Int = 0)

@Serializable
internal data class TmdbSeriesBase(
    val name: String? = null,
    val status: String? = null,
    val overview: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    val networks: List<TmdbNetwork> = emptyList(),
    val seasons: List<TmdbSeasonRef> = emptyList(),
    @SerialName("external_ids") val externalIds: TmdbExternalIds? = null,
)

/** A series and all its episodes, from TMDB. */
data class TmdbSeries(
    val id: Int,
    val name: String,
    /** "Returning Series", "Ended", "Canceled", "In Production", "Planned" or "Pilot". */
    val status: String?,
    val firstAirDate: String?,
    val posterPath: String?,
    val overview: String?,
    /** Where it airs or streams, e.g. "Netflix" or "HBO". */
    val networks: List<String>,
    val imdbId: String?,
    val episodes: List<TmdbEpisode>,
    /** Each season's own cover, by season number; seasons without one are left out. */
    val seasonPosters: Map<Int, String> = emptyMap(),
    /** TMDB's ids of [networks], to find the app it streams on (see [Tmdb.servicesOn]). */
    val networkIds: List<Int> = emptyList(),
) {
    val ended: Boolean get() = status == "Ended" || status == "Canceled"
    val poster: String? get() = posterPath?.takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/w342$it" }
}

/** A coming release: the date, and the app when TMDB's note names one (movies only). */
/** [networks]: for a series, where TMDB says it airs (its date is that network's). */
/**
 * [theatrical]: a movie that comes out to rent or buy (premium on demand), not on a streaming app:
 * it opened in theaters and its digital release has no note, or the note says so ("VOD").
 */
data class DigitalRelease(val date: java.time.LocalDate, val note: String?, val networks: List<String> = emptyList(), val theatrical: Boolean = false)

/** A movie at home: the apps it streams on [later], and its latest digital release ([recent], last two weeks). See [Tmdb.homeReleases]. */
data class HomeReleases(val later: List<DigitalRelease>, val recent: DigitalRelease?)

/** A new series on streaming services' own networks ([networkIds]), out on [date]. See [Tmdb.justPremiered]. */
data class FreshOriginal(val date: java.time.LocalDate, val networkIds: List<Int>)

@Serializable
internal data class TmdbExternalIds(@SerialName("imdb_id") val imdbId: String? = null)

/**
 * The Movie Database (themoviedb.org): free search, trending and where-to-watch lists
 * (from JustWatch), with no monthly cap. Needs a free "API Read Access Token".
 */
class Tmdb(
    private val token: String,
    private val country: String = "US",
    private val http: OkHttpClient = LanHttp.client,
) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val base = "https://api.themoviedb.org/3"

    private fun get(path: String, params: Map<String, String> = emptyMap()): String {
        val url = "$base/$path".toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").header("accept", "application/json").build()
        return http.newCall(req).execute().use { resp ->
            when (resp.code) {
                401 -> throw IOException("The TMDB key was rejected.")
                429 -> throw IOException("Too many searches at once. Try again in a moment.")
            }
            if (!resp.isSuccessful) throw IOException("Search failed (HTTP ${resp.code})")
            resp.body!!.string()
        }
    }

    /** Movies and series whose title matches, most relevant first. */
    suspend fun search(query: String): List<TmdbItem> = withContext(Dispatchers.IO) {
        json.decodeFromString<TmdbPage>(
            get("search/multi", mapOf("query" to query, "include_adult" to "false", "language" to "en-US", "page" to "1")),
        ).results.filter { it.mediaType == "tv" || it.mediaType == "movie" }
    }

    /** Titles that match, plus up to three actors whose name matches: one search for both. */
    suspend fun searchWithPeople(query: String): Pair<List<TmdbItem>, List<Person>> = withContext(Dispatchers.IO) {
        val body = get("search/multi", mapOf("query" to query, "include_adult" to "false", "language" to "en-US", "page" to "1"))
        val titles = json.decodeFromString<TmdbPage>(body).results.filter { it.mediaType == "tv" || it.mediaType == "movie" }
        titles to People.actors(json.decodeFromString<TmdbPeoplePage>(body).results, query = query)
    }

    /**
     * Discover's search: titles ranked best first (see [rank]; [saved] ids get a nudge) and matching
     * actors. When nothing matches well (a typo, "and" for "&", a trailing abbreviation) it makes one
     * looser search and merges it in, still ranked against what was typed. Only free TMDB calls.
     */
    suspend fun smartSearch(query: String, saved: Set<String> = emptySet()): Pair<List<TmdbItem>, List<Person>> =
        searchAll(query, saved).let { it.titles to it.people }

    /**
     * [smartSearch], plus whether the actors belong above the titles: only when the best actor is a
     * better answer than the best title ("tom hanks", not "pitt" or "the bear"). A short start of a
     * word (under four letters, still being typed) keeps only well-known titles and actors that
     * match it well, so the first letters don't fill the list with obscure namesakes.
     */
    suspend fun searchAll(query: String, saved: Set<String> = emptySet()): SearchResults {
        var (titles, people) = searchWithPeople(query)
        fun merge(more: List<TmdbItem>) {
            titles = titles + more.filter { m -> titles.none { it.id == m.id && it.mediaType == m.mediaType } }
        }
        // A known abbreviation TMDB doesn't find ("got"): also search what it stands for.
        val alias = Ranking.alias(query)
        if (alias != null) runCatching { searchWithPeople(alias) }.getOrNull()?.let { merge(it.first) }
        val weak = alias == null && people.isEmpty() && titles.none { Ranking.match(query, it.name ?: it.title ?: "") >= 50 }
        val looser = if (weak) Ranking.loosen(query) else null
        if (looser != null) runCatching { searchWithPeople(looser) }.getOrNull()?.let { (more, morePeople) ->
            merge(more)
            people = morePeople.filter { Ranking.match(query, it.name) >= 50 }
        }
        var ranked = rank(query, titles, saved, alias)
        if (alias == null && Ranking.isPartial(query)) {
            ranked = wellKnownStarts(query, ranked, saved)
            people = people.filter { it.popularity >= 5.0 }
        }
        // The title itself was typed ("the bear", "severance"): only well-known actors share the
        // list, not every namesake (the animals credited as Bart the Bear, Joan Severance).
        if (ranked.firstOrNull()?.let { Ranking.match(query, it.name ?: it.title ?: "") } == 100) people = people.filter { it.popularity >= 8.0 }
        return SearchResults(ranked, people, peopleFirst = peopleGoFirst(query, ranked, people))
    }

    /** An actor and their acting roles in shows and movies, newest first. */
    suspend fun filmography(personId: Int): Filmography = withContext(Dispatchers.IO) {
        val p = json.decodeFromString<TmdbPersonDetails>(get("person/$personId", mapOf("language" to "en-US", "append_to_response" to "combined_credits")))
        Filmography(Person(p.id, p.name.orEmpty(), People.photo(p.profilePath)), People.filmography(p.credits.cast))
    }

    /** A title's main cast ("tv/1399" or "movie/603"); a series counts every season, not just the latest. */
    suspend fun cast(showId: String, max: Int = 10): List<Person> = withContext(Dispatchers.IO) {
        val series = showId.startsWith("tv/")
        val path = if (series) "$showId/aggregate_credits" else "$showId/credits"
        People.cast(json.decodeFromString<TmdbCast>(get(path, mapOf("language" to "en-US"))).cast, series, max)
    }

    /** What's trending this week: [type] is "all", "tv" or "movie". */
    suspend fun trending(type: String, page: Int = 1): List<TmdbItem> = withContext(Dispatchers.IO) {
        json.decodeFromString<TmdbPage>(get("trending/$type/week", mapOf("language" to "en-US", "page" to "$page")))
            .results.map { if (it.mediaType == null) it.copy(mediaType = type) else it }
            .filter { it.mediaType == "tv" || it.mediaType == "movie" }
    }

    /**
     * Popular or new titles of [type] ("tv" or "movie") streaming on [providerIds], optionally in
     * [genreIds]. [sort] is "popular" or "new" (or, for [keywords], "known": the best known of all time).
     * [keywords]: only titles tagged with one of these.
     */
    suspend fun discover(type: String, providerIds: List<Int>, genreIds: List<Int>, sort: String, page: Int = 1, keywords: List<Int> = emptyList()): List<TmdbItem> =
        withContext(Dispatchers.IO) {
            val today = java.time.LocalDate.now().toString()
            val dateField = if (type == "tv") "first_air_date" else "primary_release_date"
            val params = buildMap {
                put("watch_region", country)
                put("with_watch_providers", providerIds.joinToString("|"))
                put("with_watch_monetization_types", "flatrate|free|ads")
                put("language", "en-US")
                put("page", "$page")
                put("include_adult", "false")
                if (genreIds.isNotEmpty()) put("with_genres", genreIds.joinToString("|"))
                if (keywords.isNotEmpty()) {
                    // Tagged titles are few and old: how long ago a show last aired says nothing here.
                    put("with_keywords", keywords.joinToString("|"))
                    put("$dateField.lte", today)
                    put("vote_count.gte", "5")
                    put("sort_by", when (sort) { "new" -> "$dateField.desc"; "known" -> "vote_count.desc"; else -> "popularity.desc" })
                } else if (sort == "new" && type == "tv") {
                    // Shows with an episode out in the last six weeks (a new season counts, not just
                    // a premiere); the caller orders them by when their latest season began.
                    put("air_date.gte", java.time.LocalDate.now().minusDays(42).toString())
                    put("air_date.lte", today)
                    put("without_genres", NotShows)
                    put("sort_by", "popularity.desc")
                    put("vote_count.gte", "5")
                } else if (sort == "new") {
                    put("sort_by", "$dateField.desc")
                    put("$dateField.lte", today)
                    put("vote_count.gte", "5")
                } else {
                    put("sort_by", "popularity.desc")
                }
            }
            json.decodeFromString<TmdbPage>(get("discover/$type", params)).results.map { it.copy(mediaType = type) }
        }

    /**
     * Coming soon: series premiering on a streaming service's own network ([networkIds]), or
     * movies already scheduled on [providerIds]. Soonest first.
     */
    suspend fun discoverSoon(type: String, networkIds: List<Int>, providerIds: List<Int>, genreIds: List<Int>, page: Int = 1): List<TmdbItem> =
        withContext(Dispatchers.IO) {
            val today = java.time.LocalDate.now()
            val params = buildMap {
                put("language", "en-US")
                put("page", "$page")
                put("include_adult", "false")
                if (genreIds.isNotEmpty()) put("with_genres", genreIds.joinToString("|"))
                if (type == "tv") {
                    put("with_networks", networkIds.joinToString("|"))
                    put("without_genres", NotShows)
                    put("first_air_date.gte", today.plusDays(1).toString())
                    put("first_air_date.lte", today.plusMonths(6).toString())
                    put("sort_by", "popularity.desc")
                } else {
                    put("watch_region", country)
                    put("with_watch_providers", providerIds.joinToString("|"))
                    put("primary_release_date.gte", today.plusDays(1).toString())
                    put("primary_release_date.lte", today.plusMonths(6).toString())
                    put("sort_by", "popularity.desc")
                }
            }
            json.decodeFromString<TmdbPage>(get("discover/$type", params)).results.map { it.copy(mediaType = type) }
        }

    /**
     * Coming soon, new seasons: series already running on [networkIds] (premiered two months or
     * more ago) with an episode dated in the next [days] days, most popular first. Which of them is
     * a season's first episode is for [seasonDates] to say.
     */
    suspend fun discoverSeasonsSoon(networkIds: List<Int>, genreIds: List<Int>, page: Int = 1, days: Long = 120): List<TmdbItem> =
        withContext(Dispatchers.IO) {
            val today = java.time.LocalDate.now()
            val params = buildMap {
                put("language", "en-US")
                put("page", "$page")
                put("include_adult", "false")
                put("with_networks", networkIds.joinToString("|"))
                put("without_genres", NotShows)
                put("air_date.gte", today.plusDays(1).toString())
                put("air_date.lte", today.plusDays(days).toString())
                put("first_air_date.lte", today.minusDays(60).toString())
                put("sort_by", "popularity.desc")
                if (genreIds.isNotEmpty()) put("with_genres", genreIds.joinToString("|"))
            }
            json.decodeFromString<TmdbPage>(get("discover/tv", params)).results.map { it.copy(mediaType = "tv") }
        }

    /** A series' next season premiere and when its latest season began (see [SeasonDates]). One call. */
    suspend fun seasonDates(tvId: Int, today: java.time.LocalDate = java.time.LocalDate.now()): SeasonDates = withContext(Dispatchers.IO) {
        val d = json.decodeFromString<TmdbTvSeasons>(get("tv/$tvId", mapOf("language" to "en-US")))
        val now = today.toString()
        val next = d.nextEpisodeToAir?.takeIf { it.episode == 1 && it.season >= 1 && (it.airDate ?: "") > now }
        val latest = d.seasons.filter { it.number >= 1 && !it.airDate.isNullOrBlank() && it.airDate!! <= now }.maxByOrNull { it.number }?.airDate
        SeasonDates(next?.season, next?.airDate, latest)
    }

    /** Movies with a digital (streaming/on-demand) release in the country over the next four months. */
    suspend fun discoverDigitalSoon(genreIds: List<Int>, page: Int = 1): List<TmdbItem> = withContext(Dispatchers.IO) {
        val today = java.time.LocalDate.now()
        val params = buildMap {
            put("language", "en-US")
            put("page", "$page")
            put("include_adult", "false")
            put("region", country.uppercase())
            put("with_release_type", "4")
            put("release_date.gte", today.plusDays(1).toString())
            put("release_date.lte", today.plusMonths(4).toString())
            put("sort_by", "popularity.desc")
            if (genreIds.isNotEmpty()) put("with_genres", genreIds.joinToString("|"))
        }
        json.decodeFromString<TmdbPage>(get("discover/movie", params)).results.map { it.copy(mediaType = "movie") }
    }

    /**
     * Movies opening in theaters all over the country in the next four months, best known first.
     * Two pages of them is all there is: after that come tiny releases nobody is waiting for.
     */
    suspend fun discoverTheatersSoon(genreIds: List<Int>, page: Int = 1): List<TmdbItem> = if (page > 2) emptyList() else withContext(Dispatchers.IO) {
        val today = java.time.LocalDate.now()
        val params = buildMap {
            put("language", "en-US")
            put("page", "$page")
            put("include_adult", "false")
            put("region", country.uppercase())
            put("with_release_type", "3")
            put("with_original_language", "en")
            put("release_date.gte", today.plusDays(1).toString())
            put("release_date.lte", today.plusMonths(4).toString())
            put("sort_by", "popularity.desc")
            if (genreIds.isNotEmpty()) put("with_genres", genreIds.joinToString("|"))
        }
        json.decodeFromString<TmdbPage>(get("discover/movie", params)).results.map { it.copy(mediaType = "movie") }
    }

    /** See [theatricalOpening]: the day a movie that isn't out anywhere yet opens in theaters here. */
    suspend fun opensInTheaters(movieId: Int, today: java.time.LocalDate = java.time.LocalDate.now()): java.time.LocalDate? = withContext(Dispatchers.IO) {
        val r = json.decodeFromString<TmdbReleaseDates>(get("movie/$movieId/release_dates"))
        Tmdb.theatricalOpening(r.results.firstOrNull { it.country.equals(country, true) }?.dates.orEmpty(), today)
    }

    /** The movie's next digital release in the country (after today), or null if none is listed. */
    suspend fun digitalRelease(movieId: Int): DigitalRelease? = withContext(Dispatchers.IO) {
        val r = json.decodeFromString<TmdbReleaseDates>(get("movie/$movieId/release_dates"))
        Tmdb.nextDigital(r.results.firstOrNull { it.country.equals(country, true) }?.dates.orEmpty(), java.time.LocalDate.now())
    }

    /**
     * When a title in Soon really arrives, or null if it's already out: anything TMDB lists as
     * watchable in the country (any app, any kind), a series with an episode that has aired, or a
     * movie already out digitally. Throws if TMDB can't answer, so callers leave it out.
     */
    suspend fun upcoming(item: TmdbItem, today: java.time.LocalDate = java.time.LocalDate.now()): DigitalRelease? {
        val type = item.mediaType ?: "tv"
        if (providers("$type/${item.id}").isNotEmpty()) return null
        if (type == "movie") return digitalRelease(item.id)?.takeIf { !it.date.isBefore(today) }
        val d = withContext(Dispatchers.IO) { json.decodeFromString<TmdbTvDetails>(get("tv/${item.id}")) }
        if (d.lastEpisodeToAir != null) return null
        val date = (d.nextEpisodeToAir?.airDate ?: d.firstAirDate)?.let { runCatching { java.time.LocalDate.parse(it.take(10)) }.getOrNull() } ?: return null
        return DigitalRelease(date, null, d.networks.mapNotNull { it.name }).takeIf { !date.isBefore(today) }
    }

    /**
     * A movie's TV premiere (TMDB release type 6) from three days ago on, whose note names the
     * channel ("Hallmark Channel"), or null. For recording on YouTube TV.
     */
    suspend fun tvPremiere(movieId: Int, today: java.time.LocalDate = java.time.LocalDate.now()): DigitalRelease? = withContext(Dispatchers.IO) {
        val r = json.decodeFromString<TmdbReleaseDates>(get("movie/$movieId/release_dates"))
        Tmdb.nextTv(r.results.firstOrNull { it.country.equals(country, true) }?.dates.orEmpty(), today)
    }

    /** For a movie that's out to rent or buy: the apps it's coming to ([laterOnApps]), and its latest release at home ([recentDigital]). */
    suspend fun homeReleases(movieId: Int, today: java.time.LocalDate = java.time.LocalDate.now()): HomeReleases = withContext(Dispatchers.IO) {
        val r = json.decodeFromString<TmdbReleaseDates>(get("movie/$movieId/release_dates"))
        val dates = r.results.firstOrNull { it.country.equals(country, true) }?.dates.orEmpty()
        HomeReleases(Tmdb.laterOnApps(dates, today), Tmdb.recentDigital(dates, today))
    }

    /** See [theatricalSince]: the day a movie opened in theaters here, while it's only in theaters. */
    suspend fun inTheatersSince(movieId: Int, today: java.time.LocalDate = java.time.LocalDate.now()): java.time.LocalDate? = withContext(Dispatchers.IO) {
        val r = json.decodeFromString<TmdbReleaseDates>(get("movie/$movieId/release_dates"))
        Tmdb.theatricalSince(r.results.firstOrNull { it.country.equals(country, true) }?.dates.orEmpty(), today)
    }

    /** A movie's digital release in the last two weeks (TMDB's where-to-watch can lag behind it), or null. */
    suspend fun justReleased(movieId: Int, today: java.time.LocalDate = java.time.LocalDate.now()): DigitalRelease? = withContext(Dispatchers.IO) {
        val r = json.decodeFromString<TmdbReleaseDates>(get("movie/$movieId/release_dates"))
        Tmdb.recentDigital(r.results.firstOrNull { it.country.equals(country, true) }?.dates.orEmpty(), today)
    }

    /** A series that came out on a streaming service's own network in the last two weeks ([freshOriginal]), or null. */
    suspend fun justPremiered(tvId: Int, today: java.time.LocalDate = java.time.LocalDate.now()): FreshOriginal? = withContext(Dispatchers.IO) {
        Tmdb.freshOriginal(json.decodeFromString<TmdbTvDetails>(get("tv/$tvId")), today)
    }

    /** Every streaming provider TMDB lists for the country, to find the ids of yours. */
    suspend fun allProviders(type: String): List<TmdbProvider> = withContext(Dispatchers.IO) {
        json.decodeFromString<TmdbProviderList>(get("watch/providers/$type", mapOf("watch_region" to country))).results
    }

    /**
     * Each service's logo (its app icon), by the app's service id: the service's main entry, not
     * its "with Ads", Kids or channel variants.
     */
    suspend fun serviceLogos(): Map<String, String> = withContext(Dispatchers.IO) {
        val all = listOf("tv", "movie").flatMap { runCatching { allProviders(it) }.getOrDefault(emptyList()) }.distinctBy { it.id }
        all.filter { !it.logoPath.isNullOrBlank() }
            .mapNotNull { p -> serviceId(p.name)?.let { it to p } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (sid, ps) ->
                val main = mainProviderNames[sid].orEmpty()
                val best = ps.minWith(compareBy<TmdbProvider>({ main.indexOf(it.name).let { i -> if (i < 0) 99 else i } }, { it.displayPriority }, { it.name.length }))
                "https://image.tmdb.org/t/p/original${best.logoPath}"
            }
    }

    /**
     * The channels sold inside Prime Video ("MGM Plus Amazon Channel" is MGM+), most watched first,
     * each with its logo: the channel's own entry when TMDB has one (MGM+), else the Prime channel's.
     */
    suspend fun primeChannels(): List<PrimeChannel> = withContext(Dispatchers.IO) {
        val all = listOf("tv", "movie").flatMap { runCatching { allProviders(it) }.getOrDefault(emptyList()) }.distinctBy { it.id }
        primeChannelsOf(all)
    }

    /** Where a title streams in the country: (provider, kind) with kind subscription, free, rent or buy. */
    suspend fun providers(showId: String): List<Pair<TmdbProvider, String>> = withContext(Dispatchers.IO) {
        providersIn(get("$showId/watch/providers"))
    }

    /**
     * Where one season of a series streams ("tv/1399", 2): a show can be on an app for only some
     * seasons (From's first three on Netflix, its newest only on MGM+). Same kinds as [providers].
     */
    suspend fun seasonProviders(showId: String, season: Int): List<Pair<TmdbProvider, String>> = withContext(Dispatchers.IO) {
        providersIn(get("$showId/season/$season/watch/providers"))
    }

    internal fun providersIn(body: String): List<Pair<TmdbProvider, String>> {
        val r = json.decodeFromString<TmdbProviders>(body).results[country] ?: return emptyList()
        return r.flatrate.map { it to "subscription" } + r.free.map { it to "free" } + r.ads.map { it to "free" } +
            r.rent.map { it to "rent" } + r.buy.map { it to "buy" }
    }

    /** A title's own record ("tv/1399" or "movie/603"): name, year, poster, overview. */
    suspend fun details(showId: String): TmdbItem = withContext(Dispatchers.IO) {
        json.decodeFromString<TmdbItem>(get(showId, mapOf("language" to "en-US"))).copy(mediaType = showId.substringBefore('/'))
    }

    /**
     * How long a movie ("movie/603") or one episode of a show ("tv/1399", [season], [episode])
     * runs, in minutes, or null when TMDB doesn't say.
     */
    suspend fun runtimeMinutes(showId: String, season: Int? = null, episode: Int? = null): Int? = withContext(Dispatchers.IO) {
        val path = if (showId.startsWith("tv/") && season != null && episode != null) "$showId/season/$season/episode/$episode" else showId
        json.decodeFromString<TmdbRuntime>(get(path)).runtime?.takeIf { it > 0 }
    }

    /**
     * A wide, full-size picture for the phone's media card: the episode's own still when
     * [season] and [episode] are given (and it has one), else the title's backdrop. Pictures
     * without words on them come first, so nothing clashes with the card's own text.
     */
    suspend fun wideImage(showId: String, season: Int? = null, episode: Int? = null): String? = withContext(Dispatchers.IO) {
        if (showId.startsWith("tv/") && season != null && episode != null) {
            val stills = runCatching {
                json.decodeFromString<TmdbImages>(get("$showId/season/$season/episode/$episode/images")).stills
            }.getOrDefault(emptyList())
            pickWide(stills)?.let { return@withContext "https://image.tmdb.org/t/p/original${it.path}" }
        }
        val backdrops = json.decodeFromString<TmdbImages>(get("$showId/images", mapOf("include_image_language" to "null,en"))).backdrops
        pickWide(backdrops)?.let { "https://image.tmdb.org/t/p/w1280${it.path}" }
    }

    /** A show's sharp wide pictures with no words on them ([pickClear]): the ends of their TMDB addresses. */
    suspend fun widePictures(showId: String): List<String> = withContext(Dispatchers.IO) {
        pickClear(json.decodeFromString<TmdbImages>(get("$showId/images", mapOf("include_image_language" to "null"))).backdrops).map { it.path }
    }

    /** [TitleFacts] for a title id like "tv/1399", in one request. */
    suspend fun titleFacts(showId: String): TitleFacts = withContext(Dispatchers.IO) {
        parseFacts(get(showId, mapOf("append_to_response" to "images", "include_image_language" to "null")), showId.startsWith("tv/"))
    }

    internal fun parseFacts(body: String, series: Boolean): TitleFacts {
        val d = json.decodeFromString<TmdbNoteDetails>(body)
        return TitleFacts(
            if (series) (d.lastEpisodeToAir?.season?.takeIf { it > 0 } ?: d.seasonCount)?.takeIf { it > 0 } else null,
            d.images.posters.filter { it.lang == null }.map { it.path },
        )
    }

    /** TMDB's id ("tv/1399") for an IMDb id, or null. */
    suspend fun findByImdb(imdbId: String): String? = withContext(Dispatchers.IO) {
        val r = json.decodeFromString<TmdbFind>(get("find/$imdbId", mapOf("external_source" to "imdb_id")))
        r.tv.firstOrNull()?.let { "tv/${it.id}" } ?: r.movie.firstOrNull()?.let { "movie/${it.id}" }
    }

    /** The IMDb id for a TMDB title id like "tv/1399". */
    suspend fun imdbId(showId: String): String? = withContext(Dispatchers.IO) {
        json.decodeFromString<TmdbExternalIds>(get("$showId/external_ids")).imdbId?.takeIf { it.startsWith("tt") }
    }

    /**
     * A series with every episode of every season (specials left out), in two calls for most
     * shows: the show itself, then up to 20 seasons at once via append_to_response.
     */
    suspend fun series(tvId: Int): TmdbSeries = withContext(Dispatchers.IO) {
        val base = json.decodeFromString<TmdbSeriesBase>(get("tv/$tvId", mapOf("language" to "en-US", "append_to_response" to "external_ids")))
        val seasons = base.seasons.filter { it.number > 0 }.distinctBy { it.number }.sortedBy { it.number }
        val listed = seasons.map { it.number }.chunked(20).flatMap { chunk ->
            val body = json.parseToJsonElement(get("tv/$tvId", mapOf("language" to "en-US", "append_to_response" to chunk.joinToString(",") { "season/$it" })))
                as? kotlinx.serialization.json.JsonObject ?: throw IOException("TMDB sent an unexpected reply")
            chunk.flatMap { n ->
                val season = body["season/$n"] ?: return@flatMap emptyList<TmdbEpisode>()
                json.decodeFromJsonElement(TmdbSeasonDetail.serializer(), season).episodes
            }
        }.filter { it.season > 0 && it.number > 0 }
        val episodes = listed.distinctBy { it.season to it.number }.associateByTo(mutableMapOf()) { it.season to it.number }
        val today = LocalDate.now()
        for (season in seasons) {
            val key = season.number to 1
            val premiere = episodes[key]
            if (!premiere?.airDate.isNullOrBlank()) continue
            // TMDB can announce a season before listing its premiere episode.
            val date = season.airDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: continue
            if (date.isBefore(today)) continue
            episodes[key] = premiere?.copy(airDate = date.toString())
                ?: TmdbEpisode(season = season.number, number = 1, airDate = date.toString())
        }
        TmdbSeries(
            id = tvId, name = base.name.orEmpty(), status = base.status, firstAirDate = base.firstAirDate?.takeIf { it.isNotBlank() },
            posterPath = base.posterPath, overview = base.overview, networks = base.networks.mapNotNull { it.name }, networkIds = base.networks.map { it.id },
            imdbId = base.externalIds?.imdbId?.takeIf { it.startsWith("tt") },
            episodes = episodes.values.sortedWith(compareBy({ it.season }, { it.number })),
            seasonPosters = seasons.mapNotNull { s -> s.posterPath?.takeIf { it.isNotBlank() }?.let { s.number to "https://image.tmdb.org/t/p/w342$it" } }.toMap(),
        )
    }

    /** TMDB's series id for an exact title (and year, when known): only when exactly one fits. */
    suspend fun seriesIdByTitle(title: String, year: Int?): Int? = withContext(Dispatchers.IO) {
        fun norm(t: String) = t.lowercase().replace("&", "and").filter { it.isLetterOrDigit() }
        val want = norm(title).ifEmpty { return@withContext null }
        val hits = json.decodeFromString<TmdbPage>(get("search/tv", mapOf("query" to title, "language" to "en-US"))).results
            .filter { norm(it.name ?: "") == want }
            .filter { h -> year == null || h.firstAirDate.isNullOrBlank() || (h.firstAirDate.take(4).toIntOrNull()?.let { kotlin.math.abs(it - year) <= 1 } ?: true) }
        hits.singleOrNull()?.id
    }

    companion object {
        /** [primeChannels] from TMDB's provider list. */
        /** The best wide picture: no words on it, landscape, big enough, then the best rated. */
        fun pickWide(images: List<TmdbImage>): TmdbImage? = images
            .filter { it.path.isNotBlank() && (it.width == 0 || it.width >= it.height) }
            .sortedWith(
                compareByDescending<TmdbImage> { it.lang == null }
                    .thenByDescending { it.width == 0 || it.width >= 1000 }
                    .thenByDescending { it.votes },
            ).firstOrNull()

        /** The wide pictures with no words on them that are at least full HD, best rated first, at most ten. */
        fun pickClear(images: List<TmdbImage>): List<TmdbImage> = images
            .filter { it.path.isNotBlank() && it.lang == null && it.width >= 1920 && it.height >= 1080 && it.width >= it.height * 1.6f }
            .sortedByDescending { it.votes }.take(10)

        fun primeChannelsOf(all: List<TmdbProvider>): List<PrimeChannel> {
            val own = all.filter { MyApps.primeChannelName(it.name) == null && !it.logoPath.isNullOrBlank() }
                .groupBy { MyApps.channelKey(it.name) }
            return all.mapNotNull { p -> MyApps.primeChannelName(p.name)?.let { it to p } }
                .distinctBy { MyApps.channelKey(it.first) }
                .sortedBy { it.second.displayPriority }
                .map { (name, p) ->
                    val logo = own[MyApps.channelKey(name)]?.minByOrNull { it.displayPriority }?.logoPath ?: p.logoPath
                    PrimeChannel(name, p.id, logo?.let { "https://image.tmdb.org/t/p/w154$it" })
                }
        }

        /** TMDB's name for each service's main entry, best first. */
        val mainProviderNames = mapOf(
            "netflix" to listOf("Netflix"), "hbo" to listOf("HBO Max", "Max"), "apple" to listOf("Apple TV", "Apple TV Plus", "Apple TV+"),
            "disney" to listOf("Disney Plus", "Disney+"), "paramount" to listOf("Paramount Plus", "Paramount+", "Paramount Plus Premium", "Paramount Plus Essential"),
            "peacock" to listOf("Peacock", "Peacock Premium", "Peacock Premium Plus"), "prime" to listOf("Amazon Prime Video", "Prime Video"),
            "hulu" to listOf("Hulu"), "youtubetv" to listOf("YouTube TV"), "youtube" to listOf("YouTube", "YouTube Premium"),
        )

        /** TMDB network ids of each service's own originals, for what's premiering there. */
        val networkIds = mapOf(
            "netflix" to listOf(213), "hbo" to listOf(49, 3186), "apple" to listOf(2552), "disney" to listOf(2739),
            "paramount" to listOf(4330), "peacock" to listOf(3353), "prime" to listOf(1024), "hulu" to listOf(453),
        )

        /**
         * A series that premiered in the last [days] days on nothing but streaming services' own
         * networks (The Twin, Netflix): TMDB's where-to-watch can lag a day or two behind, and its
         * network says where it is meanwhile. Not one that's also on a TV channel (BBC One and
         * Netflix): that date can be the channel's, in another country.
         */
        internal fun freshOriginal(d: TmdbTvDetails, today: java.time.LocalDate, days: Long = 14): FreshOriginal? {
            val date = d.firstAirDate?.let { runCatching { java.time.LocalDate.parse(it.take(10)) }.getOrNull() } ?: return null
            if (date.isAfter(today) || date.isBefore(today.minusDays(days))) return null
            val ids = d.networks.map { it.id }
            val own = networkIds.values.flatten()
            return if (ids.isNotEmpty() && ids.all { it in own }) FreshOriginal(date, ids) else null
        }

        /** The services whose own networks a series is on, by [networkIds]: where a show that isn't out yet will stream. */
        fun servicesOn(ids: List<Int>): List<String> = networkIds.filterValues { own -> own.any { it in ids } }.keys.toList()

        /** A poster in every size, from TMDB's path for it ("/abc.jpg"). */
        fun posterSet(path: String) = ImageSet(
            VerticalImage(
                w240 = "https://image.tmdb.org/t/p/w185$path", w360 = "https://image.tmdb.org/t/p/w342$path",
                w480 = "https://image.tmdb.org/t/p/w500$path", w600 = "https://image.tmdb.org/t/p/w500$path",
                w720 = "https://image.tmdb.org/t/p/w780$path",
            ),
        )

        val genres = listOf(
            Genre("Drama", listOf(18), listOf(18)),
            Genre("Comedy", listOf(35), listOf(35)),
            Genre("Action", listOf(10759), listOf(28, 12)),
            Genre("Sci-Fi", listOf(10765), listOf(878, 14)),
            Genre("Crime", listOf(80), listOf(80)),
            Genre("Thriller", listOf(9648), listOf(53, 9648)),
            Genre("Horror", emptyList(), listOf(27)),
            Genre("Romance", emptyList(), listOf(10749)),
            Genre("Animation", listOf(16), listOf(16)),
            Genre("Documentary", listOf(99), listOf(99)),
            Genre("Reality", listOf(10764), emptyList()),
            Genre("Family", listOf(10751, 10762), listOf(10751)),
        )

        private val concert = Regex("\\b(live|tour|concert)\\b", RegexOption.IGNORE_CASE)
        private val movieKinds = mapOf(
            28 to "Action", 12 to "Adventure", 35 to "Comedy", 80 to "Crime", 14 to "Fantasy", 36 to "History", 9648 to "Mystery",
            10402 to "Music", 10749 to "Romance", 878 to "Sci-Fi", 53 to "Thriller", 10752 to "War", 37 to "Western",
        )

        /**
         * What sort of movie it is, in a word or two, from its genre [ids] (TMDB lists the main one
         * first). What sets it apart goes first (a documentary, a concert, animation), "Drama" and
         * "Family" only when there's nothing more to say. Null when TMDB says nothing useful.
         */
        fun movieKind(ids: List<Int>, title: String): String? = when {
            10402 in ids && concert.containsMatchIn(title) -> "Concert"
            99 in ids -> "Documentary"
            16 in ids -> "Animation"
            27 in ids -> "Horror"
            35 in ids && 10749 in ids -> "Rom-com"
            else -> ids.firstNotNullOfOrNull { movieKinds[it] } ?: if (10751 in ids) "Family" else if (18 in ids) "Drama" else null
        }

        /** The earliest digital (type 4) release after [today]; null if it's already out digitally. */
        internal fun nextDigital(dates: List<TmdbReleaseDate>, today: java.time.LocalDate): DigitalRelease? {
            val digital = dates.filter { it.type == 4 }.mapNotNull { d ->
                d.releaseDate?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }?.let { it to d.note }
            }
            if (digital.any { !it.first.isAfter(today) }) return null
            return digital.minByOrNull { it.first }?.let { (date, note) -> digitalRelease(date, note, dates) }
        }

        /** Notes that say it's sold, not on a service: "VOD", "PVOD", "Digital", "Rent/Buy". */
        private val sold = Regex("\\b(p?vod|digital|on demand|rent|rental|buy|purchase)\\b", RegexOption.IGNORE_CASE)

        /** To rent or buy: its note says so, or it had theaters and nothing says which app it's for. */
        private fun digitalRelease(date: java.time.LocalDate, note: String?, dates: List<TmdbReleaseDate>): DigitalRelease {
            val says = note?.trim()?.takeIf { it.isNotEmpty() }
            val paid = if (says == null) dates.any { it.type == 2 || it.type == 3 } else serviceId(says) == null && sold.containsMatchIn(says)
            return DigitalRelease(date, says, theatrical = paid)
        }

        /**
         * A movie's coming digital releases (after [today]) whose note names an app the remote
         * opens ("Peacock"): out to rent or buy now, streaming on that app later. Soonest first.
         */
        internal fun laterOnApps(dates: List<TmdbReleaseDate>, today: java.time.LocalDate): List<DigitalRelease> =
            dates.filter { it.type == 4 && !it.note.isNullOrBlank() && serviceId(it.note) != null }.mapNotNull { d ->
                d.releaseDate?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }?.let { DigitalRelease(it, d.note!!.trim()) }
            }.filter { it.date.isAfter(today) }.sortedBy { it.date }

        /** The earliest TV (type 6) release from three days before [today] on that names its channel. */
        internal fun nextTv(dates: List<TmdbReleaseDate>, today: java.time.LocalDate): DigitalRelease? =
            dates.filter { it.type == 6 && !it.note.isNullOrBlank() }.mapNotNull { d ->
                d.releaseDate?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }?.let { DigitalRelease(it, d.note!!.trim()) }
            }.filter { !it.date.isBefore(today.minusDays(3)) }.minByOrNull { it.date }

        /**
         * The day a movie opened in theaters (TMDB types 2 and 3) while it's only in theaters: it
         * opened on or before [today], within the last [days] days, and isn't out digitally (type 4)
         * yet. Null otherwise.
         */
        internal fun theatricalSince(dates: List<TmdbReleaseDate>, today: java.time.LocalDate, days: Long = 150): java.time.LocalDate? {
            fun day(d: TmdbReleaseDate) = d.releaseDate?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            if (dates.any { it.type == 4 && day(it)?.isAfter(today) == false }) return null
            return dates.filter { it.type == 2 || it.type == 3 }.mapNotNull(::day)
                .filter { !it.isAfter(today) && !it.isBefore(today.minusDays(days)) }.minOrNull()
        }

        /**
         * The day after [today] a new movie opens in theaters: everywhere (type 3), or in a few (type 2)
         * when that's all that's listed. A few theaters having it early doesn't count as open. Null when
         * it's already open everywhere, out any other way, or old: a movie back in theaters isn't new.
         */
        internal fun theatricalOpening(dates: List<TmdbReleaseDate>, today: java.time.LocalDate): java.time.LocalDate? {
            fun days(vararg types: Int) = dates.filter { it.type in types }.mapNotNull { d -> d.releaseDate?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() } }
            if (days(3, 4, 5, 6).any { !it.isAfter(today) }) return null
            val few = days(2)
            if (few.any { it.isBefore(today.minusDays(90)) }) return null
            return days(3).minOrNull() ?: few.minOrNull()?.takeIf { it.isAfter(today) }
        }

        /** The latest digital (type 4) release on or before [today], within [days] days. */
        internal fun recentDigital(dates: List<TmdbReleaseDate>, today: java.time.LocalDate, days: Long = 14): DigitalRelease? =
            dates.filter { it.type == 4 }.mapNotNull { d ->
                d.releaseDate?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }?.let { digitalRelease(it, d.note, dates) }
            }.filter { !it.date.isAfter(today) && !it.date.isBefore(today.minusDays(days)) }.maxByOrNull { it.date }

        /** Our service id for a TMDB provider name, or null for services the app doesn't open. */
        fun serviceId(providerName: String): String? {
            val n = providerName.lowercase().trim()
            if ("channel" in n || "cinemax" in n) return null
            return when {
                n.startsWith("netflix") -> "netflix"
                n == "max" || n.startsWith("hbo max") || n == "hbo" -> "hbo"
                n.startsWith("apple tv") -> "apple"
                n.startsWith("disney") -> "disney"
                n.startsWith("paramount") -> "paramount"
                n.startsWith("peacock") -> "peacock"
                n.startsWith("amazon prime") || n == "amazon video" || n.startsWith("prime video") -> "prime"
                n.startsWith("hulu") -> "hulu"
                n.startsWith("youtube tv") -> "youtubetv"
                n == "youtube" || n.startsWith("youtube premium") -> "youtube"
                else -> null
            }
        }

        /**
         * Best first. How well the title matches counts most, but popularity counts enough that a
         * famous show found by its abbreviation or a typo beats an obscure title that happens to
         * contain the typed letters. Titles on My List ([saved] ids like "tv/2734") get a nudge.
         */
        /** How good an answer a title or an actor is: name match plus a capped popularity bonus. */
        fun relevance(match: Int, popularity: Double): Double = match + minOf(60.0, kotlin.math.ln(1 + popularity) * 12.0)

        /** Whether the best actor is a better answer than the best title (both scored by [relevance]). */
        fun peopleGoFirst(query: String, titles: List<TmdbItem>, people: List<Person>): Boolean {
            val p = people.firstOrNull() ?: return false
            val t = titles.firstOrNull() ?: return true
            return relevance(p.match, p.popularity) > relevance(Ranking.match(query, t.name ?: t.title ?: ""), t.popularity)
        }

        /** For the first letters of a word: only well-known titles that start with them (and saved ones). */
        fun wellKnownStarts(query: String, ranked: List<TmdbItem>, saved: Set<String>): List<TmdbItem> = ranked.filter {
            "${if (it.isSeries()) "tv" else "movie"}/${it.id}" in saved ||
                (Ranking.match(query, it.name ?: it.title ?: "") >= 75 && it.popularity >= 12.0 && it.posterPath != null)
        }

        /** TMDB genres that aren't shows to watch: talk (10767) and news (10763). */
        const val NotShows = "10767|10763"

        private val extraWords = Regex("(?i)\\b(podcast|fireplace|aftershow|after show)\\b")
        private val eventWords = Regex("(?i)\\b(oscars|academy awards|grammys|grammy awards|emmys|emmy awards|golden globes?|awards|rockin' eve|kennedy center honors|tony awards)\\b")

        /** A companion podcast, aftershow or ambience video rather than the show itself. */
        fun isExtra(title: String) = extraWords.containsMatchIn(title)

        private val englishSpeaking = setOf("US", "GB", "CA", "AU", "IE", "NZ")

        /**
         * Worth a place on Coming soon: made in an English-speaking country, or popular enough
         * here anyway (a big K-drama), so it isn't filled with other countries' local versions.
         */
        fun forComingSoon(item: TmdbItem): Boolean =
            !notComingSoonMaterial(item.name ?: item.title ?: "") &&
                (item.originCountry.isEmpty() || item.originCountry.any { it in englishSpeaking } || item.popularity >= 40.0)

        /** Not a show to look forward to: podcasts, aftershows, award shows, New Year's Eve specials. */
        fun notComingSoonMaterial(title: String) = isExtra(title) || eventWords.containsMatchIn(title)

        fun rank(query: String, items: List<TmdbItem>, saved: Set<String> = emptySet(), alias: String? = null): List<TmdbItem> {
            val nowYear = java.time.Year.now().value
            return items.withIndex().sortedByDescending { (i, it) ->
                val title = it.name ?: it.title ?: ""
                // A title an abbreviation stands for counts as its abbreviation ("got" for Game of Thrones).
                val viaAlias = alias?.let { a -> if (Ranking.match(a, title) >= 75) 80 else 0 } ?: 0
                var score = maxOf(Ranking.match(query, title), viaAlias).toDouble()
                score += minOf(60.0, kotlin.math.ln(1 + it.popularity) * 12.0)
                if (it.voteCount >= 20) score += (it.voteAverage - 6.0) * 3.0
                val year = (it.firstAirDate ?: it.releaseDate)?.take(4)?.toIntOrNull()
                // Out for a while and hardly anyone rated it: a home video, a short or a stub entry.
                if (it.voteCount < 5 && (year == null || year < nowYear)) score -= 10.0
                if (year != null) score += when {
                    year > nowYear -> 4.0
                    year >= nowYear - 2 -> 8.0
                    year >= nowYear - 10 -> 3.0
                    else -> 0.0
                }
                if ("${if (it.isSeries()) "tv" else "movie"}/${it.id}" in saved) score += 15.0
                // Companion podcasts, fireplace videos and entries with no poster are rarely what
                // anyone is looking for: below the real titles they share a name with.
                if (isExtra(title) && !isExtra(query)) score -= 30.0
                if (it.posterPath == null) score -= 20.0
                score - i * 0.5
            }.map { it.value }
        }
    }
}
