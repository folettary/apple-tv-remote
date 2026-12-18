package app.tvremote.core.search

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

@Serializable
data class TvMazeShow(
    val id: Int,
    val name: String = "",
    /** "Running", "Ended", "To Be Determined" or "In Development". */
    val status: String? = null,
    val premiered: String? = null, // "2027-01-03", null if not announced
    val type: String? = null,
    val summary: String? = null, // HTML
    val image: TvMazeImage? = null,
    val network: TvMazeNamed? = null,
    val webChannel: TvMazeNamed? = null,
    val externals: TvMazeExternals? = null,
    /** Its usual slot, e.g. "23:29" on Saturday, in its network's time zone. */
    val schedule: TvMazeSchedule? = null,
) {
    val poster: String? get() = image?.medium ?: image?.original
    /** Where it airs or streams, e.g. "Prime Video" or "HBO". */
    val outlet: String? get() = webChannel?.name ?: network?.name
    val imdbId: String? get() = externals?.imdb
    val plainSummary: String get() = summary.orEmpty().replace(Regex("<[^>]+>"), "").trim()
}

@Serializable
data class TvMazeImage(val medium: String? = null, val original: String? = null)

@Serializable
data class TvMazeNamed(val name: String? = null, val country: TvMazeCountry? = null)

@Serializable
data class TvMazeCountry(val code: String? = null, val timezone: String? = null)

@Serializable
data class TvMazeSchedule(val time: String? = null, val days: List<String> = emptyList())

@Serializable
data class TvMazeExternals(val imdb: String? = null)

/** A series as TVmaze knows it: its status and every episode it has listed, aired or not. */
data class TvMazeSeries(val show: TvMazeShow, val episodes: List<TvMazeEpisode>)

@Serializable
data class TvMazeEpisode(
    val id: Int = 0,
    val name: String? = null,
    val season: Int = 0,
    val number: Int? = null,
    val airdate: String? = null, // "2024-03-08"
    /** Start time in the network's time zone ("21:00"); blank for streaming-only shows. */
    val airtime: String? = null,
    /** The East Coast start as an instant ("2026-12-13T04:29:00+00:00"). */
    val airstamp: String? = null,
    val summary: String? = null, // HTML
    val runtime: Int? = null,
    /** A still from the episode, when TVmaze has one. */
    val image: TvMazeImage? = null,
) {
    /** The episode's still: the full-size one (sharp at phone width), else the small one. */
    val still: String? get() = (image?.original ?: image?.medium)?.takeIf { it.isNotBlank() }?.replace("http://", "https://")
}

/**
 * TVmaze (https://www.tvmaze.com/api), a free public API with no key. TMDB is the source of show
 * data; TVmaze gives the streaming day for shows that stream before their TV broadcast (see
 * [StreamingDates]), and matches watched marks and shows saved before the move to TMDB once.
 */
class TvMaze(private val http: OkHttpClient = LanHttp.client, private val base: String = "https://api.tvmaze.com") {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /**
     * Looks a series up by IMDb id, or by exact name when TVmaze has no IMDb id for it yet
     * (common for shows that haven't premiered). Null if TVmaze doesn't know it.
     */
    /**
     * [background]: nobody is waiting on this answer (My List's re-check). It goes in the slow lane,
     * which keeps some of TVmaze's allowance free for a page you open meanwhile.
     */
    suspend fun series(imdbId: String?, title: String, tvMazeId: Int? = null, background: Boolean = false): TvMazeSeries? = withContext(Dispatchers.IO) {
        fun fetch(url: String) = get(url, background)
        var embedded: TvMazeSeries? = null
        val show = tvMazeId?.let { id ->
            runCatching {
                val body = json.decodeFromString<TvMazeShowWithEpisodes>(fetch("$base/shows/$id?embed=episodes"))
                val s = body.toShow()
                body.embedded?.episodes?.let { embedded = TvMazeSeries(s, it) }
                s
            }.getOrNull()
        } ?: imdbId?.let { id ->
            runCatching { json.decodeFromString<TvMazeShow>(fetch("$base/lookup/shows?imdb=$id")) }.getOrNull()
        } ?: runCatching {
            val q = java.net.URLEncoder.encode(title, "UTF-8")
            json.decodeFromString<TvMazeShow>(fetch("$base/singlesearch/shows?q=$q"))
                .takeIf { it.name.equals(title, ignoreCase = true) }
        }.getOrNull()
        show ?: return@withContext null
        // Asked for by id: one call brings the show and its episodes together.
        embedded?.let { return@withContext it }
        val eps = runCatching {
            json.decodeFromString<List<TvMazeEpisode>>(fetch("$base/shows/${show.id}/episodes"))
        }.getOrDefault(emptyList())
        TvMazeSeries(show, eps)
    }

    /**
     * TVmaze allows about 20 calls every 10 seconds. A busy moment (My List checking every show at
     * once) gets 429: wait and ask again instead of treating the show as unknown or episode-less.
     */
    private fun get(url: String, background: Boolean): String {
        var attempt = 0
        val lane = if (background) laterGate else gate
        while (true) {
            if (background) laterPace.await()
            lane.acquire()
            val result = try {
                http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    when {
                        resp.isSuccessful -> Result.success(resp.body!!.string())
                        resp.code == 429 && attempt < 5 ->
                            Result.failure(Throttled(resp.header("Retry-After")?.toLongOrNull()?.times(1000) ?: (1500L * (attempt + 1))))
                        else -> throw IOException("TVmaze HTTP ${resp.code}")
                    }
                }
            } finally {
                lane.release()
            }
            val e = result.exceptionOrNull() as? Throttled ?: return result.getOrThrow()
            Thread.sleep(e.waitMs.coerceIn(500L, 10_000L))
            attempt++
        }
    }

    private class Throttled(val waitMs: Long) : Exception()

    companion object {
        /** A few calls at a time across the whole app, so a long list doesn't trip the rate limit. */
        private val gate = java.util.concurrent.Semaphore(6)
        /** Background looks: two at a time, and at most 10 calls in any 10 seconds (TVmaze allows
         *  about 20), so a page opened meanwhile has calls left and isn't turned away. */
        private val laterGate = java.util.concurrent.Semaphore(2)
        private val laterPace = Pace(10, 10_000L)
    }

    /** At most [calls] starts in any [windowMs]; a caller over that waits for the oldest to age out. */
    internal class Pace(private val calls: Int, private val windowMs: Long, private val clock: () -> Long = System::currentTimeMillis) {
        private val starts = ArrayDeque<Long>()
        fun await() {
            while (true) {
                val wait = synchronized(this) {
                    val now = clock()
                    while (starts.isNotEmpty() && now - starts.first() >= windowMs) starts.removeFirst()
                    if (starts.size < calls) { starts.addLast(now); 0L } else starts.first() + windowMs - now
                }
                if (wait <= 0L) return
                Thread.sleep(wait.coerceIn(10L, windowMs))
            }
        }
    }
}

@Serializable
private data class TvMazeEmbedded(val episodes: List<TvMazeEpisode>? = null)

/** A show fetched with ?embed=episodes: the show's fields plus its episodes. */
@Serializable
private data class TvMazeShowWithEpisodes(
    val id: Int,
    val name: String = "",
    val status: String? = null,
    val premiered: String? = null,
    val type: String? = null,
    val summary: String? = null,
    val image: TvMazeImage? = null,
    val network: TvMazeNamed? = null,
    val webChannel: TvMazeNamed? = null,
    val externals: TvMazeExternals? = null,
    val schedule: TvMazeSchedule? = null,
    @kotlinx.serialization.SerialName("_embedded") val embedded: TvMazeEmbedded? = null,
) {
    fun toShow() = TvMazeShow(id, name, status, premiered, type, summary, image, network, webChannel, externals, schedule)
}

/** Ids of titles saved from TVmaze search in earlier versions look like "tvmaze:12345". */
object TvMazeIds {
    const val PREFIX = "tvmaze:"
    fun of(id: String): Int? = id.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toIntOrNull()
}
