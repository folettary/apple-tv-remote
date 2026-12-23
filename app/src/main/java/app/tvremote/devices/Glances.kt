package app.tvremote.devices

import app.tvremote.core.adb.AdbConnection
import app.tvremote.core.firetv.FireTv
import app.tvremote.core.googletv.GoogleTvLinks
import app.tvremote.core.googletv.GoogleTvRemote
import app.tvremote.core.roku.RokuClient
import app.tvremote.data.LIVING_ROOM
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** What one look at a room says: whether its TV is on, and what's on it. */
data class RoomGlance(
    /** True or false once the TV has said; null when it can't tell (a Roku stick that isn't playing). */
    val on: Boolean? = null,
    /** False when nothing in the room answered. */
    val reachable: Boolean = true,
    /** What's playing or paused; its title is only known where the device says it, or Play sent it. */
    val playing: DeviceHub.NowPlaying? = null,
    /** The app in front when nothing says what's playing in it. */
    val app: String? = null,
    val at: Long = System.currentTimeMillis(),
) {
    /** There's something on this TV to see (and to carry to another room: music stays on its speaker). */
    val hasSomething: Boolean get() = on != false && (playing != null || app != null) && !music

    /** What's on is music on the room's Sonos, with the TV off or saying nothing. */
    val music: Boolean get() = playing?.isMusic == true

    /** With [m] on the room's Sonos (or no longer): it's what's on unless the TV has something of its own. */
    internal fun with(m: DeviceHub.NowPlaying?): RoomGlance = when {
        hasSomething -> this
        m != null -> copy(playing = m, reachable = true)
        music -> copy(playing = null)
        else -> this
    }
}

/**
 * What's on in the rooms you're not in. Only the active room stays connected, so the others are
 * asked once when the house opens (and for the round button's room when the app opens), one short
 * look each: nothing here presses a key, wakes a device or stays connected. How often a room may
 * be asked depends on what's in it: a Fire TV stick opens a shell for it and an Apple TV a whole
 * session, so those are left alone for a while after each look.
 */
class Glances(private val hub: DeviceHub) {
    private val _rooms = MutableStateFlow<Map<String, RoomGlance>>(emptyMap())
    /** The last look at each room, by room id. The active room's own state is live, not in here. */
    val rooms: StateFlow<Map<String, RoomGlance>> = _rooms

    private val askedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Rooms just turned off from here: a TV still winding down must not light up again. */
    private val offAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Tests put rooms here themselves. */
    @Volatile private var pretending = false

    internal fun pretend(rooms: Map<String, RoomGlance>) { pretending = true; _rooms.value = rooms }

    private fun put(room: String, g: RoomGlance) = _rooms.update { it + (room to g.with(musicIn(room))) }

    /** The music last heard on [room]'s Sonos, if any. */
    private fun musicIn(room: String) = hub.links(room).sonos.music.value?.asPlaying()

    private val listenedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Asks the Sonos in each of [ids] what it's playing: one quick question, so more often than the TVs. */
    private fun listen(ids: Collection<String>) {
        val now = System.currentTimeMillis()
        for (id in ids) {
            if (id == hub.activeTvId.value || hub.prefs.devices(id).sonosIp == null || now - (listenedAt[id] ?: 0L) < 5_000L) continue
            listenedAt[id] = now
            hub.scope.launch {
                runCatching { hub.links(id).sonos.lookForMusic() }
                if (id == hub.activeTvId.value) return@launch
                val m = musicIn(id)
                _rooms.update { all ->
                    val g = all[id] ?: if (m != null) RoomGlance() else return@update all
                    all + (id to g.with(m))
                }
            }
        }
    }

    /** You left [room]: what it showed is what's on there, until the next look. */
    internal fun leave(room: String, playing: DeviceHub.NowPlaying?, on: Boolean?) {
        if (pretending) return
        val off = on == false || turnedOff(room)
        val app = if (off) null else hub.smart?.takeIf { hub.isSmart }?.frontApp?.value
        put(room, if (off) RoomGlance(on = false) else RoomGlance(on = on, playing = playing, app = app))
    }

    /** [room] was just turned off (a move): dark at once. */
    internal fun off(room: String) { offAt[room] = System.currentTimeMillis(); put(room, RoomGlance(on = false)) }

    /** [room] is being turned on again (Undo), so what it says counts again. */
    internal fun on(room: String) { offAt.remove(room) }

    private fun turnedOff(room: String) = System.currentTimeMillis() - (offAt[room] ?: 0L) < 20_000L

    /** Asks [ids] (never the active room, or one asked too lately) what's on. Returns at once. */
    fun look(ids: Collection<String>) {
        if (pretending) return
        listen(ids)
        val now = System.currentTimeMillis()
        for (id in ids) {
            if (id == hub.activeTvId.value || hub.devicesIn(id).isEmpty() || now - (askedAt[id] ?: 0L) < restMs(id)) continue
            askedAt[id] = now
            hub.scope.launch {
                val g = runCatching { withTimeout(9000) { ask(id) } }.getOrNull()
                // You went there meanwhile, or turned it off: this answer is old news.
                if (id == hub.activeTvId.value) return@launch
                put(id, when {
                    turnedOff(id) -> RoomGlance(on = false)
                    g == null -> RoomGlance(reachable = false)
                    else -> g
                })
            }
        }
    }

    private fun entry(id: String) = if (id == LIVING_ROOM) null else hub.prefs.extraTvs.firstOrNull { it.id == id }

    /** How long a room is left alone after a look. */
    private fun restMs(id: String): Long {
        val kind = entry(id)?.kind
        return when {
            hub.prefs.devices(id).atvCredentials != null || kind == "firetv" -> 60_000L
            kind == "googletv" -> 30_000L
            else -> 8_000L
        }
    }

    /** One look at a room: throws or returns null when it can't be reached. */
    private suspend fun ask(id: String): RoomGlance? = withContext(Dispatchers.IO) {
        val e = entry(id)
        val dp = hub.prefs.devices(id)
        // The room's player is its Apple TV when it has one; a smart TV beside it says only whether it's on.
        if (dp.atvCredentials != null) return@withContext askAppleTv(id, e)
        val panelOff = panelOn(dp) == false
        val g = when (e?.kind) {
            "roku" -> askRoku(id, e)
            "firetv" -> askFireTv(id, e)
            "googletv" -> GoogleTvRemote(e.ip, hub.prefs.googleTvIdentity).use {
                it.connect(3500)
                // It says which app is in front, never what's in it.
                RoomGlance(on = it.isOn, app = it.currentApp?.takeIf { _ -> it.isOn == true }?.let { p -> GoogleTvLinks.packages[p] ?: p })
            }
            else -> if (dp.tvIp != null) RoomGlance(on = hub.links(id).tv.refreshPower()) else null
        }
        // A stick stays awake behind a TV that's off: the Vizio or LG itself knows.
        if (panelOff && g != null) RoomGlance(on = false) else g
    }

    private suspend fun askRoku(id: String, e: app.tvremote.data.TvEntry): RoomGlance {
        val c = RokuClient(e.ip)
        val stick = e.isTv == false
        if (!stick && !c.deviceInfo().isOn) return RoomGlance(on = false)
        val p = c.mediaPlayer()
        if (p.playing || (p.paused && !stick)) return RoomGlance(on = true, playing = rokuPlaying(hub, id, p))
        // A stick always says it's on (and keeps saying paused behind a TV that's off): only playback proves it.
        if (stick) return RoomGlance(on = null)
        return RoomGlance(on = true, app = runCatching { c.activeApp() }.getOrNull()?.name?.takeUnless { it.equals("Roku", true) || it.equals("Home", true) })
    }

    private suspend fun askFireTv(id: String, e: app.tvremote.data.TvEntry): RoomGlance = AdbConnection(e.ip, hub.prefs.adbKey).use {
        it.connect(3500)
        val st = FireTv.parseState(it.shell(FireTv.STATE_COMMAND, 3000))
        if (st.awake == false) return@use RoomGlance(on = false)
        val p = if (st.dreaming) null else FireTv.parsePlaying(it.shell(FireTv.PLAYING_COMMAND, 4000), st.app)
        RoomGlance(on = st.awake, playing = p?.let { x -> hub.fireTvNowPlaying(x, id) }, app = st.app?.takeUnless { st.dreaming }?.let { a -> FireTv.appName(a) })
    }

    private suspend fun askAppleTv(id: String, e: app.tvremote.data.TvEntry?): RoomGlance {
        val links = hub.links(id)
        val on = when {
            e?.kind == "roku" -> RokuClient(e.ip).deviceInfo().isOn
            e?.kind == "googletv" -> GoogleTvRemote(e.ip, hub.prefs.googleTvIdentity).use { it.connect(3500); it.isOn }
            links.dp.tvIp != null -> links.tv.refreshPower()
            else -> null
        }
        if (on == false) return RoomGlance(on = false)
        // On, but showing something else (the cable box): the Apple TV's paused show isn't what's on.
        val input = hub.roomInput.value[id]
        if (on != null && input != null && input != links.dp.appleTvInput) return RoomGlance(on = on)
        val a = links.airplay.peek() ?: return RoomGlance(on = on)
        // A show left paused stays the Apple TV's answer long after it matters.
        if (!a.playing && System.currentTimeMillis() - a.elapsedAtMs > STALE_PAUSE_MS) return RoomGlance(on = on)
        if (a.title == null && a.app == null) return RoomGlance(on = on)
        val n = hub.atvNames(a, id)
        val np = DeviceHub.NowPlaying(
            device = "Apple TV", paused = !a.playing, app = a.app,
            positionMs = a.elapsedS?.let { (it * 1000).toLong() }, durationMs = a.durationS?.let { (it * 1000).toLong() }, positionAtMs = a.elapsedAtMs,
            title = n.title, subtitle = n.subtitle, artwork = a.artwork, artworkUrl = n.artworkUrl,
            canSeek = a.durationS != null, wideArtUrl = n.wideArtUrl, contentArt = a.artwork != null || a.artworkUrl != null,
        )
        return RoomGlance(on = true, playing = hub.savedName(id)?.let { keepSavedName(np, it) } ?: np)
    }

    /** Whether the Vizio or LG beside a stick is on; null without one, or when it doesn't say. */
    private suspend fun panelOn(dp: app.tvremote.data.DevicePrefs): Boolean? = when {
        dp.vizioToken != null -> VizioLink({ dp }, hub.discovery) { hub.prefs.identity.deviceId }.let { it.refreshPower(); it.isOn.value }
        dp.lgKey != null -> LgLink({ dp }, hub.discovery, hub.scope).let { l -> try { l.refreshPower(); l.isOn.value } finally { l.reset() } }
        else -> null
    }

    companion object {
        /** A Roku's answer for [room]: it names only the app, so the title is what Play last sent there. */
        internal fun rokuPlaying(hub: DeviceHub, room: String, p: app.tvremote.core.roku.RokuPlayer): DeviceHub.NowPlaying {
            val sent = hub.rokuRecent(p.app, p.appId, room)
            val np = DeviceHub.NowPlaying(
                hub.roomName(room), p.paused, p.app, p.positionMs, p.durationMs, title = sent?.title ?: p.app,
                artworkUrl = sent?.let { it.poster ?: hub.posterForPlaying(it.title) }, wideArtUrl = sent?.let { hub.wideArtFor(it.title) },
            )
            return hub.savedName(room)?.let { keepSavedName(np, it) } ?: np
        }
    }
}
