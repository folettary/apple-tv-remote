package app.tvremote.devices

import android.content.Context
import app.tvremote.core.search.AirTimes
import app.tvremote.core.search.oneEachApp
import app.tvremote.core.search.EpisodeMatch
import app.tvremote.core.search.ImageSet
import app.tvremote.core.search.Show
import app.tvremote.core.search.StreamingDates
import app.tvremote.core.search.TvAirings
import app.tvremote.core.search.Tmdb
import app.tvremote.core.search.TvMaze
import app.tvremote.core.search.TvMazeIds
import app.tvremote.core.search.VerticalImage
import app.tvremote.core.search.WatchOption
import app.tvremote.core.search.WatchedRemap
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.updateAndGet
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
    /**
     * Which numbering [watched] uses: 0 is the one shown before this version (streaming catalog
     * and TVmaze), [NUMBERING_TMDB] is TMDB's. Marks are moved over once, by episode title.
     */
    val numbering: Int = 0,
    /**
     * Watched marks that couldn't be placed on TMDB's numbering for sure (old key to old episode
     * title). Kept, never shown as watched, so nothing is lost or put on the wrong episode.
     */
    val parked: Map<String, String> = emptyMap(),
    /** You record this on YouTube TV, so its broadcast counts as out and Play can go there. */
    val recordsOnYttv: Boolean = false,
    /**
     * The day you turned [recordsOnYttv] on ("2026-12-11"). YouTube TV records airings from the day
     * you add a show, so only episodes that aired on or after it are offered there.
     */
    val recordedSince: String? = null,
    /**
     * When a series streams, set by you: minutes from midnight of the day its episodes are listed
     * (-180 = 9 PM the night before). Null: the app's usual time for the app it streams on.
     */
    val streamMinutes: Int? = null,
    /**
     * When you last watched it, as far as the app can tell (epoch ms): Play pressed here, an
     * episode marked watched, or the Apple TV reporting it playing. Null until then (older saves).
     * Sorts Continue watching; never changes the watched marks.
     */
    val lastWatchedAt: Long? = null,
    /**
     * A movie: when the app saw it become watchable on one of your apps (it was coming, or on none of
     * them, before). Null when it already was when first checked. Puts it first in its row for a week.
     */
    val readyAt: Long? = null,
    /** A movie's running time in minutes, from TMDB (0: TMDB has none). Null until looked up. */
    val runtime: Int? = null,
    /** A movie that's only in theaters: the day it opened there ("2026-12-18"). Null otherwise. */
    val theatersSince: String? = null,
    /** When [theatersSince] was last checked (epoch ms); checked at most once a day. */
    val theatersCheckedAt: Long? = null,
    /** A movie: when you marked it watched (epoch ms), the date stamped on its ticket. Null for one marked before build 519. */
    val seenAt: Long? = null,
) {
    /** Since when you record it; before this field existed, the day YouTube TV support shipped. */
    val recordingSince: LocalDate get() = recordedSince?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: RECORDING_SHIPPED
}

/** The day "I record this" shipped (build 170): titles turned on before [SavedTitle.recordedSince] existed. */
val RECORDING_SHIPPED: LocalDate = LocalDate.of(2026, 12, 11)

/** How often a title that keeps playing updates [SavedTitle.lastWatchedAt]. */
private const val TOUCH_EVERY_MS = 5 * 60_000L

/** [SavedTitle.numbering] once watched marks follow TMDB's season and episode numbers. */
const val NUMBERING_TMDB = 1

/** Prefs key of the saved list exactly as it was before watched marks moved to TMDB's numbering. */
private const val BACKUP_KEY = "items_backup_before_tmdb"

/** A movie's "watched" mark, kept with episode keys so shows and movies share one watched record. */
const val MOVIE_KEY = "MOVIE"

/** The one id every screen uses for a title: TMDB's ("tv/1399", "movie/603"). */
fun isCanonicalId(id: String) = id.startsWith("tv/") || id.startsWith("movie/")

/** One episode with its air date (from TMDB) and where to watch it. */
data class EpisodeItem(
    val season: Int,
    val number: Int,
    val title: String,
    val airDate: LocalDate?,
    val options: List<WatchOption>,
    /** Out (per TMDB) but its link isn't saved yet; looked up when played. */
    val pendingLink: Boolean = false,
    /** What happens in it (TMDB's overview), if known. */
    val summary: String? = null,
    /** A still from the episode (TMDB), if there is one. */
    val still: String? = null,
    /** TMDB's TV broadcast date ([airDate] is the soonest date you can watch it). */
    val tvDate: LocalDate? = null,
    /** The YouTube TV channel it airs on, when that's sooner than streaming (or the only way). */
    val tvChannel: String? = null,
    /** When it streams on your apps; null when it doesn't. */
    val streamDate: LocalDate? = null,
    /** [streamDate] is the network's usual next-day rule, not a listed date. */
    val streamGuess: Boolean = false,
    /** When it airs on TV, where you are (TVmaze's listing time), if known. */
    val tvAt: java.time.Instant? = null,
    /** When it's out on your streaming app (the app's usual time, learned, or yours). */
    val streamAt: java.time.Instant? = null,
    /** The moment it's out the way [airDate] counts (TV for a recording, else streaming). */
    val outAt: java.time.Instant? = null,
    /** Its number in Disney+ ("S14 E1"), when Disney+ numbers the show another way. */
    val disneyCode: String? = null,
    /** How long it runs, in minutes (TMDB), if known. */
    val minutes: Int? = null,
) {
    /** "S14 E1 in Disney+", when that's where it plays and the number there is another one. */
    val appNote: String? get() = disneyCode?.takeIf { options.firstOrNull()?.serviceId == "disney" }?.let { "$it in Disney+" }

    /**
     * This episode with what Hulu's own page says of it ([HuluPage]): its Disney+ link, in place of
     * the catalog's (missing, or another episode's, when the numbers differ), and its number there.
     * Only for a Hulu show, on the Disney+ option it already has; never adds an app.
     */
    fun withHulu(h: app.tvremote.core.search.HuluEpisode?): EpisodeItem {
        if (h == null || options.none { it.inDisney }) return this
        val opts = options.map { if (it.inDisney) app.tvremote.core.search.DisneyLinks.asDisney(it, h.link).copy(throughHulu = true) else it }
        return copy(
            options = opts, pendingLink = pendingLink && opts.first().url.isBlank(),
            disneyCode = if (h.season == season && h.number == number) null else "S${h.season} E${h.number}",
        )
    }
    private val WatchOption.inDisney: Boolean get() = serviceId == "disney" && included && channel == null

    val key: String get() = key(season, number)
    val playable: Boolean get() = options.isNotEmpty()
    /** There's an app to play it on: never true of an episode no app is listed for. */
    val hasApp: Boolean get() = options.any { !it.unlisted }
    /** Out now: from [outAt] when known (not from midnight of its day), else by day. */
    val aired: Boolean get() = outAt?.let { !java.time.Instant.now().isBefore(it) }
        ?: airDate?.let { !it.isAfter(LocalDate.now()) } ?: options.isNotEmpty()
    val isNew: Boolean get() = airDate?.let { !it.isBefore(LocalDate.now().minusDays(7)) && aired } ?: false
    /** The local day it's out ([airDate] can be the listed day: Friday for a Thursday 9 PM drop). */
    val outDay: LocalDate? get() = outAt?.atZone(java.time.ZoneId.systemDefault())?.toLocalDate() ?: airDate
    val code: String get() = "S$season E$number"

    /**
     * Adds the apps of yours that TMDB says have this episode's season ([has]) but its saved links
     * don't list (the streaming catalog can miss an app that has only some seasons, like From's
     * first three on Netflix). Added with no link: Play looks the link up first. Only an episode
     * that's out and already playable somewhere, so a coming episode never gets an app early.
     * YouTube TV is left to the recording rules.
     */
    fun withSeasonApps(has: List<WatchOption>?): EpisodeItem {
        if (has.isNullOrEmpty() || options.isEmpty() || !aired) return this
        val missing = has.filter { a -> a.included && a.serviceId != "youtubetv" && options.none { it.included && !it.recording && it.serviceId == a.serviceId } }
        if (missing.isEmpty()) return this
        return copy(options = oneEachApp(options + missing.map { it.copy(url = "") }))
    }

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
    /** Not out yet: your apps it's coming to, as Coming soon shows them. Empty once it's out. */
    val comingOn: List<WatchOption> = emptyList(),
) {
    /**
     * Nothing watched yet: the first episode out you can play (S1 E1 as a rule), where a show you
     * haven't started begins. Null once you've watched any of it.
     */
    val start: EpisodeItem?
        get() = if (watchedCount > 0) null
            else episodes.filter { it.season > 0 && it.aired && it.playable }.minByOrNull { it.season * 10_000L + it.number }

    val phase: Phase
        get() = when {
            !released -> Phase.NOT_RELEASED
            nextUp != null -> Phase.READY
            nextDate != null -> Phase.UPCOMING
            ended -> Phase.ENDED
            else -> Phase.CAUGHT_UP
        }
}

/** A series with its episodes and what TMDB says about it. */
data class SeriesData(
    val show: Show,
    val episodes: List<EpisodeItem>,
    val tvStatus: String?,
    val premiere: LocalDate?,
    val poster: String? = null,
    /** Where it airs, e.g. "Prime Video". */
    val outlet: String? = null,
    /** The YouTube TV channel (one of yours) it airs on, so you can record it; null if none. */
    val recordChannel: String? = null,
    /** The app it streams on for you ("Peacock"), for the streaming line next to YouTube TV. */
    val streamApp: String? = null,
    /** TMDB says it streams on none of your apps (only to rent or buy, or nowhere), like a movie in "Not on your apps". */
    val notOnYourApps: Boolean = false,
    /** Only to rent or buy: TMDB lists paid ways but none on your apps (the $ on its poster). */
    val paidOnly: Boolean = false,
    /**
     * [episodes] as they'd be if you didn't record it, so turning recording on or off re-dates
     * them at once, with no fetching. Not saved in snapshots (null there: use [episodes]).
     */
    val unrecorded: List<EpisodeItem>? = null,
    /** Each season's own cover art, by season number (the box set on its page). */
    val seasonPosters: Map<Int, String> = emptyMap(),
    /** Your apps on whose own network it is: where it's coming, before any episode is out. */
    val comingOn: List<WatchOption> = emptyList(),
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
 * Timelines come from TMDB (episodes, air dates, stills) with the streaming API's links to each
 * episode, and are cached for a few hours to stay well inside the free API limits.
 */
class Library(context: Context, private val hub: DeviceHub) {
    private val sp = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val filesDir = context.filesDir
    /**
     * TVmaze: streaming release dates (see [streamingList]), and the one-time move of watched marks
     * and of shows saved with a TVmaze id.
     */
    private val tvMaze = TvMaze()

    init {
        // Before this version changes anything about saved titles, keep a copy of them as they are.
        runCatching { backupOnce() }
    }

    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<SavedTitle>> = _items

    private data class Cached(val at: Long, val data: SeriesData)
    private val cache = ConcurrentHashMap<String, Cached>()
    /** Tests only: this show has these episodes, without asking anybody. */
    internal fun pretendEpisodes(id: String, title: String, eps: List<EpisodeItem>, comingOn: List<WatchOption> = emptyList(), recordChannel: String? = null, streamApp: String? = null, outlet: String? = null) {
        cache[id] = Cached(System.currentTimeMillis(), SeriesData(Show(id = id, title = title, showType = "series"), eps, tvStatus = null, premiere = null, comingOn = comingOn, recordChannel = recordChannel, streamApp = streamApp, outlet = outlet, unrecorded = eps))
    }
    /** Tests only: this movie can be watched like this, without asking anybody. */
    internal fun pretendMovie(id: String, a: DeviceHub.Availability) { movieSnaps[id] = a }

    // ---------------------------------------------------------------- My List snapshot
    // What My List last showed for each saved title, kept on the phone so the page draws at once
    // on the next open and checks for changes in the background. Only a cache (in the app's cache
    // folder, never the saved list or prefs): if it's lost, the page simply loads like before.
    private val snapDir = java.io.File(context.cacheDir, "mylist")
    private val seriesSnaps = ConcurrentHashMap<String, SeriesData>()
    private val movieSnaps = ConcurrentHashMap<String, DeviceHub.Availability>()
    /** TVmaze's id for a show (kept in its snapshot), so later checks take one call. */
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
            snap.series?.toData()?.let { seriesSnaps.putIfAbsent(snap.id, arranged(it)) }
            snap.movie?.toAvailability()?.let { movieSnaps.putIfAbsent(snap.id, arranged(it)) }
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

    private fun watchable(a: DeviceHub.Availability) = (a as? DeviceHub.Availability.Streaming)?.options?.any { it.included } == true

    /** A movie's availability (the shared answer), remembered for My List's next open. */
    suspend fun movieAvailability(t: SavedTitle): DeviceHub.Availability? {
        val a = hub.availability(t.id, t.imdbId) ?: return null
        val before = movieSnaps[t.id]
        // Seen arriving: it wasn't watchable on your apps last time, and now it is.
        if (before != null && !watchable(before) && watchable(a)) {
            val now = System.currentTimeMillis()
            saveWith { l -> l.map { if (it.id == t.id) it.copy(readyAt = now) else it } }
        }
        if (before != a) {
            movieSnaps[t.id] = a
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { writeSnap(t.id) }
        }
        return a
    }

    /**
     * A saved movie's running time (looked up once) and, while it can't be watched
     * at home yet ([nowhere], see [DeviceHub.maybeInTheaters]), whether it's in theaters (checked at most once a day). Kept with the title, so
     * My List shows both at once next time.
     */
    suspend fun refreshMovieFacts(t: SavedTitle, nowhere: Boolean) {
        if (t.isSeries) return
        val runtime = t.runtime ?: hub.movieRuntime(t.id)
        val now = System.currentTimeMillis()
        val check = nowhere && (t.theatersCheckedAt == null || now - t.theatersCheckedAt > 24 * 3600_000L)
        val checked = if (check) hub.inTheatersSince(t.id) else null
        val since = when {
            !nowhere -> null
            checked != null -> checked.firstOrNull()?.toString()
            else -> t.theatersSince
        }
        // Before it opens there's nothing to check; the day it opens is checked at once.
        val checkedAt = if (!nowhere) null else if (checked != null) now else t.theatersCheckedAt
        if (runtime == t.runtime && since == t.theatersSince && checkedAt == t.theatersCheckedAt) return
        saveWith { l -> l.map { if (it.id == t.id) it.copy(runtime = runtime, theatersSince = since, theatersCheckedAt = checkedAt) else it } }
    }

    private fun load(): List<SavedTitle> =
        runCatching { json.decodeFromString<List<SavedTitle>>(sp.getString("items", "[]")!!) }.getOrDefault(emptyList())

    private fun save(list: List<SavedTitle>) {
        _items.value = list
        sp.edit().putString("items", json.encodeToString(list)).apply()
    }

    /**
     * Changes the saved list from whatever it is at that moment (compare-and-set), so a change made
     * off the main thread never writes back an older list over one you just made (a watched mark).
     */
    private fun saveWith(change: (List<SavedTitle>) -> List<SavedTitle>) {
        val list = _items.updateAndGet(change)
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
        // The snapshots say what each watched mark meant; they move with their titles.
        snapshotReady.first { it }
        val moves = mutableMapOf<String, String>()
        for (t in todo) {
            val imdb = t.imdbId ?: TvMazeIds.of(t.id)?.let { runCatching { tvMaze.series(null, t.title, it)?.show?.imdbId }.getOrNull() }
                ?: t.id.takeIf { it.startsWith("tt") }
            val newId = imdb?.let { hub.tmdbIdForImdb(it) }
                // A show saved from TVmaze before it had an IMDb id: TMDB's, when exactly one show has its title.
                ?: if (t.isSeries && TvMazeIds.of(t.id) != null) hub.tmdbSeriesIdByTitle(t.title, t.year) else null
            moves[t.id] = newId ?: continue
        }
        if (moves.isEmpty()) return
        val merged = LinkedHashMap<String, SavedTitle>()
        for (t in _items.value) {
            val id = moves[t.id] ?: t.id
            val moved = if (id == t.id) t else t.copy(id = id, aliases = t.aliases + t.id)
            merged[id] = merged[id]?.let { a ->
                a.copy(
                    watched = a.watched + moved.watched, aliases = a.aliases + moved.aliases, addedAt = minOf(a.addedAt, moved.addedAt),
                    numbering = minOf(a.numbering, moved.numbering), parked = a.parked + moved.parked,
                )
            } ?: moved
        }
        moves.forEach { (old, new) ->
            hub.moveSavedLinks(old, new); cache.remove(old)?.let { cache[new] = it }
            // The snapshot moves too (it's what the watched marks are matched against), unless the
            // new id already has one.
            val snap = seriesSnaps[old]
            val maze = mazeIds[old]
            dropSnap(old)
            if (snap != null) seriesSnaps.putIfAbsent(new, snap)
            if (maze != null) mazeIds.putIfAbsent(new, maze)
        }
        hub.prefs.alertedEpisodes = hub.prefs.alertedEpisodes.map { k ->
            val id = k.substringBefore('|'); moves[id]?.let { "$it|${k.substringAfter('|')}" } ?: k
        }.toSet()
        save(merged.values.toList())
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { moves.values.toSet().forEach { writeSnap(it) } }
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
        // Removed in the last 30 days: it comes back as it was, watched episodes and all.
        val before = takeRemoved(show.id, show.imdbId, show.title, show.isSeries, show.year)
        val entry = before?.copy(watched = before.watched + caughtUpTo, addedAt = System.currentTimeMillis())
            ?: SavedTitle(show.id, show.title, show.imdbId, show.poster, show.isSeries, show.year, watched = caughtUpTo, numbering = NUMBERING_TMDB)
        save(listOf(entry) + _items.value)
    }

    /**
     * Takes a title out of My List. It's kept aside for 30 days with its watched episodes, so
     * Undo (or adding it again) brings it back exactly as it was. Returns what was removed.
     */
    fun remove(id: String): SavedTitle? {
        val t = byId(id) ?: return null
        save(_items.value.filterNot { it.id == t.id })
        dropSnap(t.id)
        saveRemoved(listOf(RemovedTitle(t, System.currentTimeMillis())) + loadRemoved().filterNot { it.title.id == t.id })
        return t
    }

    /** Undo for [remove]: puts the title back where it was in the list. */
    fun undoRemove(t: SavedTitle, index: Int = 0) {
        if (byId(t.id) != null) return
        saveRemoved(loadRemoved().filterNot { it.title.id == t.id })
        val list = _items.value.toMutableList()
        list.add(index.coerceIn(0, list.size), t)
        save(list)
    }

    /** [remove] with an Undo message, for every Remove button in the app. */
    fun removeWithUndo(id: String) {
        val i = indexOf(id)
        val t = remove(id) ?: return
        hub.offer(DeviceHub.Offer("Removed ${t.title} from My List", "Undo") { undoRemove(t, i) })
    }

    /** Whether adding this title would bring back one removed in the last 30 days (no need to ask "caught up?"). */
    fun wasRemoved(id: String, imdbId: String?, title: String, isSeries: Boolean, year: Int?): Boolean {
        val n = norm(title)
        return loadRemoved().any {
            it.title.id == id || id in it.title.aliases || (!imdbId.isNullOrBlank() && it.title.imdbId == imdbId) ||
                (n.isNotEmpty() && it.title.isSeries == isSeries && norm(it.title.title) == n &&
                    (it.title.year == null || year == null || kotlin.math.abs(it.title.year - year) <= 1))
        }
    }

    /** Where a title sits in My List (for Undo to put it back in the same place). */
    fun indexOf(id: String): Int = _items.value.indexOfFirst { it.id == id || id in it.aliases }

    /** One removal, kept 30 days. */
    @Serializable
    private data class RemovedTitle(val title: SavedTitle, val at: Long)

    private fun loadRemoved(): List<RemovedTitle> {
        val cutoff = System.currentTimeMillis() - 30L * 24 * 3600_000
        return runCatching { json.decodeFromString<List<RemovedTitle>>(sp.getString("removed", "[]")!!) }
            .getOrDefault(emptyList()).filter { it.at > cutoff }
    }

    private fun saveRemoved(list: List<RemovedTitle>) {
        sp.edit().putString("removed", json.encodeToString(list.take(50))).apply()
    }

    /** A title removed in the last 30 days that matches (same id, IMDb id, or title and year): taken off the shelf. */
    private fun takeRemoved(id: String, imdbId: String?, title: String, isSeries: Boolean, year: Int?): SavedTitle? {
        val all = loadRemoved()
        val n = norm(title)
        val hit = all.firstOrNull { it.title.id == id || id in it.title.aliases }
            ?: all.firstOrNull { !imdbId.isNullOrBlank() && it.title.imdbId == imdbId }
            ?: all.firstOrNull {
                n.isNotEmpty() && it.title.isSeries == isSeries && norm(it.title.title) == n &&
                    (it.title.year == null || year == null || kotlin.math.abs(it.title.year - year) <= 1)
            }
            ?: return null
        saveRemoved(all - hit)
        return hit.title
    }

    fun setWatched(alias: String, keys: Collection<String>, watched: Boolean) {
        val id = byId(alias)?.id ?: alias
        val now = System.currentTimeMillis()
        saveWith { l ->
            l.map {
                if (it.id != id) it else it.copy(
                    watched = if (watched) it.watched + keys else it.watched - keys.toSet(),
                    lastWatchedAt = if (watched) now else it.lastWatchedAt,
                    seenAt = if (MOVIE_KEY !in keys) it.seenAt else if (watched) now else null,
                )
            }
        }
    }

    /**
     * Notes that you're watching the saved title named [title] now (Play pressed here, or the
     * Apple TV says it's playing). At most once every few minutes per title, so a playing show
     * doesn't rewrite the saved list every second. Only [SavedTitle.lastWatchedAt] changes.
     */
    fun touchByTitle(title: String) {
        val name = title.trim()
        if (name.isEmpty()) return
        val now = System.currentTimeMillis()
        val hits = _items.value.filter { it.title.equals(name, ignoreCase = true) && now - (it.lastWatchedAt ?: 0L) > TOUCH_EVERY_MS }
        if (hits.isEmpty()) return
        val ids = hits.map { it.id }.toSet()
        save(_items.value.map { if (it.id in ids) it.copy(lastWatchedAt = now) else it })
    }

    /** Every episode of a series, oldest first, with air dates and watch options. */
    /**
     * Puts [preferred]'s app first. An episode the saved links only list on another of your apps
     * (or with no link yet) gets the preferred app too; its link is looked up on play.
     */
    private fun preferApp(options: List<WatchOption>, preferred: WatchOption, recent: Boolean = false, partner: Boolean = false): List<WatchOption> {
        // Listed on the preferred app: your app order (MyApps.arrange) decides among the apps listed.
        if (options.isEmpty() || options.any { it.serviceId == preferred.serviceId }) return options
        // Listed on another of your apps: that one has this episode (a newer season can be on only
        // one of them, like South Park's on Paramount+ and not HBO Max). Only a network show's
        // next-day partner (Peacock for NBC) still goes first, since it gets episodes first.
        if (!partner && options.any { it.included && !it.recording }) return options
        // Only swap in the preferred app when the episode was playable on one of your apps anyway,
        // or it's a recent episode only listed as an add-on or purchase so far: the show's own app
        // gets it too (Dexter: Resurrection's newest showed "Play on Prime Video · Add-on" while
        // the show streams on your Paramount+).
        if (!options.first().included && !(recent && preferred.included)) return options
        return listOf(preferred.copy(url = "")) + options
    }

    /**
     * The episode list of the streaming service a show comes from, when that's one of your apps:
     * TVmaze lists a streaming show's episodes by the day they stream, where TMDB has the TV
     * broadcast (Dexter: Resurrection streams on Paramount+ on Friday, airs on Showtime on Sunday).
     * Null for a broadcast show, a service you don't have, or when TVmaze can't be reached.
     */
    private suspend fun streamingList(showId: String, imdbId: String?, title: String, firstAirDate: String?): List<EpisodeMatch.Ep>? =
        mazeSeries(showId, imdbId, title, firstAirDate)?.let { streamingListOf(it) }

    /**
     * The show on TVmaze (its episodes' streaming days and TV listing times). One look per show
     * every few hours: My List, title pages and the shared availability answer all ask, and TVmaze
     * only allows about 20 calls every 10 seconds.
     */
    private suspend fun mazeSeries(showId: String, imdbId: String?, title: String, firstAirDate: String?): app.tvremote.core.search.TvMazeSeries? {
        mazeSeriesCache[showId]?.takeIf { System.currentTimeMillis() - it.first < (if (it.second == null) 20 * 60_000L else 3 * 3600_000L) }?.let { return it.second }
        // Asked twice at once (the show's list and its availability answer): one TVmaze look.
        // As with the episode list: a page you're looking at doesn't wait on a background look.
        val lane = laneOfCaller()
        val bg = lane[BackgroundWork.Key] != null
        val job = synchronized(mazeLoading) {
            mazeLoading[showId]?.takeIf { it.second.isActive && (bg || !it.first) }?.second ?: rebuildScope.async(lane) {
                mazeSeriesNow(showId, imdbId, title, firstAirDate, bg).also { mazeSeriesCache[showId] = System.currentTimeMillis() to it }
            }.also { d ->
                mazeLoading[showId] = bg to d
                d.invokeOnCompletion { synchronized(mazeLoading) { if (mazeLoading[showId]?.second === d) mazeLoading.remove(showId) } }
            }
        }
        return job.await()
    }
    private val mazeLoading = HashMap<String, Pair<Boolean, kotlinx.coroutines.Deferred<app.tvremote.core.search.TvMazeSeries?>>>()
    private val mazeSeriesCache = ConcurrentHashMap<String, Pair<Long, app.tvremote.core.search.TvMazeSeries?>>()

    private suspend fun mazeSeriesNow(showId: String, imdbId: String?, title: String, firstAirDate: String?, background: Boolean): app.tvremote.core.search.TvMazeSeries? {
        val known = mazeIds[showId]
        val s = runCatching { tvMaze.series(imdbId, title, known, background) }.getOrNull() ?: return null
        // Found by name only: the same show only if it premiered the same year.
        val year = s.show.premiered?.take(4)
        if (known == null && (imdbId == null || s.show.imdbId != imdbId) && (year == null || year != firstAirDate?.take(4))) return null
        mazeIds[showId] = s.show.id
        return s
    }

    /**
     * When each day's episode airs on TV where you are, from TVmaze's listing (TV networks only;
     * a streaming-only show has no TV time). Earliest airing per day.
     */
    private fun tvTimes(s: app.tvremote.core.search.TvMazeSeries?): Map<LocalDate, java.time.Instant> {
        val network = s?.show?.network ?: return emptyMap()
        val zone = network.country?.timezone
        val live = AirTimes.isLive(s.show.name, s.show.type)
        val out = HashMap<LocalDate, java.time.Instant>()
        for (e in s.episodes) {
            val d = e.airdate?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: continue
            val at = AirTimes.tvAt(d, e.airtime?.takeIf { it.isNotBlank() } ?: s.show.schedule?.time, zone, live)
            out.merge(d, at) { a, b -> minOf(a, b) }
        }
        return out
    }

    private fun streamingListOf(s: app.tvremote.core.search.TvMazeSeries): List<EpisodeMatch.Ep>? {
        val web = s.show.webChannel?.name ?: return null
        // A channel you get inside Prime Video (MGM+) counts as one of your apps.
        val sid = Tmdb.serviceId(web) ?: "prime".takeIf { hub.myApps.hasPrimeChannel(web) } ?: return null
        val mine = hub.prefs.myServices
        if (sid !in mine && !(sid == "hulu" && "disney" in mine)) return null
        return s.episodes.filter { it.number != null && it.season > 0 }.map {
            EpisodeMatch.Ep(it.season, it.number!!, it.name, it.airdate?.let { d -> runCatching { LocalDate.parse(d.take(10)) }.getOrNull() })
        }
    }

    /**
     * The day a series' next episode (or premiere) that TMDB dates [tmdbDate] streams, for a show
     * not loaded in My List (Discover's Coming soon). [tmdbDate] itself when it doesn't stream earlier.
     */
    suspend fun streamingDate(tvId: String, imdbId: String?, tmdbDate: LocalDate): LocalDate =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { streamingDateNow(tvId, imdbId, tmdbDate) }

    private suspend fun streamingDateNow(tvId: String, imdbId: String?, tmdbDate: LocalDate): LocalDate {
        val series = hub.tmdbSeries(tvId) ?: return tmdbDate
        if (!StreamingDates.worthChecking(series.networks)) return tmdbDate
        val eps = series.episodes.map { EpisodeMatch.Ep(it.season, it.number, it.name, it.airDate?.let { d -> runCatching { LocalDate.parse(d.take(10)) }.getOrNull() }) }
        val stream = streamingList(tvId, series.imdbId ?: imdbId, series.name, series.firstAirDate) ?: return tmdbDate
        val earlier = StreamingDates.earlier(eps, stream)
        val ep = eps.filter { it.airDate == tmdbDate }.minWithOrNull(compareBy({ it.season }, { it.number })) ?: return tmdbDate
        return earlier[ep.key] ?: tmdbDate
    }

    /**
     * A recorded episode on YouTube TV once it has aired there: before it streams, YouTube TV is
     * the only way; after, it's first (or second, if you'd rather stream) next to the streaming app.
     */
    /**
     * [plain] (episodes dated as if you don't record it) with your recordings applied: an episode
     * that airs on [channel] on or after the day you turned recording on counts as out on its TV
     * day (when that's sooner) and plays on YouTube TV. Older ones stay streaming only.
     */
    private fun withRecordings(plain: List<EpisodeItem>, channel: String?, saved: SavedTitle?, today: LocalDate): List<EpisodeItem> {
        if (channel == null || saved?.recordsOnYttv != true) return plain
        val since = saved.recordingSince
        return plain.map { e ->
            val tv = e.tvDate ?: return@map e
            // Recorded if it airs after you turned recording on. By the airing's moment when known:
            // a late-night network listing (SNL, 11:29 PM Eastern) can fall on the next local day,
            // and it still gets recorded when it hadn't aired yet.
            val sinceAt = since.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant()
            if (e.tvAt?.isBefore(sinceAt) ?: tv.isBefore(since)) return@map e
            val ways = TvAirings.ways(tv, e.streamDate, e.streamDate != null, channel, recorded = true, today = today)
            withRecording(e.copy(airDate = ways.outDate, tvChannel = channel, outAt = outAt(ways, e.tvAt, e.streamAt, e.streamDate != null)), today)
        }
    }

    /** The moment an episode is out the way [ways] dates it: its TV airing for a recording, else streaming. */
    private fun outAt(ways: TvAirings.Ways, tvAt: java.time.Instant?, streamAt: java.time.Instant?, streams: Boolean): java.time.Instant? = when {
        ways.outDate == null -> null
        ways.playOnYouTubeTv -> tvAt
        streams -> streamAt ?: tvAt
        else -> tvAt
    }

    /** The app a show's drop time follows: its next-day partner (Peacock for NBC), else the first of your apps. */
    private fun partnerOrFirst(networks: List<String>, streamApps: List<String>): String? =
        TvAirings.partnerApp(networks, streamApps) ?: streamApps.firstOrNull()

    /** Sets (or clears, with null) when a series streams, and re-dates it. */
    fun setStreamMinutes(id: String, minutes: Int?) {
        val t = byId(id) ?: return
        editGen.incrementAndGet()
        save(_items.value.map { if (it.id == t.id) it.copy(streamMinutes = minutes) else it })
        cache.remove(t.id)
        rebuildScope.launch { runCatching { episodes(t.id, t.imdbId, t.title, refresh = true, allowPaid = false) } }
    }

    private fun withRecording(e: EpisodeItem, today: LocalDate): EpisodeItem {
        if (e.tvChannel == null) return e
        val now = java.time.Instant.now()
        // On YouTube TV once it has started airing, not from midnight of its day.
        val aired = e.tvAt?.let { !now.isBefore(it) } ?: e.tvDate?.let { !it.isAfter(today) } ?: return e
        if (!aired) return e
        val yttv = yttvOption()
        val streaming = e.options.filter { it.serviceId != "youtubetv" }
        val streamingOut = (e.streamAt?.let { !now.isBefore(it) } ?: e.streamDate?.let { !it.isAfter(today) }) == true && streaming.isNotEmpty()
        return when {
            !streamingOut -> e.copy(options = listOf(yttv), pendingLink = false)
            hub.prefs.preferYttv -> e.copy(options = listOf(yttv) + streaming)
            else -> e.copy(options = streaming + yttv)
        }
    }

    /** A saved list with every episode's apps in your order. */
    private fun arranged(d: SeriesData): SeriesData {
        val apps = hub.myApps
        fun fix(l: List<EpisodeItem>) = l.map { e -> e.copy(options = apps.arrange(e.options)) }
        return d.copy(episodes = fix(d.episodes), unrecorded = d.unrecorded?.let(::fix))
    }

    /** A saved movie's answer with its apps in your order. */
    private fun arranged(a: DeviceHub.Availability): DeviceHub.Availability =
        if (a is DeviceHub.Availability.Streaming) a.copy(options = hub.myApps.arrange(a.options)) else a

    /** Opens YouTube TV: there's no link to a recording, so you pick it from your Library there. */
    fun yttvOption() = WatchOption(
        serviceId = "youtubetv", serviceName = "YouTube TV", service = app.tvremote.core.search.Services.byApiId("youtubetv"),
        url = "", kind = "subscription", price = null, included = true, recording = true,
    )

    /** Marks a show (or movie) as one you record on YouTube TV, and reloads its dates. */
    fun setRecorded(id: String, on: Boolean) {
        val t = byId(id) ?: return
        editGen.incrementAndGet()
        val since = if (on) LocalDate.now().toString() else t.recordedSince
        save(_items.value.map { if (it.id == t.id) it.copy(recordsOnYttv = on, recordedSince = since) else it })
        hub.forgetAvailability(t.id)
        // Re-dated right away from what's loaded (no fetching), so the title page and My List
        // agree the moment you flip it; the full rebuild below follows.
        val had = cache[t.id]?.data
        val plain = had?.unrecorded
        if (had != null && plain != null) {
            val now = had.copy(episodes = withRecordings(plain, had.recordChannel, byId(t.id), LocalDate.now()))
            cache[t.id] = Cached(System.currentTimeMillis(), now)
            if (seriesSnaps.containsKey(t.id)) seriesSnaps[t.id] = now
            _rebuilt.tryEmit(t.id)
        } else cache.remove(t.id)
        // Rebuilt now (not on the next look), so My List shows the new dates as soon as you're back.
        rebuildScope.launch {
            runCatching {
                if (t.isSeries) episodes(t.id, t.imdbId, t.title, refresh = true, allowPaid = false)
                else byId(t.id)?.let { movieAvailability(it) }?.also { _rebuilt.tryEmit(t.id) }
            }
        }
    }

    /** Forgets loaded episode lists and answers (the YouTube TV channels changed), so the next look rebuilds them. */
    fun reloadAll() {
        editGen.incrementAndGet()
        cache.clear()
        // What My List shows before each title is rebuilt follows your app order right away.
        for (k in seriesSnaps.keys.toList()) seriesSnaps[k]?.let { seriesSnaps[k] = arranged(it) }
        for (k in movieSnaps.keys.toList()) movieSnaps[k]?.let { movieSnaps[k] = arranged(it) }
        hub.forgetAvailability(null)
        _reloaded.tryEmit(Unit)
    }

    /**
     * Bumped by every change of yours that changes dates (recording on or off, your channels). A list
     * that started building before it is built again, so an older answer never lands after a newer one.
     */
    private val editGen = java.util.concurrent.atomic.AtomicLong(0)
    private val rebuildScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    /** A show's list was rebuilt after a change of yours (or on its page): My List shows it right away. */
    private val _rebuilt = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 64)
    val rebuilt: kotlinx.coroutines.flow.SharedFlow<String> = _rebuilt
    private val _reloaded = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Every list needs rebuilding (your YouTube TV channels changed). */
    val reloaded: kotlinx.coroutines.flow.SharedFlow<Unit> = _reloaded

    /** What's already loaded for this show (any age), so a screen can draw it at once. */
    fun cached(showId: String): SeriesData? = cache[showId]?.data ?: seriesSnaps[showId]

    /**
     * Every episode of a series from TMDB (free): numbering, air dates, titles, summaries and
     * stills. The streaming catalog's per-episode links (saved on the phone for [linkMaxAgeMs];
     * with [allowPaid] false only saved links are used) are placed on TMDB's episodes by title,
     * since the two can number a show differently.
     */
    suspend fun episodes(
        showId: String, imdbId: String?, title: String = "", refresh: Boolean = false,
        allowPaid: Boolean = true, linkMaxAgeMs: Long = 30L * 24 * 3600_000,
        /** False for My List's own background check, which shows its results together. */
        announce: Boolean = true,
    ): SeriesData {
        cache[showId]?.takeIf { !refresh && System.currentTimeMillis() - it.at < 3 * 3600_000L }?.let { return it.data }
        val gen = editGen.get()
        // One build per show at a time: a title page opened while My List is checking that show
        // waits for the same answer instead of fetching everything a second time. Built outside the
        // caller, so leaving the page doesn't throw away a nearly finished answer.
        // A page you're looking at never waits on a background build (My List's re-check, which
        // queues behind every other show): it builds in its own lane. Background asks share either.
        val lane = laneOfCaller()
        val bg = lane[BackgroundWork.Key] != null
        val nowKey = "$showId|$allowPaid|now"
        val key = if (bg) "$showId|$allowPaid|later" else nowKey
        val job = synchronized(inFlight) {
            fun live(k: String) = inFlight[k]?.takeIf { it.first == gen && it.second.isActive }?.second
            live(nowKey) ?: (if (bg) live(key) else null)
                ?: rebuildScope.async(lane) { build(showId, imdbId, title, allowPaid, linkMaxAgeMs) }.also { d ->
                    inFlight[key] = gen to d
                    d.invokeOnCompletion { synchronized(inFlight) { if (inFlight[key]?.second === d) inFlight.remove(key) } }
                }
        }
        val built = job.await()
        // You changed something that moves dates while this was being built: build it again.
        if (editGen.get() != gen) return episodes(showId, imdbId, title, refresh = true, allowPaid = allowPaid, linkMaxAgeMs = linkMaxAgeMs, announce = announce)
        if (announce) _rebuilt.tryEmit(showId)
        return built
    }

    private val inFlight = HashMap<String, Pair<Long, kotlinx.coroutines.Deferred<SeriesData>>>()

    /** Where a show streams on your apps (YouTube TV's own on-demand aside), for the next-day rule. */
    private fun streamAppsOf(avail: DeviceHub.Availability?): List<String> =
        // Out later today on one of your apps: that app's drop time counts already.
        ((avail as? DeviceHub.Availability.Streaming)?.options ?: listOfNotNull((avail as? DeviceHub.Availability.Coming)?.option))
            .filter { it.included && it.serviceId != "youtubetv" }
            // A channel inside Prime Video (MGM+) keeps the channel's schedule, not Prime's own.
            .map { if (it.channel != null) "${it.serviceId}:${it.channel}" else it.serviceId }

    private suspend fun build(showId: String, imdbId: String?, title: String, allowPaid: Boolean, linkMaxAgeMs: Long): SeriesData {
        // Matching hundreds of episodes by title is real work: never on the screen's thread, where
        // My List checking every show at once would freeze the app (build 170).
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { coroutineScope {
            // Saved before TMDB knew the show (from the old TVmaze search); moved to its TMDB id once TMDB has it.
            val mazeId = TvMazeIds.of(showId)
            val tid = runCatching { hub.tmdbSeriesId(showId, imdbId) }.getOrNull()
            val linksId = if (mazeId != null) tid else showId
            val details = async {
                if (linksId == null) null
                else if (allowPaid) runCatching { hub.seriesDetails(linksId, linkMaxAgeMs) }.getOrNull() ?: hub.cachedDetails(linksId)
                else hub.cachedDetails(linksId)
            }
            val seriesAsync = async { tid?.let { hub.tmdbSeries(it) } }
            // A Hulu show's episodes as Disney+ numbers them, with each one's own link.
            val huluAsync = async {
                details.await()?.let { app.tvremote.core.search.HuluPage.seriesId(it.streamingOptions) }
                    ?.let { hub.huluEpisodes(it, soon = linkMaxAgeMs <= 6 * 3600_000L) }.orEmpty()
            }
            // Streaming days, for a show that streams before (or instead of) its TV broadcast.
            // TVmaze, for a show on TV: its streaming days and its TV listing times. Its slowest
            // step, so started as soon as TMDB's list is in, not after the streaming links.
            val mazeAsync = async {
                val series = seriesAsync.await()
                if (series == null || !StreamingDates.worthChecking(series.networks)) null
                else mazeSeries(showId, series.imdbId ?: imdbId, series.name.ifBlank { title }, series.firstAirDate)
            }
            // Started now, beside the episode list, rather than one after another: with a TMDB id
            // neither needs anything from the lists above.
            val earlyAvail = if (tid == null) null else async { runCatching { hub.availability(tid, imdbId) }.getOrNull() }
            val posterAsync = async { runCatching { hub.posterToday(tid ?: showId) }.getOrNull() }
            // Which of your apps has each season (TMDB by season): a show can be on an app for only
            // some seasons (From's first three on Netflix, its newest only on MGM+ in Prime Video).
            // Only asked for a show with more than one season on at least one of your apps. Started
            // as soon as TMDB's list and where-to-watch are in, beside the TVmaze look.
            val seasonWaysAsync = async {
                val s = seriesAsync.await()
                val a = earlyAvail?.await()
                val seasons = s?.episodes.orEmpty().map { it.season }.filter { it > 0 }.distinct()
                if (tid != null && streamAppsOf(a).isNotEmpty() && seasons.size > 1) runCatching { hub.seasonApps(tid, seasons) }.getOrDefault(emptyMap())
                else emptyMap()
            }
            val apiShow = details.await()
            val series = seriesAsync.await()
            if (series == null) {
                // TMDB couldn't be reached (or doesn't know the show yet): keep what was shown last
                // rather than a list numbered another way.
                (cache[showId]?.data ?: seriesSnaps[showId])?.let { return@coroutineScope it }
            }
            fun date(s: String?) = s?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
            val show = apiShow ?: series?.let { s ->
                Show(
                    id = showId, title = s.name.ifBlank { title }, imdbId = s.imdbId ?: imdbId, showType = "series",
                    overview = s.overview.orEmpty(), firstAirYear = s.firstAirDate?.take(4)?.toIntOrNull(),
                    imageSet = s.poster?.let { ImageSet(verticalPoster = VerticalImage(w360 = it)) },
                )
            } ?: Show(id = showId, title = title, imdbId = imdbId, showType = "series")
            // The show's app, from the same availability answer search and Watch use, so the Play
            // button names the same app as the badge (and the next-day rule knows where it streams).
            val availAsync = earlyAvail ?: async { runCatching { hub.availability(showId, imdbId ?: show.imdbId) }.getOrNull() }

            // The streaming catalog's episodes, by its own numbering ("Season 12" is season 12, not
            // its position: the catalog can skip seasons).
            val saEps = show.seasons.orEmpty().flatMapIndexed { si, season ->
                val sn = Regex("""(?i)season\s+(\d+)""").find(season.title)?.groupValues?.get(1)?.toIntOrNull() ?: (si + 1)
                season.episodes.orEmpty().mapIndexed { ei, ep -> Triple(sn, ei + 1, ep) }
            }
            val tm = series?.episodes.orEmpty()
            val tmEps = tm.map { EpisodeMatch.Ep(it.season, it.number, it.name, date(it.airDate)) }
            val tmByKey = tmEps.associateBy { it.key }
            val maze = mazeAsync.await()
            val streamDay = StreamingDates.earlier(tmEps, maze?.let { streamingListOf(it) }.orEmpty())
            val tvTimes = tvTimes(maze)
            val today = LocalDate.now()
            val avail = availAsync.await()
            // Where it streams on your apps (YouTube TV's own on-demand aside), for the next-day rule.
            val streamApps = streamAppsOf(avail)
            val tmSeasons = tm.map { it.season }.filter { it > 0 }.distinct()
            val seasonWays: Map<Int, List<WatchOption>> = seasonWaysAsync.await()
            val seasonApps: Map<Int, List<WatchOption>> = seasonWays.mapValues { (_, l) -> l.filter { it.included } }
            // A season TMDB lists, but only to buy or rent or on apps you don't have: none of yours
            // has it yet (SpongeBob's season 18, buy only, while seasons 1-16 are on Paramount+).
            // A network show's next-day partner is left alone: its newest season can lag on TMDB.
            fun notOnYours(season: Int): Boolean =
                seasonWays[season]?.let { l -> l.isNotEmpty() && l.none { it.included } } == true &&
                    TvAirings.partnerApp(series?.networks.orEmpty(), streamApps) == null
            val latestSeason = tmSeasons.maxOrNull()
            val networks = series?.networks.orEmpty()
            val nextDay = streamApps.isNotEmpty() && StreamingDates.worthChecking(networks) && TvAirings.streamsNextDay(networks, streamApps)
            val channel = if (hub.prefs.hasYttv) TvAirings.channelFor(networks, hub.prefs.yttvChannels) else null
            // Dated as if not recorded; recordings are applied last ([withRecordings]).
            val recorded = false
            // Each catalog episode's link goes on the TMDB episode with the same title; by number
            // only when one side has no real title. An unmatched link is left off (that episode's
            // link is then looked up on play) rather than put on the wrong episode.
            val linkFor = HashMap<String, app.tvremote.core.search.Episode>()
            for ((sn, n, ep) in saEps) {
                val sameKey = tmByKey["S${sn}E$n"]
                val hit = EpisodeMatch.find(EpisodeMatch.Ep(sn, n, ep.title, null), tmEps)
                    ?: sameKey?.takeIf { EpisodeMatch.generic(ep.title) || EpisodeMatch.generic(it.title) }
                    ?: continue
                if (hit.key !in linkFor || (hit.season == sn && hit.number == n)) linkFor[hit.key] = ep
            }
            // The streaming app's drop time: yours for the show, else learned from when the catalog
            // first saw recent episodes, else the app's usual time.
            // The newest season's app first: its episodes are the ones still coming (From's on MGM+, not Netflix).
            val newestApps = latestSeason?.let { seasonApps[it] }.orEmpty().map { if (it.channel != null) "${it.serviceId}:${it.channel}" else it.serviceId }
            val streamService = partnerOrFirst(networks, streamApps.sortedBy { if (it in newestApps) 0 else 1 })
            val learned = AirTimes.learn(tm.mapNotNull { e ->
                val sa = linkFor["S${e.season}E${e.number}"] ?: return@mapNotNull null
                // The day it was listed to stream, as the episodes below date it (the day after for a next-day partner).
                val listed = streamDay["S${e.season}E${e.number}"] ?: date(e.airDate)?.let { if (nextDay) it.plusDays(1) else it } ?: return@mapNotNull null
                val seen = sa.streamingOptions.values.flatten().filter { it.service.id == streamService?.substringBefore(':') }.mapNotNull { it.availableSince }.minOrNull()
                    ?: return@mapNotNull null
                listed to java.time.Instant.ofEpochSecond(seen)
            })
            val mine = byId(showId)?.streamMinutes
            val base = if (tm.isNotEmpty()) tm.map { e ->
                val sa = linkFor["S${e.season}E${e.number}"]
                val tv = date(e.airDate)
                val early = streamDay["S${e.season}E${e.number}"]
                // A network show on its streaming partner (NBC on Peacock): usually the next day.
                // Only for recent and coming episodes, and never over a listed streaming date.
                val guess = early == null && nextDay && tv != null && !tv.isBefore(today.minusDays(14))
                val stream = early ?: if (guess) tv!!.plusDays(1) else tv
                val ways = TvAirings.ways(tv, stream, streamApps.isNotEmpty(), channel, recorded)
                val tvAt = tv?.let { d -> if (networks.isEmpty() || StreamingDates.worthChecking(networks)) tvTimes[d] ?: AirTimes.tvAt(d, null, null, false) else null }
                val streamAt = stream?.takeIf { streamApps.isNotEmpty() }?.let { d ->
                    AirTimes.streamAt(
                        d, streamService, tvAt = tvAt?.takeIf { early == null && !guess && d == tv }, nextDayGuess = guess,
                        overrideMinutes = mine, learnedMinutes = learned,
                    )
                }
                EpisodeItem(
                    season = e.season, number = e.number,
                    title = e.name?.takeIf { it.isNotBlank() } ?: sa?.title?.takeIf { it.isNotBlank() } ?: "Episode ${e.number}",
                    airDate = ways.outDate,
                    options = sa?.let { hub.watchOptions(it.streamingOptions) }.orEmpty(),
                    summary = e.overview?.takeIf { it.isNotBlank() } ?: sa?.overview?.takeIf { it.isNotBlank() },
                    still = e.still,
                    minutes = e.minutes,
                    tvDate = tv,
                    tvChannel = channel?.takeIf { ways.onYouTubeTv },
                    streamDate = stream?.takeIf { streamApps.isNotEmpty() },
                    streamGuess = guess && streamApps.isNotEmpty(),
                    tvAt = tvAt, streamAt = streamAt,
                    outAt = outAt(ways, tvAt, streamAt, streamApps.isNotEmpty()),
                )
            } else saEps.map { (sn, n, ep) ->
                // TMDB doesn't list this show's episodes: the streaming catalog's list as it is.
                EpisodeItem(sn, n, ep.title.ifBlank { "Episode $n" }, null, hub.watchOptions(ep.streamingOptions), summary = ep.overview?.takeIf { it.isNotBlank() })
            }
            // Out but without a saved link (newer seasons, or links saved before they came out):
            // still listed and playable while the show streams on one of your apps; the link is
            // fetched on play. Never drop aired seasons just because the saved links lack them.
            val streams = base.any { it.options.isNotEmpty() } || show.streamingOptions.isNotEmpty() || apiShow == null
            val needsTemplate = base.any { it.options.isEmpty() && it.aired }
            // Stand-in for a pending episode's link: the same app as the latest saved one.
            val template = if (!needsTemplate) null else (base.lastOrNull { it.options.isNotEmpty() && it.options.first().url.isNotBlank() }?.options?.firstOrNull()
                ?: hub.watchOptions(show.streamingOptions).firstOrNull())?.copy(url = "")
                // No saved links: the app its badge names.
                ?: (avail as? DeviceHub.Availability.Streaming)?.options?.firstOrNull { it.included }
                // Or TMDB says which of your apps has it.
                ?: hub.freeServiceOption(tid ?: show.imdbId ?: imdbId)
                // No app known to have it: the episode stays in the list, with nothing to play ([WatchOption.unlisted]).
                ?: WatchOption("", "", null, "", "subscription", null, included = false)
            val withPending = base.map { e ->
                // Its streaming link is due when it streams, not when a recording of it is out.
                val d = e.streamDate ?: e.airDate
                val out = (e.streamAt ?: e.outAt)?.let { !java.time.Instant.now().isBefore(it) } ?: (d != null && !d.isAfter(today))
                val recent = d != null && !d.isBefore(today.minusDays(30))
                if (template != null && e.options.isEmpty() && out && mazeId == null && (apiShow == null || streams || recent)) {
                    // Never a stand-in app that doesn't have this season (Netflix for From's season 4):
                    // your top app that TMDB says has it instead.
                    val has = seasonApps[e.season].orEmpty()
                    // On none of your apps yet (only to buy or rent): those ways, never your app.
                    val stand = if (notOnYours(e.season)) oneEachApp(hub.myApps.arrange(seasonWays[e.season].orEmpty().map { it.copy(url = "") }))
                        else listOf(if (has.isEmpty() || has.any { it.serviceId == template.serviceId }) template else has.first().copy(url = ""))
                    e.copy(options = stand, pendingLink = true)
                }
                else e
            }
            // A streaming app over YouTube TV's own on-demand, which can only open YouTube TV.
            // A network show's next-day partner (Peacock for NBC) first, when you have it.
            val partner = TvAirings.partnerApp(networks, streamApps)
            // Your top-ranked app that has it (YouTube TV's on-demand ranks like any app; recordings are separate).
            val showApps = (avail as? DeviceHub.Availability.Streaming)?.options?.filter { it.included }.orEmpty()
            val preferred = showApps.let { l -> l.firstOrNull { it.serviceId == partner } ?: l.firstOrNull() }
            // A season's own top app, when TMDB says which of your apps have that season: never an
            // app that doesn't have it (Netflix for From's newest season).
            fun preferredFor(season: Int): WatchOption? {
                // None of your apps has this season yet: never swap one in (it would offer Paramount+
                // for SpongeBob's season 18, which is only to buy).
                if (notOnYours(season)) return null
                val has = seasonApps[season]?.takeIf { it.isNotEmpty() } ?: return preferred
                val l = showApps.filter { o -> has.any { it.serviceId == o.serviceId } }.ifEmpty { has }
                return l.firstOrNull { it.serviceId == partner } ?: l.firstOrNull()
            }
            val apps = hub.myApps
            val plain = withPending.distinctBy { it.key }.sortedWith(compareBy({ it.season }, { it.number }))
                .map { e -> e.withSeasonApps(seasonApps[e.season]) }
                .map { e ->
                    val pref = preferredFor(e.season)
                    if (pref == null) e
                    else {
                        val opts = oneEachApp(apps.arrange(
                            preferApp(e.options, pref, recent = (e.streamDate ?: e.airDate)?.let { !it.isBefore(today.minusDays(30)) } == true, partner = pref.serviceId == partner),
                        ))
                        // A swapped-in app has no episode link yet: Play looks it up first.
                        e.copy(options = opts, pendingLink = e.pendingLink || (opts.firstOrNull()?.url?.isBlank() == true && e.options.firstOrNull()?.url?.isNotBlank() == true))
                    }
                }
            val onHulu = huluAsync.await().takeIf { it.isNotEmpty() }?.let { app.tvremote.core.search.HuluPage.place(it, tmEps) }.orEmpty()
            val all = withRecordings(if (onHulu.isEmpty()) plain else plain.map { it.withHulu(onHulu[it.key]) }, channel, byId(showId), today)
            val poster = posterAsync.await() ?: series?.poster ?: show.poster
            val data = SeriesData(
                show, all,
                tvStatus = series?.let { if (it.ended) "Ended" else it.status },
                // TMDB's premiere date, or the shared availability's when it has none yet.
                premiere = date(series?.firstAirDate) ?: (avail as? DeviceHub.Availability.Coming)?.date,
                poster = poster,
                outlet = series?.networks?.lastOrNull()?.let { if (it.equals("Hulu", true)) "Disney+" else it },
                recordChannel = channel,
                streamApp = (latestSeason?.let(::preferredFor) ?: preferred)?.takeIf { it.serviceId != "youtubetv" }?.let { if (it.viaHulu) "Disney+" else it.serviceName },
                notOnYourApps = avail == DeviceHub.Availability.Unavailable ||
                    (avail is DeviceHub.Availability.Streaming && avail.options.none { it.included }),
                paidOnly = avail is DeviceHub.Availability.Streaming && avail.options.isNotEmpty() && avail.options.none { it.included },
                unrecorded = plain,
                seasonPosters = series?.seasonPosters.orEmpty(),
                comingOn = series?.let { hub.comingApps(it.networkIds, showId) }.orEmpty(),
            )
            updatePoster(showId, poster)
            cache[showId] = Cached(System.currentTimeMillis(), data)
            if (isSaved(showId)) {
                // Watched marks move to TMDB's numbering first (once per show); until that's done
                // the saved snapshot keeps the old list, which says what each old mark meant.
                val settled = if (series != null && tm.isNotEmpty()) remapIfNeeded(showId, all.map { it.copy(airDate = it.tvDate ?: it.airDate) }) else (byId(showId)?.numbering ?: NUMBERING_TMDB) >= NUMBERING_TMDB
                if (settled) {
                    seriesSnaps[showId] = data
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { writeSnap(showId) }
                }
            }
            data
        } }
    }

    // ------------------------------------------------- watched marks to TMDB's numbering (once)

    private val remapLock = kotlinx.coroutines.sync.Mutex()
    private val _numberingReport = MutableStateFlow(loadReport())
    /** What moving watched marks to TMDB's numbering changed, one line per show, for the user to read once. */
    val numberingReport: StateFlow<List<String>> = _numberingReport
    /** How many report lines the user has already seen. */
    val numberingReportSeen: Int get() = sp.getInt("numbering_report_seen", 0)
    fun markNumberingReportSeen() { sp.edit().putInt("numbering_report_seen", _numberingReport.value.size).apply() }

    private fun loadReport(): List<String> =
        runCatching { json.decodeFromString<List<String>>(sp.getString("numbering_report", "[]")!!) }.getOrDefault(emptyList())

    private fun addReport(line: String) {
        val list = _numberingReport.value + line
        _numberingReport.value = list
        sp.edit().putString("numbering_report", json.encodeToString(list)).apply()
    }

    /**
     * A copy of the saved list exactly as it was before this version changed anything (kept in
     * the backed-up prefs and as a file), made once.
     */
    private fun backupOnce() {
        if (sp.contains(BACKUP_KEY)) return
        val raw = sp.getString("items", "[]") ?: "[]"
        sp.edit().putString(BACKUP_KEY, raw).commit()
        runCatching { java.io.File(filesDir, "watched-backup-before-tmdb.json").takeIf { !it.exists() }?.writeText(raw) }
    }

    private fun setNumbering(id: String) =
        save(_items.value.map { if (it.id == id) it.copy(numbering = NUMBERING_TMDB) else it })

    /**
     * Moves a saved show's watched marks from the numbering My List showed before (the saved
     * snapshot, or the old sources when there's none) to TMDB's. Each mark goes to the same
     * episode by title; a mark that can't be placed for sure, where its number now belongs to a
     * different episode, is set aside (kept in [SavedTitle.parked] and reported), never guessed.
     * False when it couldn't be checked now: nothing changes and it's tried again next time.
     */
    private suspend fun remapIfNeeded(showId: String, fresh: List<EpisodeItem>): Boolean = remapLock.withLock {
        val t = byId(showId) ?: return@withLock true
        if (t.numbering >= NUMBERING_TMDB) return@withLock true
        if (t.watched.none { it != MOVIE_KEY }) { setNumbering(t.id); return@withLock true }
        snapshotReady.first { it }
        val old = (listOf(t.id) + t.aliases).firstNotNullOfOrNull { seriesSnaps[it] }?.episodes?.takeIf { it.isNotEmpty() }
            ?.map { EpisodeMatch.Ep(it.season, it.number, it.title, it.airDate) }
            ?: legacyEpisodes(t)
            ?: return@withLock false
        val r = WatchedRemap.remap(t.watched, old, fresh.map { EpisodeMatch.Ep(it.season, it.number, it.title, it.airDate) })
        val current = byId(showId) ?: return@withLock true
        save(_items.value.map {
            if (it.id != current.id) it
            else it.copy(watched = r.watched, numbering = NUMBERING_TMDB, parked = it.parked + r.parked.mapValues { (_, v) -> v.orEmpty() })
        })
        // Alerts already sent follow their episodes, so none is repeated or skipped.
        if (r.moved.isNotEmpty()) {
            val ids = setOf(current.id) + current.aliases
            hub.prefs.alertedEpisodes = hub.prefs.alertedEpisodes.map { k ->
                val id = k.substringBefore('|')
                if (id in ids) r.moved[k.substringAfter('|')]?.let { "$id|$it" } ?: k else k
            }.toSet()
        }
        if (r.moved.isNotEmpty() || r.parked.isNotEmpty()) addReport(buildString {
            append(current.title).append(": ")
            if (r.moved.isNotEmpty()) {
                val byNew = r.moved.entries.sortedWith(compareBy({ keyOrder(it.key) }))
                append("${r.moved.size} watched episode${if (r.moved.size == 1) "" else "s"} renumbered to match TMDB (")
                append(byNew.take(4).joinToString(", ") { "${it.key} is now ${it.value}" })
                if (byNew.size > 4) append(", …")
                append(").")
            }
            if (r.parked.isNotEmpty()) {
                if (r.moved.isNotEmpty()) append(" ")
                append("${r.parked.size} couldn't be matched for sure, so they're set aside, not marked: ")
                append(r.parked.entries.sortedBy { keyOrder(it.key) }.joinToString(", ") { (k, v) -> if (v.isNullOrBlank()) k else "$k \u201c$v\u201d" })
                append(". Mark them again on the show's page if you've seen them.")
            }
        })
        true
    }

    private fun keyOrder(k: String): Long =
        Regex("""S(\d+)E(\d+)""").find(k)?.let { it.groupValues[1].toLong() * 10_000 + it.groupValues[2].toLong() } ?: Long.MAX_VALUE

    /**
     * The list My List showed for a show before this version, rebuilt the way it was built
     * (streaming catalog's numbering, TVmaze's for anything the catalog lacked), for the one-time
     * move of its watched marks when no saved snapshot has it. Null if it can't be rebuilt now.
     */
    private suspend fun legacyEpisodes(t: SavedTitle): List<EpisodeMatch.Ep>? {
        val maze = runCatching { tvMaze.series(t.imdbId, t.title, (listOf(t.id) + t.aliases).firstNotNullOfOrNull { mazeIds[it] ?: TvMazeIds.of(it) }) }.getOrNull()
        val m = maze?.episodes.orEmpty().filter { it.number != null && it.season > 0 }.associateBy { it.season to it.number!! }
        fun date(s: String?) = s?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val sa = (listOf(t.id) + t.aliases).firstNotNullOfOrNull { hub.cachedDetails(it) }
        val fromSa = sa?.seasons.orEmpty().flatMapIndexed { si, season ->
            val sn = Regex("""(?i)season\s+(\d+)""").find(season.title)?.groupValues?.get(1)?.toIntOrNull() ?: (si + 1)
            season.episodes.orEmpty().mapIndexed { ei, ep ->
                val n = ei + 1
                EpisodeMatch.Ep(sn, n, ep.title.ifBlank { m[sn to n]?.name ?: "" }, date(m[sn to n]?.airdate))
            }
        }
        val known = fromSa.map { it.key }.toSet()
        val extra = m.values.filter { "S${it.season}E${it.number}" !in known }.map { EpisodeMatch.Ep(it.season, it.number!!, it.name, date(it.airdate)) }
        if (maze == null && sa == null) return null
        return (fromSa + extra).takeIf { it.isNotEmpty() }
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
            nextDate = upcoming?.outDay?.takeIf { !it.isBefore(today) } ?: premiere,
            watchedCount = aired.count { it.key in watched },
            airedCount = aired.size,
            release = releasePattern(episodes, released, data.tvStatus == "Ended"),
            comingOn = if (released) emptyList() else data.comingOn,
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

    /** Fills a saved title's poster and IMDb id from the shared title record (shows and movies alike). */
    suspend fun refreshInfo(t: SavedTitle) {
        updatePoster(t.id, hub.posterToday(t.id))
        if (t.imdbId == null) {
            val info = hub.titleInfo(t.id) ?: return
            val imdb = info.imdbId ?: runCatching { hub.tmdbImdb(t.id) }.getOrNull() ?: return
            save(_items.value.map { if (it.id == t.id) it.copy(imdbId = imdb) else it })
        }
    }

    /** Keeps a saved title's poster the one every other screen shows. */
    internal fun updatePoster(id: String, poster: String?) {
        poster ?: return
        if (_items.value.any { it.id == id && it.poster != poster }) saveWith { l -> l.map { if (it.id == id) it.copy(poster = poster) else it } }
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
        // Nowhere to play it, as far as anyone had listed: looked up again, and said if that's still so.
        if (option.unlisted) {
            hub.act {
                val now = episodes(showId, byId(showId)?.imdbId, title, refresh = true).episodes.firstOrNull { it.key == episode.key }
                val found = now?.options?.firstOrNull { it.included && !it.unlisted }
                if (found != null) play(showId, title, now, found) else hub.say("No app is listed for $title yet.")
            }
            return
        }
        if (option.serviceId == "youtubetv" || !(episode.pendingLink && option.url.isBlank())) {
            hub.watch(option, title, series = true, episode = option.url.isNotBlank(), ep = episode.season to episode.number, showId = showId)
        } else {
            // Came out after the links were saved: get fresh links for this show once, then play.
            hub.act {
                val saved = byId(showId)
                val fresh = episodes(showId, saved?.imdbId, title, refresh = true, linkMaxAgeMs = 6 * 3600_000L)
                // Still no episode link: open the show in its app (link, Apple TV app or search).
                // Only a link on the same app: never trade your app for an add-on the episode also lists.
                val opt = fresh.episodes.firstOrNull { it.key == episode.key }?.options
                    ?.firstOrNull { it.url.isNotBlank() && it.serviceId == option.serviceId }
                    ?: option
                hub.watch(opt, title, series = true, episode = opt !== option, ep = episode.season to episode.number, showId = showId)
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
internal data class SnapOption(
    val serviceId: String, val serviceName: String, val url: String, val kind: String,
    val price: String? = null, val included: Boolean, val viaHulu: Boolean = false,
    val appleTvUrl: String? = null, val showId: String? = null, val channel: String? = null,
    val recording: Boolean = false, val throughHulu: Boolean = false,
) {
    fun toOption() = WatchOption(serviceId, serviceName, app.tvremote.core.search.Services.byApiId(serviceId), url, kind, price, included, viaHulu, appleTvUrl, showId, channel, recording, throughHulu)
    companion object {
        fun of(o: WatchOption) = SnapOption(o.serviceId, o.serviceName, o.url, o.kind, o.price, o.included, o.viaHulu, o.appleTvUrl, o.showId, o.channel, o.recording, o.throughHulu)
    }
}

@Serializable
private data class SnapEpisode(
    val season: Int, val number: Int, val title: String, val airDate: String? = null,
    val options: List<SnapOption> = emptyList(), val pendingLink: Boolean = false, val summary: String? = null,
    val still: String? = null,
    val tvDate: String? = null,
    val tvChannel: String? = null,
    val streamDate: String? = null,
    val streamGuess: Boolean = false,
    /** [EpisodeItem.tvAt], [EpisodeItem.streamAt], [EpisodeItem.outAt] as epoch seconds. */
    val tvAt: Long? = null,
    val streamAt: Long? = null,
    val outAt: Long? = null,
    val disneyCode: String? = null,
    val minutes: Int? = null,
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
    val recordChannel: String? = null,
    val streamApp: String? = null,
    val notOnYourApps: Boolean = false,
    val paidOnly: Boolean = false,
    val seasonPosters: Map<Int, String> = emptyMap(),
    val comingOn: List<SnapOption> = emptyList(),
) {
    fun toData(): SeriesData {
        fun date(s: String?) = s?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return SeriesData(
            show,
            episodes.map {
                EpisodeItem(
                    it.season, it.number, it.title, date(it.airDate), it.options.map(SnapOption::toOption), it.pendingLink, it.summary, it.still,
                    tvDate = date(it.tvDate), tvChannel = it.tvChannel, streamDate = date(it.streamDate), streamGuess = it.streamGuess,
                    tvAt = it.tvAt?.let(java.time.Instant::ofEpochSecond), streamAt = it.streamAt?.let(java.time.Instant::ofEpochSecond),
                    outAt = it.outAt?.let(java.time.Instant::ofEpochSecond), disneyCode = it.disneyCode, minutes = it.minutes,
                )
            },
            tvStatus, date(premiere), poster, outlet, recordChannel, streamApp, notOnYourApps = notOnYourApps, paidOnly = paidOnly,
            seasonPosters = seasonPosters, comingOn = comingOn.map(SnapOption::toOption),
        )
    }
    companion object {
        fun of(d: SeriesData) = SeriesSnap(
            d.show.copy(seasons = null),
            d.episodes.map { e ->
                SnapEpisode(
                    e.season, e.number, e.title, e.airDate?.toString(), e.options.map(SnapOption::of), e.pendingLink, e.summary, e.still,
                    e.tvDate?.toString(), e.tvChannel, e.streamDate?.toString(), e.streamGuess,
                    e.tvAt?.epochSecond, e.streamAt?.epochSecond, e.outAt?.epochSecond, e.disneyCode, e.minutes,
                )
            },
            d.tvStatus, d.premiere?.toString(), d.poster, d.outlet, d.recordChannel, d.streamApp, d.notOnYourApps, d.paidOnly,
            d.seasonPosters, d.comingOn.map(SnapOption::of),
        )
    }
}

@Serializable
private data class MovieSnap(
    /** "streaming", "coming" or "unavailable". */
    val kind: String,
    val options: List<SnapOption> = emptyList(),
    val date: String? = null,
    val tvChannel: String? = null,
    val tvDate: String? = null,
    /** A coming movie: rent/buy ways out now ([DeviceHub.Availability.Coming.paidNow]). */
    val paid: List<SnapOption> = emptyList(),
    val paidOnly: Boolean = false,
    val theaters: Boolean = false,
) {
    fun toAvailability(): DeviceHub.Availability? = when (kind) {
        "streaming" -> DeviceHub.Availability.Streaming(options.map(SnapOption::toOption))
        "coming" -> date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?.let { DeviceHub.Availability.Coming(it, options.firstOrNull()?.toOption(), tvChannel, tvDate?.let { d -> runCatching { LocalDate.parse(d) }.getOrNull() }, paid.map(SnapOption::toOption), paidOnly, theaters) }
        "unavailable" -> DeviceHub.Availability.Unavailable
        else -> null
    }
    companion object {
        fun of(a: DeviceHub.Availability) = when (a) {
            is DeviceHub.Availability.Streaming -> MovieSnap("streaming", a.options.map(SnapOption::of))
            is DeviceHub.Availability.Coming -> MovieSnap("coming", listOfNotNull(a.option?.let(SnapOption::of)), a.date.toString(), a.tvChannel, a.tvDate?.toString(), a.paidNow.map(SnapOption::of), a.paidOnly, a.theaters)
            DeviceHub.Availability.Unavailable -> MovieSnap("unavailable")
        }
    }
}
