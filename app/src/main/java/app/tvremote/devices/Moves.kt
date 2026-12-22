package app.tvremote.devices

import app.tvremote.core.search.AppMatch
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Moving what's playing to another room: the old room pauses (so the app saves your spot) and
 * turns off, the new room turns on, and the same episode or movie opens there through the usual
 * Play path. A new room with an Apple TV then also jumps to the exact second.
 *
 * What's on comes from Now Playing, and from what Play last sent in that room ([Launches.Recent]),
 * which is all a Roku or Google TV can tell. When neither names it, the move offers the few shows
 * and movies you watched last on that app (from My List) to pick from; with none, it opens the same app
 * so you can pick it from the app's own Continue Watching.
 */
class RoomMove(private val hub: DeviceHub) {

    /** What a move will do, worked out before anything is turned off. */
    data class Plan(
        val from: String,
        val to: String,
        /** What's on; null when nothing names it. */
        val title: String?,
        val ep: Pair<Int, Int>? = null,
        val series: Boolean? = null,
        /** What to send to the new room; null: open [serviceId]'s app (or just turn the room on). */
        val option: WatchOption? = null,
        val serviceId: String? = null,
        val positionMs: Long? = null,
        val playing: Boolean = false,
        /** Nothing names what's on: the likely ones from My List, newest first, to pick from before moving. */
        val choices: List<Choice> = emptyList(),
        val live: Boolean = false,
    ) {
        val guessed: Boolean get() = choices.isNotEmpty()

        /** This plan with [c] as what's on. */
        fun with(c: Choice) = copy(title = c.title, ep = c.ep, series = c.ep != null || c.series, option = c.option, choices = emptyList())

        /** Nothing picked: open the app (to pick it from its Continue Watching). */
        fun appOnly() = copy(title = null, ep = null, series = null, option = null, choices = emptyList())

        val serviceName: String? get() = option?.let { if (it.viaHulu) "Disney+" else it.serviceName }
            ?: serviceId?.let { Services.byApiId(it)?.displayName }

        /** "Andor · S1 E3", "Inside Out 2". */
        val label: String? get() = title?.let { t -> ep?.let { "$t · S${it.first} E${it.second}" } ?: t }
    }

    /** One likely title for a move whose TV doesn't say what's on. */
    data class Choice(val title: String, val ep: Pair<Int, Int>?, val series: Boolean, val option: WatchOption, val poster: String? = null) {
        /** "S1 E4" or "Movie". */
        val detail: String get() = ep?.let { "S${it.first} E${it.second}" } ?: if (series) "Show" else "Movie"
    }

    private val _busy = MutableStateFlow(false)
    /** A move is working out what's on or turning things off. */
    val busy: StateFlow<Boolean> = _busy

    /** Whether the old room turns off when you move (the switch in the room sheet). */
    var turnOff: Boolean
        get() = hub.prefs.moveTurnOff
        set(v) { hub.prefs.moveTurnOff = v }

    /** Rooms you can move to: the other rooms at the house you're at. */
    fun targets(): List<Pair<String, String>> {
        val from = hub.activeTvId.value
        val house = hub.hereHouse.value ?: hub.houseOf(from)
        return hub.allTvs().filter { it.first != from && hub.houseOf(it.first) == house }
    }

    /**
     * [plan] for a show carried out of any room. Only the active room is connected, so carrying
     * between two others first goes to the one it's leaving and waits for its answer; [seen] is
     * what was on when you picked it up, for a device that takes too long. Null when there's
     * nothing on there any more.
     */
    suspend fun prepare(from: String, to: String, seen: RoomGlance? = null): Plan? {
        if (from == hub.activeTvId.value) return plan(to)
        _busy.value = true
        try {
            withContext(Dispatchers.Main) { hub.switchTo(from) }
            val np = withTimeoutOrNull(7000) {
                var n: DeviceHub.NowPlaying? = null
                while (n == null && hub.activeTvId.value == from) {
                    n = runCatching { hub.playingNow() }.getOrNull()
                    // A Google TV only ever says which app is open.
                    if (n == null && hub.isGoogleTv && hub.googleTv.frontApp.value != null) break
                    if (n == null) delay(400)
                }
                // The remote's own copy follows within a moment; pausing goes by that one.
                if (n != null) withTimeoutOrNull(1500) { hub.nowPlaying.first { it != null && it.app == n.app } }
                n
            }
            if (hub.activeTvId.value != from) return null
            return plan(to, np ?: seen?.playing).takeIf { it.title != null || it.serviceId != null || it.guessed }
        } finally {
            _busy.value = false
        }
    }

    /** Works out what's on in the active room and how to play it in [to]. Turns nothing off. */
    suspend fun plan(to: String): Plan = plan(to, hub.nowPlaying.value ?: runCatching { hub.playingNow() }.getOrNull())

    private suspend fun plan(to: String, np: DeviceHub.NowPlaying?): Plan {
        val from = hub.activeTvId.value
        val named = np?.title?.takeIf { t -> t.isNotBlank() && !t.equals(np?.app, ignoreCase = true) && !t.equals("Playing", true) }
        // A Google TV has no Now Playing at all, but does say which app is open.
        val sid = AppMatch.serviceId(np?.app ?: hub.googleTv.frontApp.value.takeIf { hub.isGoogleTv })
        val recent = hub.launches.recent?.takeIf {
            it.room == from && it.option != null && System.currentTimeMillis() - it.at < 6 * 3600_000L &&
                (sid == null || AppMatch.serviceId(it.service) == sid || AppMatch.serviceId(it.option.serviceId) == sid || it.option.serviceId == sid)
        }
        val base = Plan(from, to, title = null, positionMs = np?.positionNow(), playing = np?.paused == false, serviceId = sid ?: recent?.option?.serviceId)
        // Live TV (a YouTube TV channel): there's no link to a channel, so YouTube TV opens.
        if (np?.live == true) return base.copy(title = named, live = true, option = youTubeTv(), serviceId = "youtubetv")
        val ep = np?.subtitle?.let(::parseEpisode)
        // What Play sent here, still on (Now Playing names the same thing, or names nothing).
        if (recent != null && (named == null || named.equals(recent.title, ignoreCase = true))) {
            val title = recent.title
            // The app moved on to the next episode by itself: send that one.
            if (ep != null && recent.ep != null && ep != recent.ep) {
                resolve(title, recent.option!!.serviceId, ep, series = true)?.let { return base.copy(title = title, ep = ep, series = true, option = it) }
            }
            return base.copy(title = title, ep = recent.ep, series = recent.series, option = recent.option)
        }
        if (named != null) {
            val opt = resolve(named, sid, ep, series = if (ep != null) true else null)
            return base.copy(title = named, ep = ep, series = if (ep != null) true else null, option = opt)
        }
        // Nothing names it (a Roku or Google TV started with its own remote): guess from My List.
        val appId = sid ?: return base
        return base.copy(choices = choices(appId))
    }

    /** What the last move did, kept for its Undo. */
    private class Done(val plan: Plan, val turnedOff: Boolean, val targetWasOff: Boolean, val opening: Job?)

    /** Runs [plan]: pause, turn off the old room, then play in the new one. Undo is offered for a few seconds. */
    fun run(plan: Plan, turnOff: Boolean = this.turnOff): Job = hub.scope.launch {
        if (hub.activeTvId.value != plan.from) return@launch
        _busy.value = true
        try {
            val fromName = hub.roomName(plan.from)
            // Read before anything changes: Undo turns the new room off again only if it was off.
            val targetWasOff = hub.glances.rooms.value[plan.to]?.on == false
            var position = plan.positionMs
            if (plan.playing) {
                hub.say("Pausing in $fromName…")
                runCatching { hub.pauseNow() }
                delay(1500)
                runCatching { hub.playingNow() }.getOrNull()?.positionNow()?.let { position = it }
            }
            if (turnOff) {
                hub.say("Turning off $fromName…")
                runCatching { hub.allOffNow() }.onFailure { hub.report(it) }
            }
            hub.glances.on(plan.to)
            withContext(Dispatchers.Main) { hub.switchTo(plan.to) }
            if (turnOff) hub.glances.off(plan.from)
            val (opening, note) = open(plan.copy(positionMs = position))
            val done = Done(plan.copy(positionMs = position), turnOff, targetWasOff, opening)
            hub.offer(DeviceHub.Offer(note ?: if (turnOff) "$fromName is off" else "Now in ${hub.roomName(plan.to)}", "Undo") { undo(done) })
        } finally {
            _busy.value = false
        }
    }

    /** Plays [plan] in its new room, which is active by now. What to tell you, if there's something left for you to do. */
    private suspend fun open(plan: Plan): Pair<Job?, String?> {
        val opt = plan.option
        val service = plan.serviceId?.let { Services.byApiId(it) }
        return when {
            opt != null -> {
                val job = hub.watch(opt, plan.title, plan.series, episode = plan.ep != null && opt.url.isNotBlank(), ep = plan.ep)
                if (plan.live) job to "YouTube TV is opening in ${hub.roomName(plan.to)}. Pick the channel there."
                else {
                    if (plan.positionMs != null && hub.hasAppleTv) jumpBack(plan, plan.positionMs)
                    job to null
                }
            }
            service != null -> {
                hub.launchService(service)
                null to "Pick it from ${service.displayName}'s Continue Watching"
            }
            else -> { hub.allOn(); null to null }
        }
    }

    /** Puts a move back: the show opens again where it was, and the room it went to goes off if it was off. */
    private fun undo(done: Done): Job = hub.scope.launch {
        val plan = done.plan
        // You've gone to another room since: this would take you away from it.
        if (hub.activeTvId.value != plan.to) return@launch
        _busy.value = true
        try {
            // Still turning on or opening there: stop that first, or it would carry on in the old room.
            done.opening?.cancel()
            hub.launches.dismiss()
            hub.say("Back to ${hub.roomName(plan.from)}…")
            if (done.targetWasOff) runCatching { hub.allOffNow() } else runCatching { hub.pauseNow() }
            hub.glances.on(plan.from)
            withContext(Dispatchers.Main) { hub.switchTo(plan.from) }
            if (done.targetWasOff) hub.glances.off(plan.to)
            // It was only paused there: play on. Turned off: open it again.
            if (done.turnedOff) open(plan.copy(from = plan.to, to = plan.from))
            else if (plan.playing) hub.playPause()
        } finally {
            _busy.value = false
        }
    }

    /**
     * The new room's Apple TV: once the same title plays, jump to where you left off if the app
     * started somewhere else. Apps that resume by themselves land within a few seconds of it.
     */
    private fun jumpBack(plan: Plan, positionMs: Long) {
        if (positionMs < 60_000) return
        val room = plan.to
        hub.scope.launch {
            withTimeoutOrNull(150_000) {
                while (true) {
                    delay(2000)
                    if (hub.activeTvId.value != room) return@withTimeoutOrNull
                    val np = runCatching { hub.playingNow() }.getOrNull() ?: continue
                    if (np.device != "Apple TV" || np.paused || !np.canSeek) continue
                    val t = np.title ?: continue
                    if (plan.title != null && !t.equals(plan.title, ignoreCase = true)) continue
                    val e = np.subtitle?.let(::parseEpisode)
                    if (plan.ep != null && e != null && e != plan.ep) return@withTimeoutOrNull
                    val now = np.positionNow() ?: continue
                    if (kotlin.math.abs(now - positionMs) > 30_000) {
                        runCatching { hub.airplay.seek(positionMs / 1000.0) }
                            .onSuccess { hub.say("Back at ${clock(positionMs)}") }
                    }
                    return@withTimeoutOrNull
                }
            }
        }
    }

    /** The link for [title] (that episode, if [ep]) on [serviceId]'s app, else on another of your apps. */
    private suspend fun resolve(title: String, serviceId: String?, ep: Pair<Int, Int>?, series: Boolean?): WatchOption? = runCatching {
        val lib = hub.library
        val saved = lib.items.value.firstOrNull { it.title.equals(title, ignoreCase = true) }
        val (id, imdb, isSeries) = if (saved != null) Triple(saved.id, saved.imdbId, saved.isSeries) else {
            val hit = hub.search(title).firstOrNull { it.show.title.equals(title, ignoreCase = true) } ?: return@runCatching null
            Triple(hit.show.id, hit.show.imdbId, hit.show.isSeries)
        }
        if (isSeries && ep != null) {
            val data = lib.episodes(id, imdb, title)
            val e = data.episodes.firstOrNull { it.season == ep.first && it.number == ep.second }
            e?.options?.let { pick(it, serviceId) }?.let { return@runCatching it }
        }
        val a = hub.availability(id, imdb) as? DeviceHub.Availability.Streaming ?: return@runCatching null
        pick(a.options, serviceId)
    }.getOrNull()

    /** Up to [max] shows and movies you watched last that are on [serviceId], each at the episode you're on. */
    private suspend fun choices(serviceId: String, max: Int = 3): List<Choice> {
        val lib = hub.library
        val out = mutableListOf<Choice>()
        for (t in guessOrder(lib.items.value).take(10)) {
            if (out.size >= max) break
            if (t.isSeries) {
                val data = runCatching { lib.episodes(t.id, t.imdbId, t.title, allowPaid = false) }.getOrNull() ?: continue
                val e = guessEpisode(lib.status(t, data)) ?: continue
                val opt = e.options.firstOrNull { sameService(it, serviceId) } ?: continue
                out += Choice(t.title, e.season to e.number, true, opt, t.poster)
            } else {
                val a = runCatching { hub.availability(t.id, t.imdbId) }.getOrNull() as? DeviceHub.Availability.Streaming ?: continue
                val opt = a.options.firstOrNull { sameService(it, serviceId) } ?: continue
                out += Choice(t.title, null, false, opt, t.poster)
            }
        }
        return out
    }

    companion object {
        private val EPISODE = Regex("""S(\d+)\s*E(\d+)""", RegexOption.IGNORE_CASE)

        /** "S1 E3 · Reckoning" → (1, 3). */
        fun parseEpisode(subtitle: String): Pair<Int, Int>? =
            EPISODE.find(subtitle)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }

        /** Whether [o] opens in [serviceId]'s app (Hulu titles open in Disney+). */
        fun sameService(o: WatchOption, serviceId: String): Boolean =
            o.serviceId == serviceId || (o.viaHulu && serviceId == "disney") || AppMatch.serviceId(o.serviceId) == serviceId

        /** [serviceId]'s own option first, else your first app that has it. */
        fun pick(options: List<WatchOption>, serviceId: String?): WatchOption? =
            serviceId?.let { s -> options.firstOrNull { sameService(it, s) && (it.included || it.recording) } }
                ?: options.firstOrNull { it.included && !it.recording }

        /**
         * Shows and movies alike, watched most recently first (then newest saved). A movie marked
         * watched only counts if you watched it in the last 2 days (you may be finishing it).
         */
        fun guessOrder(items: List<SavedTitle>, now: Long = System.currentTimeMillis()): List<SavedTitle> =
            items.filter { it.lastWatchedAt != null || it.watched.isNotEmpty() }
                .filter { it.isSeries || MOVIE_KEY !in it.watched || now - (it.lastWatchedAt ?: 0L) < 2 * 24 * 3600_000L }
                .sortedWith(compareByDescending<SavedTitle> { it.lastWatchedAt ?: 0L }.thenByDescending { it.addedAt })

        /**
         * The episode you're likely on: the next one after what you've watched, as Continue
         * watching shows it; with nothing new, the newest one out.
         */
        fun guessEpisode(st: SeriesStatus): EpisodeItem? = (st.nextUp ?: st.start ?: st.latest)?.takeIf { it.playable }

        fun clock(ms: Long): String {
            val s = ms / 1000
            val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
        }
    }

    private fun youTubeTv(): WatchOption =
        WatchOption("youtubetv", "YouTube TV", Services.byApiId("youtubetv"), "", "subscription", null, true)
}
