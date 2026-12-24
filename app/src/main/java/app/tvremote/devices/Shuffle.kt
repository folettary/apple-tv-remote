package app.tvremote.devices

import android.content.Context
import android.os.PowerManager
import app.tvremote.core.search.WatchOption
import app.tvremote.core.shuffle.Christmas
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Random episodes of a show, or of a mix of shows, one after another. When one ends the next comes on by itself where
 * the TV says what's playing (Apple TV, Roku, Fire TV); anywhere it can't be sure, [next] is one
 * press away. It never marks anything watched, never moves a show in My List, and never takes the
 * TV from something you put on yourself.
 * Every jump is written down ([jumps]), to see how well it works on each TV.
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
        /** You chose to keep what's on: waiting to be asked back. */
        KEPT,
        /** Several in a row never started: it stops trying and asks. */
        STUCK,
        /** Several in a row with nobody touching anything: paused until you say so. */
        STILL_THERE,
    }

    /** One show of a mix. */
    @Serializable
    data class MixShow(val id: String, val imdbId: String? = null, val title: String, val poster: String? = null)

    /**
     * Shows shuffled together. [checkAfter]: jumps with nobody touching anything before it asks if you're there; 0 never does.
     * [theme]: only episodes of this kind ([CHRISTMAS]); null for all of them. [from]: the mix whose cartoons this one follows.
     */
    @Serializable
    data class Mix(
        val id: String, val name: String, val shows: List<MixShow>, val checkAfter: Int = CHECK_AFTER,
        val theme: String? = null, val from: String? = null,
    )

    /** An episode and the show it's from. [part]: 2 when it carries on the story that's on. */
    data class Pick(val show: MixShow, val episode: EpisodeItem, val part: Int? = null)

    data class Run(
        val mix: Mix,
        /** The show that's on. */
        val show: MixShow,
        /** The room it plays in. It waits while another room is active. */
        val room: String,
        val doing: Doing, val episode: EpisodeItem, val service: String,
        val nextIn: Int? = null,
        /** How much of the episode has played, 0 to 1, when the TV (or its listing) says. */
        val progress: Float? = null,
        /** This TV doesn't report playback, so you press for the next one. */
        val blind: Boolean = false,
        /** What comes on when this one ends, once that's near. */
        val next: Pick? = null,
        /** A few others from the mix, flipped past on the way to this one. */
        val flipped: List<Pick> = emptyList(),
        /** How many episodes have come on: a new number is a new deal. */
        val deal: Int = 0,
        /** The app went on by itself while this phone was away, so [episode] isn't what's on. */
        val adopted: Boolean = false,
        /** When the TV turns off if nobody says they're still there. */
        val offAt: Long? = null,
    ) {
        val title: String get() = show.title
    }

    /** One jump from an episode to the next, for finding out how well this works on each TV. */
    @Serializable
    data class Jump(
        val at: Long, val room: String, val device: String, val from: String?, val to: String,
        val fromApp: String?, val toApp: String,
        /** Why it jumped: "start", "end", "app went on", "stopped", "didn't start" or "pressed". */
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
        /** The shows, when they're not the same one. */
        val fromShow: String? = null, val toShow: String? = null,
    )

    private val _run = MutableStateFlow<Run?>(null)
    val run: StateFlow<Run?> = _run
    private val _jumps = MutableStateFlow(load())
    /** The latest jumps, newest first. */
    val jumps: StateFlow<List<Jump>> = _jumps
    private val _mixes = MutableStateFlow(runCatching { json.decodeFromString<List<Mix>>(hub.prefs.getStr(MIXES)!!) }.getOrDefault(emptyList()))
    /** Your saved mixes, the one shuffled last first. */
    val mixes: StateFlow<List<Mix>> = _mixes
    private val _finding = MutableStateFlow<String?>(null)
    /** The mix whose episodes are being looked up, before the first one goes to the TV. */
    val finding: StateFlow<String?> = _finding

    private var loop: Job? = null
    private var watch: EpisodeWatch? = null
    private var sentAt = 0L
    private var pools: Map<String, List<EpisodeItem>> = emptyMap()
    private var misses = 0
    @Volatile private var touchedAt = 0L
    private var starting: Job? = null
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
    internal fun isShuffling(title: String): Boolean = _run.value?.mix?.shows?.any { it.title.equals(title, ignoreCase = true) } == true

    /** The way to play [ep] straight from a link on this room's TV, on an app you have; null when there's none. */
    internal fun wayToPlay(ep: EpisodeItem): WatchOption? = ep.options.firstOrNull { o ->
        o.included && o.serviceId != "youtubetv" && o.url.isNotBlank() && (hub.isSmart || when (routeFor(o)) {
            Route.DIRECT -> true
            // The Apple TV app's own page for it (Paramount+, Peacock). A Hulu link becomes a Disney+ one on the way.
            Route.APPLE_TV_APP -> o.viaHulu || o.appleTvUrl != null
            Route.SEARCH -> false
        })
    }

    private fun playable(eps: List<EpisodeItem>) = eps.asSequence().filter { it.season > 0 && it.aired && wayToPlay(it) != null }

    /** Whether [eps] has enough to shuffle in this room. */
    fun canShuffle(eps: List<EpisodeItem>): Boolean = playable(eps).take(2).count() == 2

    /** How many episodes of [show] can come on in this room, of those that fit [theme]. */
    suspend fun count(show: MixShow, theme: String? = null): Int = episodesOf(show, theme).size

    private suspend fun episodesOf(show: MixShow, theme: String?): List<EpisodeItem> =
        playable(hub.library.episodes(show.id, show.imdbId, show.title).episodes)
            .filter { theme != CHRISTMAS || Christmas.isIt(show.title, it.title, it.summary, it.tvDate ?: it.airDate) }.distinctBy { it.key }.sortedWith(compareBy({ it.season }, { it.number })).toList()

    // ---------------------------------------------------------------- saved mixes

    /** Saves a new mix, or your changes to one. One that's on takes them from the next episode. */
    fun save(mix: Mix) {
        val l = _mixes.value
        val was = l.firstOrNull { it.id == mix.id }
        keepMixes(if (l.any { it.id == mix.id }) l.map { if (it.id == mix.id) mix else it } else listOf(mix) + l)
        if (_run.value?.mix?.id == mix.id) adopt(mix)
        if (was != null && l.any { it.from == mix.id }) hub.act { passOn(was, mix) }
    }

    /** Shows you add to a mix, or take out, change the Christmas one made from it too. */
    private suspend fun passOn(was: Mix, now: Mix) {
        val gone = was.shows.map { it.id }.toSet() - now.shows.map { it.id }.toSet()
        val new = now.shows.filter { s -> was.shows.none { it.id == s.id } && hub.isCartoon(s.id, s.imdbId) == true }
        val theirs = _mixes.value.firstOrNull { it.from == now.id } ?: return
        val shows = (theirs.shows.filterNot { it.id in gone } + new).distinctBy { it.id }
        if (shows.isNotEmpty() && shows != theirs.shows) save(theirs.copy(shows = shows))
    }

    /**
     * Makes a mix of the Christmas episodes of the cartoons in your latest mix, once: deleted, it
     * stays deleted. Waits for another time when a show can't be looked up now.
     */
    suspend fun makeChristmasMix() = making.withLock {
        if (hub.prefs.getStr(CHRISTMAS_MADE) != null) return@withLock
        val from = _mixes.value.firstOrNull { it.theme == null } ?: return@withLock
        val cartoons = from.shows.filter { s -> hub.isCartoon(s.id, s.imdbId) ?: return@withLock }
        // You may have changed it, or deleted it, in the meantime.
        if (cartoons.isEmpty() || _mixes.value.none { it == from }) return@withLock
        hub.prefs.putStr(CHRISTMAS_MADE, "yes")
        save(Mix("mix:christmas", "Christmas cartoons", cartoons, from.checkAfter, CHRISTMAS, from.id))
    }
    private val making = Mutex()

    /** The shuffle that's on goes on with [mix], from the next episode. */
    fun adopt(mix: Mix) {
        val ids = mix.shows.map { it.id }.toSet()
        val retold = _run.value?.mix?.theme != mix.theme
        _run.update { r -> r?.copy(mix = mix, next = r.next?.takeIf { it.show.id in ids && !retold }) }
        hub.act {
            for (show in mix.shows) {
                val eps = if (pools.containsKey(show.id) && !retold) null else runCatching { episodesOf(show, mix.theme) }.getOrDefault(emptyList())
                withContext(lane) { if (eps != null && _run.value?.mix?.let { it.id == mix.id && it.theme == mix.theme } == true) pools = pools + (show.id to eps) }
            }
        }
    }

    fun delete(id: String) = keepMixes(_mixes.value.filterNot { it.id == id })

    private fun keepMixes(l: List<Mix>) { _mixes.value = l; hub.prefs.putStr(MIXES, json.encodeToString(l)) }

    // ---------------------------------------------------------------- starting and moving on

    /** Starts shuffling one show in the active room. */
    fun start(showId: String, imdbId: String?, title: String, poster: String? = null) =
        start(MixShow(showId, imdbId, title, poster).let { Mix("show:$showId", title, listOf(it)) })

    /** Starts shuffling [mix] in the active room. */
    fun start(mix: Mix) {
        starting?.cancel()
        _finding.value = mix.id
        starting = hub.scope.launch {
            try {
                val room = hub.activeTvId.value
                val found = java.util.concurrent.ConcurrentHashMap<String, List<EpisodeItem>>()
                // Every show gets a moment to answer; a slow one joins in when it does.
                val asks = mix.shows.map { show -> hub.scope.launch { runCatching { found[show.id] = episodesOf(show, mix.theme) } } }
                withTimeoutOrNull(FIND_MS) { asks.forEach { it.join() } }
                while (found.values.none { it.isNotEmpty() } && asks.any { it.isActive }) delay(100)
                if (hub.activeTvId.value != room) return@launch
                if (found.values.sumOf { it.size } < 2) {
                    hub.say(
                        if (mix.theme == CHRISTMAS) "No Christmas episodes to shuffle in ${mix.name} on ${hub.activeName}."
                        else if (mix.shows.size > 1) "None of ${mix.name} can be shuffled on ${hub.activeName}: their apps don't open single episodes there."
                        else "${mix.name} can't be shuffled on ${hub.activeName}: its app doesn't open single episodes there.",
                    )
                    return@launch
                }
                withContext(lane) {
                    end()
                    pools = found.toMap()
                    val first = pick(mix, null) ?: return@withContext
                    autoInARow = 0; misses = 0
                    _run.value = Run(mix, first.show, room, Doing.OPENING, first.episode, "", blind = hub.isGoogleTv)
                    go(first, "start", follow = true)
                }
                if (_mixes.value.any { it.id == mix.id }) keepMixes(_mixes.value.sortedByDescending { it.id == mix.id })
                asks.forEach { it.join() }
                withContext(lane) { if (_run.value?.mix?.id == mix.id) pools = pools + found }
            } finally { _finding.compareAndSet(mix.id, null) }
        }
    }

    /** The next random one, now. */
    fun next() = onLane { r ->
        // A second tap of the same press.
        if (System.currentTimeMillis() - sentAt < 1200) return@onLane
        autoInARow = 0; misses = 0
        (r.next ?: pick(r.mix, r))?.let { go(it, "pressed") }
    }

    /** Not that one: a different episode is up next. */
    fun another() = onLane { r ->
        val old = r.next ?: return@onLane
        val new = (1..6).firstNotNullOfOrNull { pick(r.mix, r, parts = false)?.takeIf { p -> p.show.id != old.show.id || p.episode.key != old.episode.key } }
        _run.update { it?.copy(next = new ?: old) }
    }

    /** What's on stays on, and the app goes on in order, until you ask for the shuffle back. */
    fun keep() = onLane { r -> set(r.copy(doing = Doing.KEPT, next = null, nextIn = null, offAt = null)) }

    /** "Still watching?" answered with no. */
    fun turnOff() { end(); hub.allOff() }

    private fun onLane(work: suspend (Run) -> Unit) { touchedAt = System.currentTimeMillis(); hub.act { withContext(lane) { here?.let { work(it) } } } }

    /** Stops shuffling. What's on plays on. */
    fun end() {
        loop?.cancel(); loop = null; watch = null
        _run.value = null
        runCatching { awake?.release() }
    }

    /** Play from anywhere else in the app: you've moved on. */
    internal fun onPlay() { if (!ours) { starting?.cancel(); end() } }

    /** Any key or button on the remote: somebody's there. */
    internal fun touched() {
        autoInARow = 0; touchedAt = System.currentTimeMillis()
        // Somebody's up and using the remote: no turning the TV off on them.
        _run.update { r -> if (r?.offAt != null) r.copy(offAt = null) else r }
    }

    /** What came on lately of a show, or of a whole mix. */
    private fun recentOf(id: String) = hub.prefs.getStr("shuffled_$id")?.split(',').orEmpty()
    private fun remember(id: String, key: String) = hub.prefs.putStr("shuffled_$id", (recentOf(id) - key + key).takeLast(ShufflePick.NO_REPEAT + 1).joinToString(","))

    /** What comes after [now]: its next part, or a random episode of a random show of [mix]. */
    private fun pick(mix: Mix, now: Run?, parts: Boolean = true): Pick? {
        fun eps(id: String) = pools[id].orEmpty()
        fun named(id: String) = eps(id).map { ShufflePick.Ep(it.key, it.title) }
        if (parts && now != null && !now.adopted) ShufflePick.nextPart(named(now.show.id), now.episode.key)?.let { p ->
            return Pick(now.show, eps(now.show.id).first { it.key == p.key }, ShufflePick.part(p.title))
        }
        // A few episodes a show: any of them alike, or a show with only one would keep bringing it back.
        if (mix.theme != null) {
            val all = mix.shows.flatMap { s -> eps(s.id).map { Triple("${s.id}|${it.key}", s, it) } }
            val ep = ShufflePick.next(all.map { ShufflePick.Ep(it.first, it.third.title) }, recentOf(mix.id), parts = false) ?: return null
            return all.first { it.first == ep.key }.let { Pick(it.second, it.third) }
        }
        val id = ShufflePick.show(mix.shows.map { it.id }.filter { eps(it).isNotEmpty() }, now?.show?.id) ?: return null
        val ep = ShufflePick.next(named(id), recentOf(id), parts = false) ?: return null
        return Pick(mix.shows.first { it.id == id }, eps(id).first { it.key == ep.key })
    }

    private fun played(mix: Mix, p: Pick) {
        remember(p.show.id, p.episode.key)
        if (mix.theme != null) remember(mix.id, "${p.show.id}|${p.episode.key}")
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

    private fun go(to: Pick, why: String, follow: Boolean = false) {
        val r = _run.value ?: return
        val ep = to.episode
        val option = wayToPlay(ep) ?: return
        val old = r.episode.takeIf { why != "start" && !r.adopted }
        played(r.mix, to)
        val w = watch
        val now = System.currentTimeMillis()
        // Asked again before the last one got going: what was on before that is still the old one.
        val before = if (w != null && w.waiting) lastBefore else look(now)
        lastBefore = before
        val listed = old?.let { hub.runtimeFor(r.show.id, r.show.imdbId, it.season, it.number) }
        val mixed = r.mix.shows.size > 1
        note(Jump(
            now, hub.activeName, hub.launchDeviceKey().substringBefore(':'), old?.code, ep.code, before?.app, if (option.viaHulu) "Disney+" else option.serviceName, why,
            positionMs = w?.lastPositionMs, lengthMs = w?.lengthMs ?: listed, listed = w?.lengthMs == null && listed != null,
            longestGapMs = longestGap.takeIf { old != null && it > 0 }, blind = r.blind,
            fromShow = r.title.takeIf { mixed && old != null }, toShow = to.show.title.takeIf { mixed },
        ))
        sentAt = now; longestGap = 0
        watch = EpisodeWatch(now, before)
        // Ended in the meantime: it stays ended.
        val flipped = (1..12).mapNotNull { pick(r.mix, null) }.filter { it.episode.key != ep.key }.distinctBy { it.show.id + it.episode.key }.take(3)
        _run.update { it?.copy(show = to.show, doing = Doing.OPENING, episode = ep, next = null, flipped = flipped, deal = it.deal + 1, adopted = false, offAt = null, service = if (option.viaHulu) "Disney+" else option.serviceName, nextIn = null, progress = null) }
        if (_run.value == null) return
        ours = true
        try { hub.watch(option, to.show.title, series = true, episode = true, ep = ep.season to ep.number, showId = to.show.id, quiet = !follow) } finally { ours = false }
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
                var w = watch ?: continue
                if (forJump != sentAt) { forJump = sentAt; heard = now; askedPower = now; pressNeeded = false; rewound = false }
                val listed = hub.runtimeFor(r.show.id, r.show.imdbId, r.episode.season, r.episode.number)
                // Nothing on for a while: turned off means it's over, and so does silence that goes on and on.
                val np = hub.nowPlaying.value
                if (np != null) {
                    if (now - heard > AWAY_MS && r.doing == Doing.PLAYING && !r.blind) back(r, w, np, now, now - heard)?.let { watch = it; w = it; rewound = true }
                    heard = now; askedPower = now
                }
                if (now - askedPower > QUIET_ASK_MS) {
                    askedPower = now
                    if (runCatching { hub.refreshActivePower() }.getOrNull() == false || now - heard > (if (r.blind) BLIND_END_MS else QUIET_END_MS)) {
                        // Unless you pressed Next, or changed rooms, while it was asking.
                        if (_run.value?.deal == r.deal && r.room == hub.activeTvId.value && now >= sentAt + QUIET_ASK_MS) { end(); break }
                        continue
                    }
                }
                if (r.blind) { if (r.doing != Doing.KEPT) blindLook(r, now, listed); continue }
                hub.launches.launch.value?.stage?.let { if (it == Launches.Stage.TITLE_PAGE || it == Launches.Stage.AUTO_PLAY) pressNeeded = true }
                if (r.doing == Doing.STILL_THERE) { stillThere(r, now, np); continue }
                if (r.doing == Doing.KEPT) continue

                val waiting = w.waiting
                val n = w.see(look(now), now, listed)
                if (!w.waiting) misses = 0
                else if (missed(r, now)) continue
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
                    Stage.ENDING -> set(r.copy(doing = Doing.ENDING, next = r.next ?: pick(r.mix, r), nextIn = (((n.leftMs ?: 0) + 999) / 1000).toInt(), progress = done))
                    Stage.MAYBE_OVER -> set(r.copy(doing = Doing.DUE, nextIn = null, progress = 1f))
                    Stage.SOMETHING_ELSE -> set(r.copy(doing = Doing.ASIDE, nextIn = null, progress = null))
                    // As it is now: you may have asked for another one, or kept this one, a moment ago.
                    Stage.OVER -> _run.value?.takeIf { it.deal == r.deal && it.doing != Doing.KEPT }?.let { over(it, n.why!!) }
                }
            }
        } finally { asking.cancel() }
    }

    /** [r] with something new to say, unless it has been dealt over, moved or answered since. */
    private fun set(r: Run) = _run.update { cur ->
        if (cur == null || cur.deal != r.deal || cur.room != r.room || cur.doing == Doing.KEPT) cur
        // The mix, and what's next, can be changed from the phone at any time.
        else r.copy(mix = cur.mix, next = if (r.next != null && cur.next != null) cur.next else r.next)
    }

    /** Nothing came on after a good while, and nobody's choosing a profile: another one, three times at most. */
    private fun missed(r: Run, now: Long): Boolean {
        if (r.doing != Doing.OPENING) return false
        val helped = touchedAt > sentAt + 2_000
        if (now - sentAt < (if (helped) MISS_HELPED_MS else MISS_MS)) return false
        misses++
        if (helped || misses >= MISSES) { set(r.copy(doing = Doing.STUCK, nextIn = null, progress = null)); return false }
        val to = pick(r.mix, r, parts = false) ?: return false
        go(to, "didn't start")
        return true
    }

    /**
     * The TV answers again after a while (this phone was away): the same episode further on, or
     * one the app went on to by itself, which then plays to its end. Null: nothing to change.
     */
    private fun back(r: Run, w: EpisodeWatch?, np: DeviceHub.NowPlaying, now: Long, gone: Long): EpisodeWatch? {
        val last = w?.lastPositionMs ?: return null
        val at = np.positionNow(now) ?: return null
        if (at >= last && at <= last + gone + 15_000) return null
        if (np.app != null && r.service.isNotBlank() && !np.app.equals(w.appName ?: r.service, ignoreCase = true)) return null
        // An Apple TV or Fire TV may name another show altogether.
        if (np.title != null && np.title != np.app && !np.title.startsWith(r.title, ignoreCase = true)) return null
        _run.update { if (it?.deal == r.deal) it.copy(adopted = true) else it }
        return EpisodeWatch(now)
    }

    /** Paused and nobody has answered: playing again is an answer, ten minutes of nothing turns the TV off. */
    private fun stillThere(r: Run, now: Long, np: DeviceHub.NowPlaying?) {
        if (np != null && !np.paused && now - askedAt > 10_000) { _run.update { if (it?.deal == r.deal) it.copy(doing = Doing.KEPT, offAt = null) else it }; return }
        if (r.offAt != null && now >= r.offAt && (np == null || np.paused)) turnOff()
    }
    private var askedAt = 0L


    private suspend fun over(r: Run, why: Why) {
        // Aside or asked already: only a press brings it back.
        if (r.doing == Doing.ASIDE || r.doing == Doing.DUE) return
        // Never turns a TV back on: if it's off, or won't say after going quiet, that's the end of it.
        val on = runCatching { hub.refreshActivePower() }.getOrNull()
        val asleep = !hub.isSmart && hub.appleTv.awake.value == false
        if (_run.value?.deal != r.deal || _run.value?.doing == Doing.KEPT) return
        if (on == false || asleep) { end(); return }
        if (why == Why.STOPPED && on != true) { set(r.copy(doing = Doing.DUE, nextIn = null, progress = 1f)); return }
        if (r.mix.checkAfter > 0 && autoInARow >= r.mix.checkAfter) {
            runCatching { hub.pauseNow() }
            askedAt = System.currentTimeMillis()
            set(r.copy(doing = Doing.STILL_THERE, next = null, nextIn = null, progress = 1f, offAt = askedAt + OFF_MS))
            return
        }
        autoInARow++
        (_run.value?.next ?: pick(r.mix, r))?.let { go(it, when (why) { Why.REACHED_END -> "end"; Why.APP_WENT_ON -> "app went on"; Why.STOPPED -> "stopped" }) }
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

    companion object {
        /** [Mix.theme]: only Christmas episodes. */
        const val CHRISTMAS = "christmas"
        private const val CHRISTMAS_MADE = "shuffle_christmas_made"
        private const val MIXES = "shuffle_mixes"
        private const val FIND_MS = 4_000L
        /** Not playing this long after the link went: it isn't going to. Longer when somebody is choosing a profile. */
        private const val MISS_MS = 60_000L
        private const val MISS_HELPED_MS = 150_000L
        private const val MISSES = 3
        /** No answer from the TV this long: this phone was away. */
        private const val AWAY_MS = 60_000L
        /** Nobody answers "Still watching?" this long: the TV goes off. */
        private const val OFF_MS = 10 * 60_000L
        private const val LOG = "shuffle_jumps"
        private const val KEEP = 60
        /** Jumps in a row with nobody touching the remote before it pauses and asks. */
        const val CHECK_AFTER = 4
        /** Quiet this long: ask if the TV is off. And this long: nobody's shuffling any more. */
        private const val QUIET_ASK_MS = 20_000L
        private const val QUIET_END_MS = 30 * 60_000L
        private const val BLIND_END_MS = 3 * 3600_000L
        private const val AWAKE_MS = 3 * 3600_000L
        private const val BLIND_SLACK_MS = 45_000L
        private val json = Json { ignoreUnknownKeys = true }
    }
}
