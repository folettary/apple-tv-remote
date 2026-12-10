package app.tvremote.devices

import android.content.Context
import app.tvremote.core.search.Show
import app.tvremote.core.search.TvMaze
import app.tvremote.core.search.TvMazeIds
import app.tvremote.core.search.toShow
import app.tvremote.core.search.WatchOption
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/** A show or movie the user saved to My Shows. */
@Serializable
data class SavedTitle(
    val id: String,
    val title: String,
    val imdbId: String? = null,
    val poster: String? = null,
    val isSeries: Boolean = false,
    val year: Int? = null,
    val addedAt: Long = System.currentTimeMillis(),
    /** Episode keys like "S2E5" the user has watched (or marked as watched). */
    val watched: Set<String> = emptySet(),
    /** Ids this title was saved under before it moved to its TMDB id, so old links still find it. */
    val aliases: Set<String> = emptySet(),
)

/** A movie's "watched" mark, kept with episode keys so shows and movies share one watched record. */
const val MOVIE_KEY = "MOVIE"

/** The one id every screen uses for a title: TMDB's ("tv/1399", "movie/603"). */
fun isCanonicalId(id: String) = id.startsWith("tv/") || id.startsWith("movie/")

/** One episode with its air date (from TVmaze) and where to watch it. */
data class EpisodeItem(
    val season: Int,
    val number: Int,
    val title: String,
    val airDate: LocalDate?,
    val options: List<WatchOption>,
    /** Out (per TVmaze) but its link isn't saved yet; looked up when played. */
    val pendingLink: Boolean = false,
    /** What happens in it (TVmaze's summary), if known. */
    val summary: String? = null,
    /** A still from the episode (TVmaze), if there is one. */
    val still: String? = null,
) {
    val key: String get() = key(season, number)
    val playable: Boolean get() = options.isNotEmpty()
    val aired: Boolean get() = airDate?.let { !it.isAfter(LocalDate.now()) } ?: options.isNotEmpty()
    val isNew: Boolean get() = airDate?.let { !it.isBefore(LocalDate.now().minusDays(7)) && aired } ?: false
    val code: String get() = "S$season E$number"

    companion object {
        fun key(season: Int, number: Int) = "S${season}E$number"
    }
}

/** Where a series stands for the user, which decides how My Shows groups and sorts it. */
enum class Phase {
    /** Aired episodes the user hasn't watched. */
    READY,
    /** Caught up, and the next episode has a date. */
    UPCOMING,
    /** Nothing has come out yet. */
    NOT_RELEASED,
    /** Caught up; more is expected but not scheduled. */
    CAUGHT_UP,
    /** Caught up and the show has ended. */
    ENDED,
}

/** How a series is coming out right now, shown as a small badge. */
enum class Release(val label: String) {
    NOT_OUT("New show"),
    /** Mid-season, one episode at a time. */
    WEEKLY("Airing weekly"),
    /** Mid-season, released in batches (e.g. part 1 now, part 2 later). */
    IN_PARTS("Airing in parts"),
    /** Every episode of the latest season is out (dropped at once or finished airing); more may come. */
    ALL_OUT("All episodes out"),
    ENDED("Ended"),
}

/** What's going on with a series right now. */
data class SeriesStatus(
    val episodes: List<EpisodeItem>,
    val latest: EpisodeItem?,      // newest episode that has aired
    val nextUp: EpisodeItem?,      // first aired episode after the last one watched
    val unwatched: List<EpisodeItem>, // aired, after the last watched one
    val upcoming: EpisodeItem?,    // next episode not yet aired
    val released: Boolean,         // at least one episode is out
    val ended: Boolean,
    /** Next date something comes out: the next episode, or the premiere. */
    val nextDate: LocalDate?,
    val watchedCount: Int,
    val airedCount: Int,
    /** Null when there aren't enough air dates to tell. */
    val release: Release?,
    /** Schedule of the next season or premiere, when one is coming. */
    val schedule: Schedule? = null,
    /** e.g. "All 8 episodes Jan 15" or "10 episodes, weekly through Mar 5". */
    val scheduleDetail: String? = null,
) {
    val phase: Phase
        get() = when {
            !released -> Phase.NOT_RELEASED
            nextUp != null -> Phase.READY
            nextDate != null -> Phase.UPCOMING
            ended -> Phase.ENDED
            else -> Phase.CAUGHT_UP
        }
}

/** A series with its episodes and what TVmaze says about it. */
data class SeriesData(
    val show: Show,
    val episodes: List<EpisodeItem>,
    val tvStatus: String?,
    val premiere: LocalDate?,
    val poster: String? = null,
    /** Where it airs, e.g. "Prime Video". */
    val outlet: String? = null,
)

/** How the next season (or a new show) is scheduled to come out. */
enum class Schedule(val label: String) {
    WEEKLY("Weekly"),
    ALL_AT_ONCE("All at once"),
    IN_PARTS("In parts"),
    TBA("Schedule TBA"),
}

/**
 * My Shows: saved titles, watched-episode tracking and episode timelines.
 * Timelines combine the streaming API (where to watch each episode) with TVmaze (air dates)
 * and are cached for a few hours to stay well inside the free API limits.
 */
class Library(context: Context, private val hub: DeviceHub) {
    private val sp = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val tvMaze = TvMaze()

    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<SavedTitle>> = _items

    private data class Cached(val at: Long, val data: SeriesData)
    private val cache = ConcurrentHashMap<String, Cached>()

    // ---------------------------------------------------------------- My List snapshot
    // What My List last showed for each saved title, kept on the phone so the page draws at once
    // on the next open and checks for changes in the background. Only a cache (in the app's cache
    // folder, never the saved list or prefs): if it's lost, the page simply loads like before.
    private val snapDir = java.io.File(context.cacheDir, "mylist")
    private val seriesSnaps = ConcurrentHashMap<String, SeriesData>()
    private val movieSnaps = ConcurrentHashMap<String, DeviceHub.Availability>()
    /** TVmaze's own id for a show, so the next check is one call instead of a lookup and a fetch. */
    private val mazeIds = ConcurrentHashMap<String, Int>()
    private val _snapshotReady = MutableStateFlow(false)
    /** True once the saved snapshot has been read (a moment after the app starts). */
    val snapshotReady: StateFlow<Boolean> = _snapshotReady

    init {
        Thread {
            runCatching { readSnapshots() }
            _snapshotReady.value = true
        }.apply { name = "mylist-snapshot"; isDaemon = true }.start()
    }

    private fun snapFile(id: String) = java.io.File(snapDir, id.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json")

    private fun readSnapshots() {
        val files = snapDir.listFiles() ?: return
        for (f in files) {
            val snap = runCatching { json.decodeFromString<TitleSnap>(f.readText()) }.getOrNull() ?: continue
            snap.mazeId?.let { mazeIds.putIfAbsent(snap.id, it) }
            snap.series?.toData()?.let { seriesSnaps.putIfAbsent(snap.id, it) }
            snap.movie?.toAvailability()?.let { movieSnaps.putIfAbsent(snap.id, it) }
        }
    }

    private fun writeSnap(id: String) {
        if (!isSaved(id)) return
        val snap = TitleSnap(
            id = id, mazeId = mazeIds[id],
            series = seriesSnaps[id]?.let { SeriesSnap.of(it) },
            movie = movieSnaps[id]?.let { MovieSnap.of(it) },
        )
        runCatching {
            snapDir.mkdirs()
            val tmp = java.io.File(snapDir, snapFile(id).name + ".tmp")
            tmp.writeText(json.encodeToString(snap))
            tmp.renameTo(snapFile(id))
        }
    }

    private fun dropSnap(id: String) {
        seriesSnaps.remove(id); movieSnaps.remove(id); mazeIds.remove(id)
        runCatching { snapFile(id).delete() }
    }

    /** True when this show was checked in the last few hours, so My List needn't ask again. */
    fun isFresh(showId: String) = cache[showId]?.let { System.currentTimeMillis() - it.at < 3 * 3600_000L } == true

    /** A saved movie's last known availability (any age), so My List can draw it at once. */
    fun cachedMovie(id: String): DeviceHub.Availability? = movieSnaps[id]

    /** A movie's availability (the shared answer), remembered for My List's next open. */
    suspend fun movieAvailability(t: SavedTitle): DeviceHub.Availability? {
        val a = hub.availability(t.id, t.imdbId) ?: return null
        if (movieSnaps[t.id] != a) {
            movieSnaps[t.id] = a
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { writeSnap(t.id) }
        }
        return a
    }

    private fun load(): List<SavedTitle> =
        runCatching { json.decodeFromString<List<SavedTitle>>(sp.getString("items", "[]")!!) }.getOrDefault(emptyList())

    private fun save(list: List<SavedTitle>) {
        _items.value = list
        sp.edit().putString("items", json.encodeToString(list)).apply()
    }

    fun isSaved(id: String) = byId(id) != null

    /** The saved title with this id, or one that was saved under it before (an alias). */
    fun byId(id: String): SavedTitle? = _items.value.let { l -> l.firstOrNull { it.id == id } ?: l.firstOrNull { id in it.aliases } }

    /**
     * Moves every saved title to its TMDB id, once, so search, Watch, title pages and My Shows all
     * point at the same record. Nothing is ever dropped: a title TMDB can't place keeps its id,
     * the old id stays as an alias, watched episodes, saved links and alert history move with it,
     * and two saves of the same title merge their watched episodes.
     */
    suspend fun migrateIds() {
        val todo = _items.value.filter { !isCanonicalId(it.id) }
        if (todo.isEmpty()) return
        val moves = mutableMapOf<String, String>()
        for (t in todo) {
            val imdb = t.imdbId ?: TvMazeIds.of(t.id)?.let { runCatching { tvMaze.series(null, t.title, it)?.show?.imdbId }.getOrNull() }
                ?: t.id.takeIf { it.startsWith("tt") }
            val newId = imdb?.let { hub.tmdbIdForImdb(it) } ?: continue
            moves[t.id] = newId
        }
        if (moves.isEmpty()) return
        val merged = LinkedHashMap<String, SavedTitle>()
        for (t in _items.value) {
            val id = moves[t.id] ?: t.id
            val moved = if (id == t.id) t else t.copy(id = id, aliases = t.aliases + t.id)
            merged[id] = merged[id]?.let { a -> a.copy(watched = a.watched + moved.watched, aliases = a.aliases + moved.aliases, addedAt = minOf(a.addedAt, moved.addedAt)) } ?: moved
        }
        moves.forEach { (old, new) ->
            hub.moveSavedLinks(old, new); cache.remove(old)?.let { cache[new] = it }
            // The snapshot under the old id is just dropped; the new id is checked fresh.
            dropSnap(old)
        }
        hub.prefs.alertedEpisodes = hub.prefs.alertedEpisodes.map { k ->
            val id = k.substringBefore('|'); moves[id]?.let { "$it|${k.substringAfter('|')}" } ?: k
        }.toSet()
        save(merged.values.toList())
    }

    /**
     * The saved entry for a title, even when it was saved under a different id (search uses TMDB
     * ids, older saves use other catalogs): matched by id, then IMDb id, then title, type and year.
     */
    fun find(id: String, imdbId: String?, title: String, isSeries: Boolean, year: Int?): SavedTitle? {
        val list = _items.value
        byId(id)?.let { return it }
        if (!imdbId.isNullOrBlank()) list.firstOrNull { it.imdbId == imdbId }?.let { return it }
        val n = norm(title)
        if (n.isEmpty()) return null
        return list.firstOrNull {
            it.isSeries == isSeries && norm(it.title) == n &&
                (it.year == null || year == null || kotlin.math.abs(it.year - year) <= 1)
        }
    }

    fun find(show: Show) = find(show.id, show.imdbId, show.title, show.isSeries, show.year)

    private fun norm(t: String) = t.lowercase().replace("&", "and").filter { it.isLetterOrDigit() }

    fun add(show: Show, caughtUpTo: Set<String> = emptySet()) {
        if (find(show) != null) return
        save(
            listOf(
                SavedTitle(show.id, show.title, show.imdbId, show.poster, show.isSeries, show.year, watched = caughtUpTo),
            ) + _items.value,
        )
    }

    fun remove(id: String) { val real = byId(id)?.id ?: id; save(_items.value.filterNot { it.id == real }); dropSnap(real) }

    fun setWatched(alias: String, keys: Collection<String>, watched: Boolean) {
        val id = byId(alias)?.id ?: alias
        save(
            _items.value.map {
                if (it.id != id) it else it.copy(watched = if (watched) it.watched + keys else it.watched - keys.toSet())
            },
        )
    }

    /** Every episode of a series, oldest first, with air dates and watch options. */
    /**
     * Puts [preferred]'s app first. An episode the saved links only list on another of your apps
     * (or with no link yet) gets the preferred app too; its link is looked up on play.
     */
    private fun preferApp(options: List<WatchOption>, preferred: WatchOption): List<WatchOption> {
        if (options.isEmpty() || options.first().serviceId == preferred.serviceId) return options
        val same = options.filter { it.serviceId == preferred.serviceId }
        if (same.isNotEmpty()) return same + (options - same.toSet())
        // Only swap in the preferred app when the episode was playable on one of your apps anyway.
        if (!options.first().included) return options
        return listOf(preferred.copy(url = "")) + options
    }

    private fun plain(html: String?): String? = html
        ?.replace(Regex("<[^>]+>"), "")?.replace("&amp;", "&")?.replace("&quot;", "\"")?.replace("&#39;", "'")
        ?.replace("&nbsp;", " ")?.trim()?.takeIf { it.isNotBlank() }

    /** What's already loaded for this show (any age), so a screen can draw it at once. */
    fun cached(showId: String): SeriesData? = cache[showId]?.data ?: seriesSnaps[showId]

    /**
     * Episodes and air dates come from TVmaze (free) on every refresh. Links come from the paid
     * catalog, saved on the phone for [linkMaxAgeMs]; with [allowPaid] false only saved links are used.
     */
    suspend fun episodes(
        showId: String, imdbId: String?, title: String = "", refresh: Boolean = false,
        allowPaid: Boolean = true, linkMaxAgeMs: Long = 30L * 24 * 3600_000,
    ): SeriesData {
        cache[showId]?.takeIf { !refresh && System.currentTimeMillis() - it.at < 3 * 3600_000L }?.let { return it.data }
        return coroutineScope {
            val mazeId = TvMazeIds.of(showId)
            val details = async {
                if (mazeId != null) null
                else if (allowPaid) runCatching { hub.seriesDetails(showId, linkMaxAgeMs) }.getOrNull() ?: hub.cachedDetails(showId)
                else hub.cachedDetails(showId)
            }
            val imdbKnown = imdbId ?: hub.cachedDetails(showId)?.imdbId ?: if (mazeId == null) hub.tmdbImdb(showId) else null
            // TVmaze's id from the last check (a TMDB show's never changes): one call instead of two.
            val mazeAsync = async { runCatching { tvMaze.series(imdbKnown, title, mazeId ?: mazeIds[showId]) }.getOrNull() }
            // The show's app, from the same availability answer search and Watch use, so the Play
            // button names the same app as the badge.
            val availAsync = async { runCatching { hub.availability(showId, imdbKnown) }.getOrNull() }
            val apiShow = details.await()
            val first = mazeAsync.await()
            val show = apiShow ?: run {
                // Found only on TVmaze. Once it has premiered, the streaming catalog may carry it.
                val premiered = first?.show?.premiered?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                val imdb = first?.show?.imdbId ?: imdbKnown
                (if (allowPaid && mazeId != null && imdb != null && premiered != null && !premiered.isAfter(LocalDate.now())) runCatching { hub.seriesDetails(imdb) }.getOrNull() else null)
                    ?: first?.show?.toShow()?.takeIf { mazeId != null }
                    ?: Show(id = showId, title = title.ifBlank { first?.show?.name ?: "" }, imdbId = imdb, showType = "series")
            }
            val series = first ?: if (title.isBlank()) runCatching { tvMaze.series(null, show.title) }.getOrNull() else null
            val maze = series?.episodes.orEmpty().filter { it.number != null && it.season > 0 }
                .associateBy { it.season to it.number!! }
            fun date(s: String?) = s?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

            val fromApi = show.seasons.orEmpty().flatMapIndexed { si, season ->
                // The season's own number ("Season 12"), not its position: the catalog can skip seasons.
                val s = Regex("""(?i)season\s+(\d+)""").find(season.title)?.groupValues?.get(1)?.toIntOrNull() ?: (si + 1)
                season.episodes.orEmpty().mapIndexed { ei, ep ->
                    val n = ei + 1
                    val m = maze[s to n]
                    EpisodeItem(
                        season = s,
                        number = n,
                        title = ep.title.ifBlank { m?.name ?: "Episode $n" },
                        airDate = date(m?.airdate),
                        options = hub.watchOptions(ep.streamingOptions),
                        summary = plain(m?.summary) ?: ep.overview?.takeIf { it.isNotBlank() },
                        still = m?.still,
                    )
                }
            }.let { list ->
                // Listed in the saved links but without a link yet (it just came out when they were
                // saved): playable, with its link fetched on play.
                val anyLinks = list.any { it.options.isNotEmpty() } || show.streamingOptions.isNotEmpty()
                val tmpl = (list.lastOrNull { it.options.isNotEmpty() }?.options?.firstOrNull()
                    ?: hub.watchOptions(show.streamingOptions).firstOrNull())?.copy(url = "")
                list.map { e ->
                    val d = e.airDate
                    if (e.options.isEmpty() && anyLinks && tmpl != null && d != null && !d.isAfter(LocalDate.now()) && !d.isBefore(LocalDate.now().minusDays(30)))
                        e.copy(options = listOf(tmpl), pendingLink = true)
                    else e
                }
            }
            // Episodes TVmaze knows about that the saved links don't cover: next week's, a whole new
            // show, or ones that came out since the links were saved (their link is fetched on play).
            val known = fromApi.map { it.season to it.number }.toSet()
            val streams = fromApi.any { it.options.isNotEmpty() } || show.streamingOptions.isNotEmpty() || (mazeId == null && apiShow == null)
            // Stand-in for a pending episode's link: the same app as the latest saved one.
            val template = (fromApi.lastOrNull { it.options.isNotEmpty() && it.options.first().url.isNotBlank() }?.options?.firstOrNull()
                ?: hub.watchOptions(show.streamingOptions).firstOrNull())?.copy(url = "")
                // No saved links: TMDB (free) says which of your apps has it.
                ?: hub.freeServiceOption(if (showId.startsWith("tv/")) showId else (show.imdbId ?: series?.show?.imdbId ?: imdbKnown))
                ?: WatchOption("", "your app", null, "", "subscription", null, included = true)
            val future = maze.values.filter { (it.season to it.number!!) !in known }.mapNotNull { m ->
                val d = date(m.airdate)
                val out = d != null && !d.isAfter(LocalDate.now())
                val recent = d != null && !d.isBefore(LocalDate.now().minusDays(30))
                // Out but not in the saved links (newer seasons, or links saved before they came
                // out): still listed and playable while the show streams on one of your apps; the
                // link is fetched on play. Never drop seasons just because the links lack them.
                val pending = out && mazeId == null && (apiShow == null || streams || recent)
                EpisodeItem(
                    m.season, m.number!!, m.name?.takeIf { it.isNotBlank() } ?: "Episode ${m.number}", d,
                    if (pending) listOf(template) else emptyList(), pendingLink = pending, summary = plain(m.summary), still = m.still,
                )
            }
            val avail = availAsync.await()
            val preferred = (avail as? DeviceHub.Availability.Streaming)?.options?.firstOrNull { it.included }
            val all = (fromApi + future).distinctBy { it.key }.sortedWith(compareBy({ it.season }, { it.number }))
                .map { e -> if (preferred == null) e else e.copy(options = preferApp(e.options, preferred)) }
            val poster = hub.titleInfo(showId)?.poster ?: if (series?.show?.imdbId != null && series.show.imdbId == (imdbId ?: show.imdbId)) series.show.poster ?: show.poster
                else if (mazeId != null) series?.show?.poster ?: show.poster
                else show.poster
            val data = SeriesData(show, all, series?.show?.status,
                // TVmaze's premiere date, or the shared availability's when TVmaze has none yet.
                date(series?.show?.premiered) ?: (avail as? DeviceHub.Availability.Coming)?.date, poster, series?.show?.outlet?.let { if (it.equals("Hulu", true)) "Disney+" else it })
            updatePoster(showId, poster)
            cache[showId] = Cached(System.currentTimeMillis(), data)
            if (isSaved(showId)) {
                series?.show?.id?.let { mazeIds[showId] = it }
                seriesSnaps[showId] = data
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { writeSnap(showId) }
            }
            data
        }
    }

    fun status(saved: SavedTitle?, data: SeriesData): SeriesStatus {
        val episodes = data.episodes
        val aired = episodes.filter { it.aired && it.playable }
        val watched = saved?.watched.orEmpty()
        // Everything out that you haven't watched, even before an episode you have (watching a
        // finale first leaves the earlier ones waiting). Seasons before the first one you
        // watched anything in are left alone, so starting a show midway doesn't flood the list.
        val firstWatchedSeason = aired.filter { it.key in watched }.minOfOrNull { it.season }
        val unwatched = aired.filter { it.key !in watched && (firstWatchedSeason == null || it.season >= firstWatchedSeason) }
        val upcoming = episodes.firstOrNull { !it.aired }
        val today = LocalDate.now()
        val released = aired.isNotEmpty() || episodes.any { it.aired && it.airDate != null } ||
            (episodes.isEmpty() && data.show.streamingOptions.isNotEmpty())
        val premiere = data.premiere?.takeIf { it.isAfter(today) }
        return SeriesStatus(
            episodes = episodes,
            latest = aired.lastOrNull(),
            nextUp = unwatched.firstOrNull(),
            unwatched = unwatched,
            upcoming = upcoming,
            released = released,
            ended = data.tvStatus == "Ended",
            nextDate = upcoming?.airDate?.takeIf { !it.isBefore(today) } ?: premiere,
            watchedCount = aired.count { it.key in watched },
            airedCount = aired.size,
            release = releasePattern(episodes, released, data.tvStatus == "Ended"),
        ).let { st ->
            val (sch, detail) = schedule(episodes, released) ?: (null to null)
            st.copy(schedule = sch, scheduleDetail = detail)
        }
    }

    /**
     * For a show that isn't out yet, or a season that hasn't started: weekly, all at once or in
     * parts, judged from the episode dates announced so far.
     */
    private fun schedule(episodes: List<EpisodeItem>, released: Boolean): Pair<Schedule, String?>? {
        val next = episodes.firstOrNull { !it.aired }
        if (released && (next == null || next.number != 1)) return null // mid-season: the release badge covers it
        val season = next?.season ?: return if (!released) Schedule.TBA to null else null
        val coming = episodes.filter { it.season == season && !it.aired }
        val dated = coming.mapNotNull { it.airDate }.sorted()
        val n = dated.size
        val fmt = java.time.format.DateTimeFormatter.ofPattern("MMM d")
        if (n < 2) {
            // Only the premiere is listed so far. Shows rarely change how they release, so go by
            // the most recent season that's fully out.
            val past = (season - 1 downTo 1).firstNotNullOfOrNull { s ->
                episodes.filter { it.season == s }.mapNotNull { it.airDate }.takeIf { it.size >= 2 }?.let { pattern(it) }
            } ?: return Schedule.TBA to null
            return past to "Expected ${past.label.lowercase()}, like last season"
        }
        val days = dated.distinct()
        return when (pattern(dated)) {
            Schedule.ALL_AT_ONCE -> Schedule.ALL_AT_ONCE to "All $n episodes ${days[0].format(fmt)}"
            Schedule.IN_PARTS -> Schedule.IN_PARTS to "$n episodes in ${days.size} parts, starting ${days[0].format(fmt)}"
            else -> Schedule.WEEKLY to "$n episodes, weekly through ${days.last().format(fmt)}"
        }
    }

    /** Weekly, all at once or in parts, from a season's air dates. */
    private fun pattern(dates: List<LocalDate>): Schedule {
        val n = dates.size
        val days = dates.distinct().size
        return when {
            days == 1 -> Schedule.ALL_AT_ONCE
            days <= maxOf(1, n / 3) -> Schedule.IN_PARTS
            else -> Schedule.WEEKLY
        }
    }

    /** Keeps a saved title's poster in step with the better one found later. */
    /** Fills a saved title's poster and IMDb id from the shared title record (shows and movies alike). */
    suspend fun refreshInfo(t: SavedTitle) {
        val info = hub.titleInfo(t.id) ?: return
        updatePoster(t.id, info.poster)
        if (t.imdbId == null) {
            val imdb = info.imdbId ?: runCatching { hub.tmdbImdb(t.id) }.getOrNull() ?: return
            save(_items.value.map { if (it.id == t.id) it.copy(imdbId = imdb) else it })
        }
    }

    private fun updatePoster(id: String, poster: String?) {
        poster ?: return
        val list = _items.value
        if (list.any { it.id == id && it.poster != poster }) save(list.map { if (it.id == id) it.copy(poster = poster) else it })
    }

    /**
     * Weekly or all at once, judged from the air dates of the current season: the season
     * of the newest episode that's out. Several episodes sharing one date means a drop.
     */
    private fun releasePattern(episodes: List<EpisodeItem>, released: Boolean, ended: Boolean): Release? {
        if (!released) return Release.NOT_OUT
        val today = LocalDate.now()
        val dated = episodes.filter { it.airDate != null }
        val current = dated.filter { !it.airDate!!.isAfter(today) }.maxByOrNull { it.airDate!! }?.season ?: return if (ended) Release.ENDED else null
        val season = dated.filter { it.season == current }
        val out = season.filter { !it.airDate!!.isAfter(today) }
        val inProgress = season.size > out.size || episodes.any { it.season == current && !it.aired }
        val outDates = out.map { it.airDate!! }.distinct().size
        val batched = out.size >= 2 && outDates <= maxOf(1, out.size / 3)
        return when {
            inProgress -> if (batched) Release.IN_PARTS else Release.WEEKLY
            ended -> Release.ENDED
            else -> Release.ALL_OUT
        }
    }

    /** Plays an episode and remembers it as watched. */
    fun play(showId: String, title: String, episode: EpisodeItem, option: WatchOption? = episode.options.firstOrNull()) {
        if (option == null) return
        if (!(episode.pendingLink && option.url.isBlank())) {
            hub.watch(option, title, series = true, episode = option.url.isNotBlank(), ep = episode.season to episode.number)
        } else {
            // Came out after the links were saved: get fresh links for this show once, then play.
            hub.act {
                val saved = byId(showId)
                val fresh = episodes(showId, saved?.imdbId, title, refresh = true, linkMaxAgeMs = 6 * 3600_000L)
                // Still no episode link: open the show in its app (link, Apple TV app or search).
                val opt = fresh.episodes.firstOrNull { it.key == episode.key }?.options?.firstOrNull { it.url.isNotBlank() }
                    ?: option
                hub.watch(opt, title, series = true, episode = opt !== option, ep = episode.season to episode.number)
            }
        }
        if (isSaved(showId)) setWatched(showId, listOf(episode.key), true)
    }
}

// ------------------------------------------------------------------ My List snapshot (on disk)

@Serializable
private data class TitleSnap(
    val id: String,
    val mazeId: Int? = null,
    val series: SeriesSnap? = null,
    val movie: MovieSnap? = null,
)

@Serializable
private data class SnapOption(
    val serviceId: String, val serviceName: String, val url: String, val kind: String,
    val price: String? = null, val included: Boolean, val viaHulu: Boolean = false,
    val appleTvUrl: String? = null, val showId: String? = null,
) {
    fun toOption() = WatchOption(serviceId, serviceName, app.tvremote.core.search.Services.byApiId(serviceId), url, kind, price, included, viaHulu, appleTvUrl, showId)
    companion object {
        fun of(o: WatchOption) = SnapOption(o.serviceId, o.serviceName, o.url, o.kind, o.price, o.included, o.viaHulu, o.appleTvUrl, o.showId)
    }
}

@Serializable
private data class SnapEpisode(
    val season: Int, val number: Int, val title: String, val airDate: String? = null,
    val options: List<SnapOption> = emptyList(), val pendingLink: Boolean = false, val summary: String? = null,
    val still: String? = null,
)

@Serializable
private data class SeriesSnap(
    /** The show without its per-episode links (the episodes below carry them). */
    val show: Show,
    val episodes: List<SnapEpisode>,
    val tvStatus: String? = null,
    val premiere: String? = null,
    val poster: String? = null,
    val outlet: String? = null,
) {
    fun toData(): SeriesData {
        fun date(s: String?) = s?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return SeriesData(
            show,
            episodes.map { EpisodeItem(it.season, it.number, it.title, date(it.airDate), it.options.map(SnapOption::toOption), it.pendingLink, it.summary, it.still) },
            tvStatus, date(premiere), poster, outlet,
        )
    }
    companion object {
        fun of(d: SeriesData) = SeriesSnap(
            d.show.copy(seasons = null),
            d.episodes.map { e -> SnapEpisode(e.season, e.number, e.title, e.airDate?.toString(), e.options.map(SnapOption::of), e.pendingLink, e.summary, e.still) },
            d.tvStatus, d.premiere?.toString(), d.poster, d.outlet,
        )
    }
}

@Serializable
private data class MovieSnap(
    /** "streaming", "coming" or "unavailable". */
    val kind: String,
    val options: List<SnapOption> = emptyList(),
    val date: String? = null,
) {
    fun toAvailability(): DeviceHub.Availability? = when (kind) {
        "streaming" -> DeviceHub.Availability.Streaming(options.map(SnapOption::toOption))
        "coming" -> date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?.let { DeviceHub.Availability.Coming(it, options.firstOrNull()?.toOption()) }
        "unavailable" -> DeviceHub.Availability.Unavailable
        else -> null
    }
    companion object {
        fun of(a: DeviceHub.Availability) = when (a) {
            is DeviceHub.Availability.Streaming -> MovieSnap("streaming", a.options.map(SnapOption::of))
            is DeviceHub.Availability.Coming -> MovieSnap("coming", listOfNotNull(a.option?.let(SnapOption::of)), a.date.toString())
            DeviceHub.Availability.Unavailable -> MovieSnap("unavailable")
        }
    }
}
