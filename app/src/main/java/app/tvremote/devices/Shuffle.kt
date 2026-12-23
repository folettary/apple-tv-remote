package app.tvremote.devices

import android.content.Context
import android.os.PowerManager
import app.tvremote.core.search.WatchOption
import app.tvremote.core.shuffle.EpisodeWatch
import app.tvremote.core.shuffle.EpisodeWatch.Stage
import app.tvremote.core.shuffle.EpisodeWatch.Why
import app.tvremote.core.shuffle.ShufflePick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Random episodes of a show, one after another. When one ends the next comes on by itself where
 * the TV says what's playing (Apple TV, Roku, Fire TV); anywhere it can't be sure, [next] is one
 * press away. It never marks anything watched, never moves a show in My List, and never takes the
 * TV from something you put on yourself.
 *
 * This is the first step of shuffle mode: one show at a time, with every jump written down
 * ([jumps]) so real TVs can show how well it works before the rest is built.
 */
class Shuffle(private val hub: DeviceHub, private val context: Context) {

    enum class Doing {
        OPENING, PLAYING,
        /** The next one comes on in [Run.nextIn] seconds. */
        ENDING,
        /** The episode should be over, but this TV can't say for sure. */
        DUE,
        /** Something else is on: waiting to be asked back. */
        ASIDE,
        /** Several in a row with nobody touching anything: paused until you say so. */
        STILL_THERE,
    }

    data class Run(
        val showId: String, val imdbId: String?, val title: String,
        /** The room it plays in. It waits while another room is active. */
        val room: String,
        val doing: Doing, val episode: EpisodeItem, val service: String,
        val nextIn: Int? = null,
        /** How much of the episode has played, 0 to 1, when the TV (or its listing) says. */
        val progress: Float? = null,
        /** This TV doesn't report playback, so you press for the next one. */
        val blind: Boolean = false,
    )

    /** One jump from an episode to the next, for finding out how well this works on each TV. */
    @Serializable
    data class Jump(
        val at: Long, val room: String, val device: String, val from: String?, val to: String,
        val fromApp: String?, val toApp: String,
        /** Why it jumped: "start", "end", "app went on", "stopped" or "pressed". */
        val why: String,
        /** Where the old one was, and its length: by the TV, or listed ([listed]). */
        val positionMs: Long? = null, val lengthMs: Long? = null, val listed: Boolean = false,
        /** From sending the link to the new episode playing; null: it never did (or the TV can't say). */
        val tookMs: Long? = null,
        /** The new one didn't start at the beginning. */
        val startedAtMs: Long? = null,
        /** It stopped on a page first: Play or a profile was needed. */
        val neededPress: Boolean = false,
        /** The longest this phone went without checking the TV during the old episode. */
        val longestGapMs: Long? = null,
        val blind: Boolean = false,
    )

    private val _run = MutableStateFlow<Run?>(null)
    val run: StateFlow<Run?> = _run
    private val _jumps = MutableStateFlow(load())
    /** The latest jumps, newest first. */
    val jumps: StateFlow<List<Jump>> = _jumps

    private var loop: Job? = null
    private var watch: EpisodeWatch? = null
    private var sentAt = 0L
    private var pool: List<EpisodeItem> = emptyList()
    private var autoInARow = 0
    private var longestGap = 0L
    /** True while [hub].watch is being called from here, so its own Play doesn't end the shuffle. */
    private var ours = false
    private val awake by lazy { context.getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tvremote:shuffle")?.apply { setReferenceCounted(false) } }

    /** One thing at a time: a press and the episode ending can come at the same moment. */
    private val lane = Dispatchers.IO.limitedParallelism(1)

    /** The run in the room the remote is on. */
    val here: Run? get() = _run.value?.takeIf { it.room == hub.activeTvId.value }

    /** The old episode is still on while the new one's link lands: a launch mustn't take it for the new one. */
    internal fun oldStillOn(): Boolean = here?.doing == Doing.OPENING && watch?.waiting == true && !(here?.blind ?: false)

    /** A show being shuffled doesn't count as watched, or move up in My List. */
    internal fun isShuffling(title: String): Boolean = _run.value?.title.equals(title, ignoreCase = true)

    /** The way to play [ep] straight from a link on this room's TV, on an app you have; null when there's none. */
    internal fun wayToPlay(ep: EpisodeItem): WatchOption? = ep.options.firstOrNull { o ->
        o.included && o.serviceId != "youtubetv" && o.url.isNotBlank() && (hub.isSmart || when (routeFor(o)) {
            Route.DIRECT -> true
            // The Apple TV app's own page for it (Paramount+, Peacock). A Hulu link becomes a Disney+ one on the way.
            Route.APPLE_TV_APP -> o.viaHulu || o.appleTvUrl != null
            Route.SEARCH -> false
        })
    }

    /** Whether [eps] has enough to shuffle in this room. */
    fun canShuffle(eps: List<EpisodeItem>): Boolean = eps.asSequence().filter { it.season > 0 && it.aired && wayToPlay(it) != null }.take(2).count() == 2

    /** Starts shuffling a show in the active room. */
    fun start(showId: String, imdbId: String?, title: String) = hub.act {
        val eps = library.episodes(showId, imdbId, title).episodes.filter { it.season > 0 && it.aired }.distinctBy { it.key }.sortedWith(compareBy({ it.season }, { it.number }))
        val some = eps.filter { wayToPlay(it) != null }
        if (some.size < 2) { say("$title can't be shuffled on ${activeName}: its app doesn't open single episodes there."); return@act }
        withContext(lane) {
            end()
            pool = some
            val first = pick(showId) ?: return@withContext
            autoInARow = 0
            _run.value = Run(showId, imdbId, title, activeTvId.value, Doing.OPENING, first, "", blind = isGoogleTv)
            go(first, "start", follow = true)
        }
    }

    /** The next random one, now. */
    fun next() {
        hub.act {
            withContext(lane) {
                val r = here ?: return@withContext
                // A second tap of the same press.
                if (System.currentTimeMillis() - sentAt < 1200) return@withContext
                autoInARow = 0
                pick(r.showId)?.let { go(it, "pressed") }
            }
        }
    }

    /** Stops shuffling. What's on plays on. */
    fun end() {
        loop?.cancel(); loop = null; watch = null
        _run.value = null
        runCatching { awake?.release() }
    }

    /** Play from anywhere else in the app: you've moved on. */
    internal fun onPlay() { if (!ours) end() }

    /** Any key or button on the remote: somebody's there. */
    internal fun touched() { autoInARow = 0 }

    private fun pick(showId: String): EpisodeItem? {
        val key = "shuffled_$showId"
        val recent = hub.prefs.getStr(key)?.split(',').orEmpty()
        val ep = ShufflePick.next(pool.map { ShufflePick.Ep(it.key, it.title) }, recent)?.let { p -> pool.first { it.key == p.key } } ?: return null
        hub.prefs.putStr(key, (recent - ep.key + ep.key).takeLast(ShufflePick.NO_REPEAT + 1).joinToString(","))
        return ep
    }

    private fun look(now: Long): EpisodeWatch.Look? = hub.nowPlaying.value?.takeUnless { it.live }?.let { n ->
        EpisodeWatch.Look(
            now, n.app,
            // A Roku never names anything: its title is our own guess from what Play sent.
            name = if (hub.isRoku) null else if (hub.isFireTv && n.title.equals(_run.value?.title, ignoreCase = true) && n.subtitle == null) null
                else listOfNotNull(n.title?.takeIf { it != n.app }, n.subtitle).joinToString(" · ").ifBlank { null },
            positionMs = n.positionNow(now),
            // A Fire TV's length is TMDB's, not the episode's own.
            durationMs = n.durationMs.takeUnless { hub.isFireTv }, paused = n.paused,
        )
    }

    private fun go(ep: EpisodeItem, why: String, follow: Boolean = false) {
        val r = _run.value ?: return
        val option = wayToPlay(ep) ?: return
        val old = r.episode.takeIf { why != "start" }
        val w = watch
        val now = System.currentTimeMillis()
        // Asked again before the last one got going: what was on before that is still the old one.
        val before = if (w != null && w.waiting) lastBefore else look(now)
        lastBefore = before
        val listed = old?.let { hub.runtimeFor(r.showId, r.imdbId, it.season, it.number) }
        note(Jump(
            now, hub.activeName, hub.launchDeviceKey().substringBefore(':'), old?.code, ep.code, before?.app, if (option.viaHulu) "Disney+" else option.serviceName, why,
            positionMs = w?.lastPositionMs, lengthMs = w?.lengthMs ?: listed, listed = w?.lengthMs == null && listed != null,
            longestGapMs = longestGap.takeIf { old != null && it > 0 }, blind = r.blind,
        ))
        sentAt = now; longestGap = 0
        watch = EpisodeWatch(now, before)
        // Ended in the meantime: it stays ended.
        _run.update { it?.copy(doing = Doing.OPENING, episode = ep, service = if (option.viaHulu) "Disney+" else option.serviceName, nextIn = null, progress = null) }
        if (_run.value == null) return
        ours = true
        try { hub.watch(option, r.title, series = true, episode = true, ep = ep.season to ep.number, showId = r.showId, quiet = !follow) } finally { ours = false }
        // The phone's processor must keep going with the screen off, or the end of the episode slips by.
        if (!r.blind) runCatching { awake?.acquire(AWAKE_MS) }
        if (loop?.isActive != true) loop = hub.scope.launch(lane) { follow() }
    }
    private var lastBefore: EpisodeWatch.Look? = null

    /** Looks at the TV once a second for as long as the shuffle is on. */
    private suspend fun follow() = coroutineScope {
        // Keeps Now Playing being asked for with the app closed and the phone locked.
        val asking = launch { hub.nowPlaying.collect { } }
        var lastLook = System.currentTimeMillis()
        var pressNeeded = false
        var rewound = false
        var forJump = 0L
        var heard = lastLook
        var askedPower = lastLook
        try {
            while (true) {
                delay(1000)
                val r = _run.value ?: break
                val now = System.currentTimeMillis()
                longestGap = maxOf(longestGap, now - lastLook); lastLook = now
                if (r.room != hub.activeTvId.value) { heard = now; askedPower = now; continue }
                val w = watch ?: continue
                if (forJump != sentAt) { forJump = sentAt; heard = now; askedPower = now; pressNeeded = false; rewound = false }
                val listed = hub.runtimeFor(r.showId, r.imdbId, r.episode.season, r.episode.number)
                // Nothing on for a while: turned off means it's over, and so does silence that goes on and on.
                if (hub.nowPlaying.value != null) { heard = now; askedPower = now }
                if (now - askedPower > QUIET_ASK_MS) {
                    askedPower = now
                    if (runCatching { hub.refreshActivePower() }.getOrNull() == false || now - heard > (if (r.blind) BLIND_END_MS else QUIET_END_MS)) {
                        // Unless you pressed Next, or changed rooms, while it was asking.
                        if (_run.value?.episode?.key == r.episode.key && r.room == hub.activeTvId.value && now >= sentAt + QUIET_ASK_MS) { end(); break }
                        continue
                    }
                }
                if (r.blind) { blindLook(r, now, listed); continue }
                hub.launches.launch.value?.stage?.let { if (it == Launches.Stage.TITLE_PAGE || it == Launches.Stage.AUTO_PLAY) pressNeeded = true }
                if (r.doing == Doing.STILL_THERE) continue

                val waiting = w.waiting
                val n = w.see(look(now), now, listed)
                if (waiting && !w.waiting) amend { it.copy(tookMs = now - it.at, startedAtMs = w.startedPositionMs, neededPress = pressNeeded) }
                // An app may pick an episode up where you once left it. Shuffle starts it over, where the TV can jump to a time.
                if (!w.waiting && !rewound) {
                    rewound = true
                    if ((w.startedPositionMs ?: 0) > 30_000 && hub.nowPlaying.value?.canSeek == true && !hub.isSmart) hub.seekTo(0)
                }
                val length = w.lengthMs ?: listed
                val done = w.lastPositionMs?.let { p -> length?.let { (p.toFloat() / it).coerceIn(0f, 1f) } }
                when (n.stage) {
                    Stage.OPENING -> Unit
                    Stage.PLAYING -> set(r.copy(doing = Doing.PLAYING, nextIn = null, progress = done))
                    Stage.ENDING -> set(r.copy(doing = Doing.ENDING, nextIn = (((n.leftMs ?: 0) + 999) / 1000).toInt(), progress = done))
                    Stage.MAYBE_OVER -> set(r.copy(doing = Doing.DUE, nextIn = null, progress = 1f))
                    Stage.SOMETHING_ELSE -> set(r.copy(doing = Doing.ASIDE, nextIn = null, progress = null))
                    Stage.OVER -> over(r, n.why!!)
                }
            }
        } finally { asking.cancel() }
    }

    private fun set(r: Run) = _run.update { cur -> if (cur != null && cur.episode.key == r.episode.key && cur.room == r.room) r else cur }

    private suspend fun over(r: Run, why: Why) {
        // Aside or asked already: only a press brings it back.
        if (r.doing == Doing.ASIDE || r.doing == Doing.DUE) return
        // Never turns a TV back on: if it's off, or won't say after going quiet, that's the end of it.
        val on = runCatching { hub.refreshActivePower() }.getOrNull()
        val asleep = !hub.isSmart && hub.appleTv.awake.value == false
        if (_run.value?.episode?.key != r.episode.key) return
        if (on == false || asleep) { end(); return }
        if (why == Why.STOPPED && on != true) { set(r.copy(doing = Doing.DUE, nextIn = null, progress = 1f)); return }
        if (autoInARow >= CHECK_AFTER) {
            runCatching { hub.pauseNow() }
            set(r.copy(doing = Doing.STILL_THERE, nextIn = null, progress = 1f))
            return
        }
        autoInARow++
        pick(r.showId)?.let { go(it, when (why) { Why.REACHED_END -> "end"; Why.APP_WENT_ON -> "app went on"; Why.STOPPED -> "stopped" }) }
    }

    /** A Google TV says nothing about playback: go by the listed running time, and only ever offer. */
    private fun blindLook(r: Run, now: Long, listed: Long?) {
        val gone = now - sentAt
        set(r.copy(
            doing = if (listed != null && gone > listed + BLIND_SLACK_MS) Doing.DUE else Doing.PLAYING,
            progress = listed?.let { (gone.toFloat() / it).coerceIn(0f, 1f) },
        ))
    }

    // ---------------------------------------------------------------- the record

    private fun load(): List<Jump> = runCatching { json.decodeFromString<List<Jump>>(hub.prefs.getStr(LOG)!!) }.getOrDefault(emptyList())
    private fun save(l: List<Jump>) { _jumps.value = l; hub.prefs.putStr(LOG, json.encodeToString(l)) }
    private fun note(j: Jump) = save((listOf(j) + _jumps.value).take(KEEP))
    private fun amend(change: (Jump) -> Jump) { val l = _jumps.value; if (l.isNotEmpty()) save(listOf(change(l[0])) + l.drop(1)) }

    private companion object {
        const val LOG = "shuffle_jumps"
        const val KEEP = 60
        /** Jumps in a row with nobody touching the remote before it pauses and asks. */
        const val CHECK_AFTER = 4
        /** Quiet this long: ask if the TV is off. And this long: nobody's shuffling any more. */
        const val QUIET_ASK_MS = 20_000L
        const val QUIET_END_MS = 30 * 60_000L
        const val BLIND_END_MS = 3 * 3600_000L
        const val AWAKE_MS = 3 * 3600_000L
        const val BLIND_SLACK_MS = 45_000L
        val json = Json { ignoreUnknownKeys = true }
    }
}
