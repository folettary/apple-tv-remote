package app.tvremote.devices

import app.tvremote.core.net.HomeSockets
import app.tvremote.core.lg.LgClient
import app.tvremote.core.search.EpisodeAt
import app.tvremote.core.search.Holiday
import app.tvremote.core.search.HolidayTitles
import app.tvremote.core.search.Person as CastPerson
import app.tvremote.core.search.oneEachApp
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import app.tvremote.core.atv.AtvButton
import app.tvremote.core.atv.AtvMediaCommand
import app.tvremote.core.atv.SearchPick
import app.tvremote.core.search.AirTimes
import app.tvremote.core.search.ApplePages
import app.tvremote.core.search.DisneyLinks
import app.tvremote.core.search.HuluPage
import app.tvremote.core.search.MyApps
import app.tvremote.core.search.PrimeChannel
import app.tvremote.core.search.Ranking
import app.tvremote.core.search.PayWay
import app.tvremote.core.search.SearchHit
import app.tvremote.ui.bigPictureFor
import app.tvremote.ui.Prefetch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import app.tvremote.core.search.Services
import app.tvremote.core.search.StreamingDates
import app.tvremote.core.search.TvAirings
import app.tvremote.core.search.TvMazeIds
import app.tvremote.core.search.StreamingSearch
import app.tvremote.core.search.StreamingService
import app.tvremote.core.search.WatchOption
import app.tvremote.core.search.AppMatch
import app.tvremote.core.search.Tmdb
import app.tvremote.core.search.TmdbItem
import app.tvremote.BuildConfig
import app.tvremote.data.Prefs
import app.tvremote.data.DevicePrefs
import app.tvremote.data.LIVING_ROOM
import app.tvremote.data.HOME
import app.tvremote.data.House
import app.tvremote.service.HomeNetwork
import app.tvremote.data.TvEntry
import app.tvremote.core.roku.RokuLinks
import app.tvremote.core.googletv.GoogleTvLinks
import app.tvremote.core.googletv.PrimeLinks
import app.tvremote.core.googletv.GoogleTvRemote
import app.tvremote.core.adb.AdbConnection
import app.tvremote.core.firetv.FireTv
import app.tvremote.core.roku.RokuClient
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * The single owner of every device connection. Lives as long as the app process, so
 * leaving the app and coming back never loses the link; the foreground service keeps the
 * process alive while the notification remote is showing.
 */
/** Services whose Apple TV app ignores links to a specific title. */
/** How each app gets to a title, from what's been tested on the Apple TV. */
internal enum class Route { DIRECT, APPLE_TV_APP, SEARCH }
private val ROUTES = mapOf(
    "netflix" to Route.SEARCH,          // ignores title links and isn't in the Apple TV app
    "paramount" to Route.APPLE_TV_APP,  // ignores title links; its Apple TV app page plays the right episode
    "peacock" to Route.APPLE_TV_APP,    // its links only open the app (Ryan, Dec 8); the Apple TV app page plays the title
)
/**
 * Everything else honors its own links. A Hulu title opens on its Disney+ page, like any
 * Disney+ title ([DeviceHub.huluInDisney]); only when none is found does it go through the Apple TV
 * app, which hands it to Disney+.
 */
internal fun routeFor(o: WatchOption) = if (o.viaHulu) Route.APPLE_TV_APP else ROUTES[o.serviceId] ?: Route.DIRECT

/** How long finding a title's Apple TV page may take before Play goes on without it. */
private const val APPLE_PAGE_MS = 10_000L

class DeviceHub(context: Context, val prefs: Prefs) {
    private val app = context.applicationContext

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Short user-facing error messages. */
    val messages: SharedFlow<String> = _messages

    /** A short note at the bottom of the screen (what a button just did). */
    fun say(text: String) { _messages.tryEmit(text) }

    /** A step on the way to playing: the Starting card's status line when it's showing, else a note. */
    private fun say(text: String, progress: Boolean) { if (!(progress && launches.status(text))) _messages.tryEmit(text) }

    /** A message with a button, e.g. "Open again" after sending a title to the TV. */
    class Offer(val text: String, val actionLabel: String, val action: () -> Unit)
    private val _offers = MutableSharedFlow<Offer>(extraBufferCapacity = 4)
    val offers: SharedFlow<Offer> = _offers
    fun offer(o: Offer) { _offers.tryEmit(o) }

    private val errors = CoroutineExceptionHandler { _, e -> report(e) }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + errors)

    val discovery = Discovery(app)
    val library = Library(app, this)
    /** The active room's TV when it's a Roku (one link that follows the room). */
    val roku = RokuLink(prefs, discovery, scope)
    /** The active room's TV when it's a Google TV (one connection that follows the room). */
    val googleTv = GoogleTvLink(prefs, discovery, scope) { keepAlive || inForeground }
    /** What happens after Play: the Starting card on the Remote tab (see [Launches]). */
    val launches = Launches(this)
    /** Random episodes, one after another (see [Shuffle]). */
    val shuffle by lazy { Shuffle(this, app) }

    /** The active room's Fire TV, if it has one (one connection that follows the room). */
    val fireTv = FireTvLink(prefs, discovery, scope) { keepAlive || inForeground }

    /** The active room's Vizio TV beside a stick, if it has one: power and volume (see [tvPanel]). */
    val vizio = VizioLink({ dp }, discovery) { prefs.identity.deviceId }

    /** The active room's LG TV beside a stick, if it has one: power and volume (see [tvPanel]). */
    val lg = LgLink({ dp }, discovery, scope)

    /** One room's Apple TV, Samsung TV and Sonos connections, from that room's settings. */
    inner class RoomLinks(val id: String) {
        val dp: DevicePrefs = prefs.devices(id)
        val appleTv = AppleTvLink(dp, discovery, scope)
        val tv = SamsungLink(dp, discovery, scope)
        val sonos = SonosLink(dp, discovery, scope)
        val airplay = AirPlayLink(dp, scope) { appleTv.keepAlive || appleTv.inForeground }
    }
    private val roomLinks = java.util.concurrent.ConcurrentHashMap<String, RoomLinks>()
    /** A room's connections (made on first use). Only the active room's are kept open. */
    fun links(roomId: String): RoomLinks = roomLinks.getOrPut(roomId) { RoomLinks(roomId) }

    private val _activeLinks = kotlinx.coroutines.flow.MutableStateFlow(links(prefs.activeTvId))
    /** The active room's connections; screens and the notification follow this. */
    val activeLinks: kotlinx.coroutines.flow.StateFlow<RoomLinks> = _activeLinks
    val dp: DevicePrefs get() = _activeLinks.value.dp
    val appleTv: AppleTvLink get() = _activeLinks.value.appleTv
    val tv: SamsungLink get() = _activeLinks.value.tv
    val sonos: SonosLink get() = _activeLinks.value.sonos
    val airplay: AirPlayLink get() = _activeLinks.value.airplay

    /** The background service is running: keep the active room's Apple TV connected. */
    @Volatile var keepAlive = false
        set(v) { field = v; appleTv.keepAlive = v }
    /** The app is on screen. */
    @Volatile var inForeground = false
        set(v) { field = v; appleTv.inForeground = v; if (v) pokes.value++ }

    // ---------------------------------------------------------------- TVs

    private val _activeTvId = kotlinx.coroutines.flow.MutableStateFlow(prefs.activeTvId)
    /** The TV the remote, Apps and Play go to: [LIVING_ROOM] (Apple TV + Samsung) or an added TV's id. */
    val activeTvId: kotlinx.coroutines.flow.StateFlow<String> = _activeTvId

    /** The active room's TV when it's a Roku, else null. */
    val activeRoku: TvEntry? get() = roku.entry
    /** The active room's TV is a Roku (power, inputs and TV volume go to it). */
    val tvIsRoku: Boolean get() = roku.entry != null
    /** The active room's TV is a Google TV. */
    val tvIsGoogle: Boolean get() = roku.entry == null && googleTv.entry != null
    /** The active room has a Fire TV (it drives the TV's power and volume over HDMI-CEC). */
    val tvIsFire: Boolean get() = roku.entry == null && googleTv.entry == null && fireTv.entry != null
    /** The active room's smart TV (Roku, Google TV or Fire TV), if it has one. */
    val smart: SmartTv? get() = when { roku.entry != null -> roku; googleTv.entry != null -> googleTv; fireTv.entry != null -> fireTv; else -> null }
    /** The active room's TV is a smart TV: power, inputs and TV volume go to [smart]. */
    val tvIsSmart: Boolean get() = smart != null
    /** The active room has an Apple TV. */
    val hasAppleTv: Boolean get() = dp.atvCredentials != null
    /** The active room has a TV the app controls (Samsung, Roku or Google TV). */
    val hasTv: Boolean get() = tvIsSmart || dp.tvIp != null
    /** The Roku is the room's player: remote keys, apps and Play go to it (a Roku room without an Apple TV). */
    val isRoku: Boolean get() = tvIsRoku && !hasAppleTv
    /** The Google TV is the room's player (no Apple TV in the room). */
    val isGoogleTv: Boolean get() = tvIsGoogle && !hasAppleTv
    /** The Fire TV is the room's player (no Apple TV in the room). */
    val isFireTv: Boolean get() = tvIsFire && !hasAppleTv
    /** The smart TV is the room's player: remote keys, apps and Play go to it. */
    val isSmart: Boolean get() = tvIsSmart && !hasAppleTv
    /** The active room has a Vizio TV paired. */
    val hasVizio: Boolean get() = dp.vizioToken != null
    /** The active room has an LG TV paired. */
    val hasLg: Boolean get() = dp.lgKey != null
    /** The room's own TV link, Vizio or LG, when it has one paired (used or not). */
    val panel: TvPanel? get() = when { hasVizio -> vizio; hasLg -> lg; else -> null }
    /**
     * The room's Vizio or LG when it takes power and volume: the room's player is a stick (a Roku
     * player or a Fire TV), which could only pass those on over HDMI-CEC. Null in every other room,
     * which then works exactly as before. The stick still gets everything else; a Roku TV or
     * Google TV is its own TV, so a Vizio or LG there changes nothing.
     */
    val tvPanel: TvPanel? get() = panel?.takeIf { isSmart && (smart === fireTv || (smart === roku && roku.isPlayer)) }
    /** A Vizio or LG takes this room's power and volume (see [tvPanel]). */
    val panelTv: Boolean get() = tvPanel != null
    val activeName: String get() = roomName(_activeTvId.value)

    fun roomName(id: String): String =
        if (id == LIVING_ROOM) prefs.livingRoomName else prefs.extraTvs.firstOrNull { it.id == id }?.name ?: "Room"

    /** The active room's TV inputs as (input, name), the Apple TV's input named "Apple TV". */
    fun roomInputs(): List<Pair<String, String>> {
        val st = smart
        val r = st?.entry
        val atvIn = dp.appleTvInput.takeIf { hasAppleTv }
        // A Fire TV can't switch the TV's inputs (the TV goes to it by itself when it wakes).
        if (st === fireTv) return emptyList()
        // Nor can a Roku player plugged into another TV.
        if (st === roku && roku.isPlayer) return emptyList()
        return if (st != null && r != null) {
            (listOf(ROKU_HOME) + SmartTv.INPUTS).map { it to when (it) { ROKU_HOME -> st.homeLabel; atvIn -> "Apple TV"; else -> r.inputLabel(it) } }
        } else if (dp.tvIp != null) {
            listOf("HDMI1", "HDMI2", "HDMI3", "HDMI4").map { it to if (it == atvIn) "Apple TV" else dp.inputLabel(it) }
        } else emptyList()
    }

    /** The remotes for the active room, in page order: "appletv", "tv" (Samsung, Roku or Google TV as a TV), "smart" (a Roku or Google TV on its own). */
    fun remotePages(): List<String> = when {
        hasAppleTv -> listOfNotNull("appletv", "tv".takeIf { hasTv })
        tvIsSmart -> listOf("smart")
        dp.tvIp != null -> listOf("tv")
        else -> emptyList()
    }

    /** Whether the active room's TV is on, for the power button, notification and tile. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val activeOn: kotlinx.coroutines.flow.StateFlow<Boolean?> =
        _activeLinks.flatMapLatest { l ->
            kotlinx.coroutines.flow.combine(l.tv.isOn, roku.isOn, googleTv.isOn, fireTv.isOn, l.appleTv.awake) { samsung, r, g, f, atv ->
                when {
                    roku.entry != null -> r
                    googleTv.entry != null -> g
                    fireTv.entry != null -> f
                    l.dp.tvIp != null -> samsung
                    else -> atv // no TV of ours: the Apple TV stands in (it turns the TV on over HDMI)
                }
            }.let { base ->
                // Beside a stick, the Vizio or LG itself says whether the TV is on.
                kotlinx.coroutines.flow.combine(base, vizio.isOn, lg.isOn) { b, _, _ -> tvPanel?.let { it.isOn.value ?: b } ?: b }
            }
        }.stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)

    /** Bumped to ask the Sonos at once instead of at the next look. */
    private val _musicPokes = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** Music on the active room's Sonos, whatever the TV is doing. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val music: kotlinx.coroutines.flow.StateFlow<app.tvremote.core.sonos.SonosMusic?> =
        _activeLinks.flatMapLatest { it.sonos.music }.stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)

    /** The music when it's what's on in this room: it plays and the TV is off. With the TV on, the TV comes first. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val frontMusic: kotlinx.coroutines.flow.StateFlow<app.tvremote.core.sonos.SonosMusic?> by lazy {
        kotlinx.coroutines.flow.combine(music, activeOn, music.flatMapLatest { if (it == null) kotlinx.coroutines.flow.flowOf(null) else nowPlaying }) { m, on, now ->
            m.takeIf { on == false || (on == null && now == null) }
        }.stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)
    }

    fun musicToggle() = act { sonos.toggleMusic() }
    fun musicSkip(forward: Boolean) = act { sonos.skipMusic(forward) }

    private val _roomInput = kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>(emptyMap())
    /**
     * The input each room's TV is on, by room id. It belongs to the room, not to a remote: every
     * switch (either remote, the notification, Play) updates it, and both remotes show the same.
     */
    val roomInput: kotlinx.coroutines.flow.StateFlow<Map<String, String>> = _roomInput
    private fun noteInput(room: String, input: String) { _roomInput.value = _roomInput.value + (room to input) }

    /** Something playing or paused in the active room: on which device, and what we know about it. */
    data class NowPlaying(
        val device: String,
        val paused: Boolean,
        val app: String? = null,
        /** Position at [positionAtMs]; use [positionNow] for where it is now. */
        val positionMs: Long? = null,
        val durationMs: Long? = null,
        val positionAtMs: Long = System.currentTimeMillis(),
        val title: String? = null,
        val subtitle: String? = null,
        val artwork: ByteArray? = null,
        val artworkUrl: String? = null,
        /** True when the position can be set directly (drag to seek). */
        val canSeek: Boolean = false,
        /** A wide, full-size picture (TMDB backdrop or episode still) for the phone's media card. */
        val wideArtUrl: String? = null,
        /**
         * The device's own picture of what's on (Apple TV), not an app icon (a Roku channel's):
         * it fills the touchpad even when the app names nothing.
         */
        val contentArt: Boolean = false,
    ) {
        /** Music on the room's Sonos rather than something on a TV (see [DeviceHub.frontMusic]). */
        val isMusic: Boolean get() = device == MUSIC_DEVICE

        /**
         * A live channel (YouTube TV): the position it reports is the channel's clock (13:38:55),
         * not a place in a show, so there's no real length and nothing to seek along.
         */
        val live: Boolean get() {
            val p = positionMs ?: return false
            val d = durationMs
            if (d != null && p > d + 60_000) return true
            if (p > 6 * 3600_000L || (d == null && p > 4 * 3600_000L)) return true
            return app?.contains("YouTube TV", ignoreCase = true) == true && d == null
        }

        /** Whether ±10 s can work: anything but an Apple TV, or an Apple TV whose position we know (we jump to a time). */
        val canSkip: Boolean get() = device != "Apple TV" || (canSeek && positionMs != null)

        fun positionNow(now: Long = System.currentTimeMillis()): Long? = positionMs?.let { p ->
            val moved = if (paused) 0L else now - positionAtMs
            (p + moved).let { v -> durationMs?.takeUnless { live }?.let { minOf(v, it) } ?: v }
        }

        override fun equals(other: Any?) = other is NowPlaying && device == other.device && paused == other.paused &&
            app == other.app && positionMs == other.positionMs && durationMs == other.durationMs &&
            positionAtMs == other.positionAtMs && title == other.title && subtitle == other.subtitle &&
            (artwork?.size ?: -1) == (other.artwork?.size ?: -1) && artworkUrl == other.artworkUrl && canSeek == other.canSeek &&
            wideArtUrl == other.wideArtUrl && contentArt == other.contentArt

        override fun hashCode() = listOf(device, paused, app, positionMs, title).hashCode()
    }

    /**
     * What's playing in the active room right now, or null when nothing is (or we can't tell).
     * Apple TV: its media flags, and only while the TV is on and showing the Apple TV's input.
     * Roku: its media player. The Samsung reports nothing about other inputs.
     */
    suspend fun playingNow(): NowPlaying? {
        if (isFireTv) {
            val p = kotlinx.coroutines.withTimeoutOrNull(4500) { fireTv.playing() } ?: return null
            return fireTvNowPlaying(p)
        }
        if (isRoku) {
            if (roku.isOn.value == false) return null
            val p = kotlinx.coroutines.withTimeoutOrNull(1500) { roku.player() } ?: return null
            noteRokuApp(p.app, p.appId, p.playing || p.paused)
            if (!p.playing && !p.paused) return null
            // A Roku player pauses by itself when the TV turns off, and keeps saying so: a pause
            // with no playback seen lately (or after we turned it off) isn't news.
            if (p.paused && roku.isPlayer && (roku.isOn.value == false || System.currentTimeMillis() - roku.playingSeenAt > RokuLink.PLAYER_ON_MS)) return null
            // Roku never says the title (ECP has no field for it). If Play opened something in this
            // app in this room lately, and no other app has played here since, that's what's on.
            val sent = rokuRecent(p.app, p.appId)
            val title = sent?.title
            return NowPlaying(
                activeName, p.paused, p.app, p.positionMs, p.durationMs,
                title = title ?: p.app,
                artwork = if (title == null) p.appId?.let { roku.iconNow(it) } else null,
                artworkUrl = title?.let { sent?.poster ?: posterForPlaying(it) },
                wideArtUrl = title?.let { wideArtFor(it) },
            )
        }
        if (dp.atvCredentials == null) return null
        // Only a TV that said it's off: one that just stopped answering tells nothing, and hiding
        // the movie took its progress bar away too (Living Room, Dec 31).
        if (hasTv && activeOn.value == false && !gone(ignoreOff = false)) { atvOffAt = System.currentTimeMillis(); return null }
        val input = _roomInput.value[_activeTvId.value]
        if (hasTv && input != null && input != dp.appleTvInput) return null
        if (appleTv.awake.value == false) { atvOffAt = System.currentTimeMillis(); return null }
        // After the TV or Apple TV was off, what the Apple TV last reported (a paused show) is old
        // news until it reports something new.
        val freshFlags = flagsChangedAt > atvOffAt
        // The AirPlay session knows the title, app, artwork and position, and can seek.
        airplay.nowPlaying.value?.takeIf { freshFlags || maxOf(it.stateAtMs, it.elapsedAtMs) > atvOffAt }?.let { a ->
            val names = atvNames(a, _activeTvId.value)
            val elapsedAt = a.elapsedAtMs
            // Two live sources for playing vs paused: AirPlay's state and Companion's flags.
            // When they disagree, the one that changed most recently wins.
            val flags = appleTv.mediaFlags.value
            val flagsPlaying = when {
                flags != null && flags and 0x2L != 0L -> true
                flags != null && flags and 0x1L != 0L -> false
                else -> null
            }
            val playing = if (flagsPlaying == null || flagsPlaying == a.playing) a.playing
                else if (flagsChangedAt > a.stateAtMs) flagsPlaying else a.playing
            // Companion says something is playing, AirPlay still says this item is paused, and
            // asking AirPlay again (done on every flags change) didn't change that: what's playing
            // is something else that AirPlay isn't telling about (Netflix started with the Siri
            // remote). Its title would be wrong, so say only that the Apple TV is playing.
            if (playing && !a.playing && flagsChangedAt > a.stateAtMs &&
                System.currentTimeMillis() - flagsChangedAt > OTHER_APP_GRACE_MS
            ) return NowPlaying("Apple TV", paused = false, positionAtMs = 0)
            // A paused item can be left over: the Apple TV keeps reporting the last app's paused
            // show while another app (YouTube TV) plays without telling it. Hide it when it's been
            // paused a long time, or when you've since opened another app or gone Home from here.
            if (!playing) {
                // The Apple TV's own stamp for the position: unlike our receive times, it survives reconnects.
                val pausedSince = a.elapsedAtMs
                val leftSince = appleTv.leftAt > pausedSince + 2000 && (appleTv.leftFor == null || appleTv.leftFor != a.bundleId)
                if (leftSince || System.currentTimeMillis() - pausedSince > STALE_PAUSE_MS) return null
            }
            return NowPlaying(
                device = "Apple TV",
                paused = !playing,
                app = a.app,
                positionMs = a.elapsedS?.let { (it * 1000).toLong() },
                durationMs = a.durationS?.let { (it * 1000).toLong() },
                // Playing per Companion but AirPlay still says paused: run on from when it resumed.
                positionAtMs = if (playing && !a.playing) maxOf(elapsedAt, flagsChangedAt) else elapsedAt,
                title = names.title,
                subtitle = names.subtitle,
                artwork = a.artwork,
                artworkUrl = names.artworkUrl,
                canSeek = a.durationS != null,
                wideArtUrl = names.wideArtUrl,
                contentArt = a.artwork != null || a.artworkUrl != null,
            )
        }
        // Something's on but AirPlay has no details: make sure its session is up (no-op if it is).
        airplay.ensure()
        val flags = appleTv.mediaFlags.value ?: return null
        if (!freshFlags) return null
        return when {
            flags and 0x2L != 0L -> NowPlaying("Apple TV", paused = false, positionAtMs = 0)
            flags and 0x1L != 0L -> NowPlaying("Apple TV", paused = true, positionAtMs = 0)
            else -> null
        }
    }

    /** What an Apple TV's answer is called, and its pictures. */
    internal class AtvNames(val title: String?, val subtitle: String?, val artworkUrl: String?, val wideArtUrl: String?)

    /** [a] made readable: the show and episode, from what the app sent, My List and what Play opened in [room]. */
    internal fun atvNames(a: app.tvremote.core.atv.AtvNowPlaying, room: String): AtvNames {
        // A series reads "Show" over "S5 E3 · Episode title"; anything else shows its own title.
        // Some apps (Peacock) send only the episode's title: find it among My List's shows.
        val match = if (a.series == null && a.season == null && a.subtitle == null) a.title?.let { episodeInMyList(it) } else null
        // An app that names only itself (no title at all): what Play last opened in it here, if recent.
        val sent = if (a.title == null && a.series == null) launches.recent?.takeIf {
            it.room == room && System.currentTimeMillis() - it.at < 6 * 3600_000L &&
                a.app != null && it.service.equals(a.app, ignoreCase = true)
        } else null
        val series = a.series ?: match?.first?.title
        val title = series ?: a.title ?: sent?.title
        val episodeTitle = if (series != null) a.title?.takeIf { it != series } else a.subtitle?.takeIf { it != title }
        val season = a.season ?: match?.second?.season
        val episode = a.episode ?: match?.second?.number
        val sub = listOfNotNull(
            listOfNotNull(season?.let { "S$it" }, episode?.let { "E$it" }).joinToString(" ").ifBlank { null },
            episodeTitle,
        ).joinToString(" · ").ifBlank { null }
        return AtvNames(
            title, sub,
            artworkUrl = a.artworkUrl ?: if (a.artwork == null) (match?.first?.poster ?: sent?.poster ?: title?.let { posterForPlaying(it) }) else null,
            wideArtUrl = wideArtFor(match?.first?.title ?: title, season, episode),
        )
    }

    /**
     * [playingNow], kept current while anything watches it (the Remote tab's strip, the notification).
     * The Apple TV's answer is already in memory; the Roku is asked every few seconds.
     */
    val nowPlaying: kotlinx.coroutines.flow.StateFlow<NowPlaying?> = kotlinx.coroutines.flow.flow {
        var named: Pair<String, NowPlaying>? = null
        while (true) {
            val seen = pokes.value
            val room = _activeTvId.value
            val np = runCatching { playingNow() }.getOrNull()?.let { fresh ->
                // An app that drops its title mid-show (HBO Max) keeps the name it had. After the
                // app restarts (an update mid-movie), the name saved for this room stands in.
                val before = named?.takeIf { it.first == room }?.second
                val kept = before?.let { keepName(fresh, it) }
                    ?: savedName(room)?.let { keepSavedName(fresh, it) } ?: fresh
                if (kept.hasName) {
                    if (before == null || !sameItem(before, kept) || System.currentTimeMillis() - nameSavedAt > 30_000) saveName(room, kept)
                    named = room to kept
                }
                kept
            }
            // The Apple TV names what's playing: a saved title playing there counts as watched now,
            // even when it was started with the Siri remote. (Other devices don't report titles.)
            if (np != null && np.device == "Apple TV" && !np.paused) np.title?.takeUnless { shuffle.isShuffling(it) }?.let { library.touchByTitle(it) }
            // An answer that arrives after a room switch belongs to the old room: never show it.
            emit(if (room == _activeTvId.value) np?.withPending() else null)
            kotlinx.coroutines.withTimeoutOrNull(
                // Each look makes a Fire TV stick run a command: with only the notification watching, look less often.
                if (isFireTv && !inForeground) (if (shuffle.run.value != null) 8_000L else 20_000L) else if (isRoku || isFireTv) 4000L else 1000L,
            ) {
                kotlinx.coroutines.flow.combine(pokes, _activeTvId) { p, r -> p to r }.first { it != seen to room }
            }
        }
    }.distinctUntilChanged().stateIn(scope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5000), null)

    /** Says what's playing, not just the app ("HBO Max") or a placeholder. */
    private val NowPlaying.hasName: Boolean get() = !title.isNullOrBlank() && !title.equals(app, ignoreCase = true)

    /**
     * [fresh] with [before]'s name, pictures and length when the same app on the same device stops
     * naming what's playing while the position carries on where it was (within 90 s), or the
     * device gives no position. Something new (another app, a jump far away) keeps its own answer.
     */
    private fun keepName(fresh: NowPlaying, before: NowPlaying): NowPlaying {
        if (fresh.hasName || !before.hasName) return fresh
        if (fresh.device != before.device || fresh.app == null || !fresh.app.equals(before.app, ignoreCase = true)) return fresh
        val now = System.currentTimeMillis()
        val was = before.positionNow(now)
        val isAt = fresh.positionNow(now)
        if (was != null && isAt != null && kotlin.math.abs(isAt - was) > 90_000) return fresh
        return fresh.copy(
            title = before.title, subtitle = fresh.subtitle ?: before.subtitle,
            durationMs = fresh.durationMs ?: before.durationMs,
            artwork = fresh.artwork ?: before.artwork,
            artworkUrl = if (fresh.artwork == null) fresh.artworkUrl ?: before.artworkUrl else fresh.artworkUrl,
            wideArtUrl = fresh.wideArtUrl ?: before.wideArtUrl,
        )
    }

    private var nameSavedAt = 0L
    private val LAST_WATCHED_MS = 24 * 3600_000L

    private fun sameItem(a: NowPlaying, b: NowPlaying) = a.title == b.title && a.subtitle == b.subtitle && a.app == b.app

    /** Saves [n]'s name for [room], so a restart mid-show (an update) still knows what's on. */
    private fun saveName(room: String, n: NowPlaying) {
        nameSavedAt = System.currentTimeMillis()
        prefs.setLastNamed(room, NowPlayingName.of(n).encode())
    }

    internal fun savedName(room: String): NowPlayingName? = prefs.lastNamed(room)?.let { NowPlayingName.decode(it) }

    /**
     * What last played in the active room, for the off pad's "Last watched here": saved in the
     * last day, named, and not a live channel. Null otherwise.
     */
    internal fun lastWatchedHere(now: Long = System.currentTimeMillis()): NowPlayingName? =
        savedName(_activeTvId.value)?.takeIf { !it.live && it.title.isNotBlank() && now - it.savedAt in 0..LAST_WATCHED_MS }

    /** The My List title [n] is, if it's saved there: then Turn on & resume can open it again. */
    internal fun savedTitleFor(n: NowPlayingName): SavedTitle? =
        library.items.value.firstOrNull { it.title.equals(n.title, ignoreCase = true) }

    /**
     * Turn on & resume: opens [n] again through Play (which turns the room on first), on the app it
     * was playing in when that's one of the title's apps. A show goes back to the same episode when
     * the episode is known, else opens the show; a movie opens the movie. Doesn't mark anything as
     * watched. Not in My List, or no way to open it: the room just turns on.
     */
    internal fun resume(n: NowPlayingName) {
        val t = savedTitleFor(n) ?: run { allOn(); return }
        notePowerIntent(true, "all"); notePoweringOn()
        act {
            val sameApp = AppMatch.serviceId(n.app)
            fun pick(opts: List<WatchOption>) =
                opts.firstOrNull { sameApp != null && it.serviceId == sameApp } ?: opts.firstOrNull()
            fun streaming(a: Availability?) = (a as? Availability.Streaming)?.options?.filter { it.included }.orEmpty()
            val ep = if (t.isSeries) n.episode else null
            val episode = ep?.let { (s, e) ->
                runCatching { library.cached(t.id) ?: library.episodes(t.id, t.imdbId, t.title, allowPaid = false, announce = false) }
                    .getOrNull()?.episodes?.firstOrNull { it.season == s && it.number == e }
            }
            val fromEpisode = episode?.options?.let(::pick)
            when {
                fromEpisode != null -> watch(fromEpisode, t.title, series = true, episode = fromEpisode.url.isNotBlank(), ep = ep, showId = t.id)
                else -> {
                    val opt = runCatching { if (t.isSeries) availability(t.id, t.imdbId) else library.movieAvailability(t) }.getOrNull().let(::streaming).let(::pick)
                    if (opt != null) watch(opt, t.title, series = t.isSeries, showId = t.id)
                    else { allOn(); say("Couldn't find ${t.title} on your apps, so the room just turned on.") }
                }
            }
        }
    }

    private val playingEpisodes = java.util.concurrent.ConcurrentHashMap<String, Pair<SavedTitle, EpisodeItem>?>()
    private val episodeLookups = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * The saved show and episode whose title is [episodeTitle]. Uses episode lists already loaded;
     * otherwise loads My List's shows once in the background (TMDB, free; never the paid catalog).
     */
    private fun episodeInMyList(episodeTitle: String): Pair<SavedTitle, EpisodeItem>? {
        val key = episodeTitle.trim().lowercase()
        playingEpisodes[key]?.let { return it }
        fun find(t: SavedTitle) = library.cached(t.id)?.episodes?.firstOrNull { it.title.trim().lowercase() == key }?.let { t to it }
        val shows = library.items.value.filter { it.isSeries }
        shows.firstNotNullOfOrNull { find(it) }?.let { playingEpisodes[key] = it; return it }
        if (episodeLookups.add(key)) scope.launch(BackgroundWork) {
            for (t in shows) {
                runCatching { library.episodes(t.id, t.imdbId, t.title, allowPaid = false) }
                find(t)?.let { playingEpisodes[key] = it; pokes.value++; return@launch }
            }
        }
        return null
    }

    private val playingPosters = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** A poster for what's playing when the Apple TV sends no artwork: looked up once by title (TMDB, free). */
    /** Play's last launch (by its time) once its app was seen on the Roku, and once another app played after that. */
    @Volatile private var rokuRecentSeenAt = 0L
    @Volatile private var rokuRecentBrokenAt = 0L

    private fun sameRokuApp(r: Launches.Recent, app: String?, appId: String?): Boolean {
        fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")
        val a = app?.let(::norm).orEmpty()
        val b = norm(r.service)
        return (appId != null && r.appId == appId) ||
            (a.isNotEmpty() && b.isNotEmpty() && (a == b || a.startsWith(b) || b.startsWith(a)))
    }

    /**
     * Called on every Roku poll. Once the launched app has shown up, another app playing here means
     * the launch is over and its title no longer applies. (The old app can still report playing for a
     * moment while the new one opens, so nothing counts before the launched app is seen.)
     */
    private fun noteRokuApp(app: String?, appId: String?, active: Boolean) {
        val r = launches.recent ?: return
        if (r.room != _activeTvId.value || !active || (app == null && appId == null)) return
        if (sameRokuApp(r, app, appId)) rokuRecentSeenAt = r.at
        else if (rokuRecentSeenAt == r.at) rokuRecentBrokenAt = r.at
    }

    /** What Play last opened in this Roku app in this room, within 6 h, if no other app has played since. */
    internal fun rokuRecent(app: String?, appId: String?, room: String = _activeTvId.value): Launches.Recent? = launches.recent?.takeIf {
        it.room == room && System.currentTimeMillis() - it.at < 6 * 3600_000L &&
            rokuRecentBrokenAt != it.at && sameRokuApp(it, app, appId)
    }

    /**
     * The Fire TV's answer made readable. The stick passes on only a title line (Disney+ sends just
     * the episode's or movie's name), play/pause and the position: never a length or a picture. So
     * the show, S/E, poster and running time come from My List, what Play opened, or TMDB.
     */
    internal fun fireTvNowPlaying(p: app.tvremote.core.firetv.FireTvPlaying, room: String = _activeTvId.value): NowPlaying {
        val raw = p.title?.takeUnless { it.equals(p.app, ignoreCase = true) }
        val rawSub = p.subtitle?.takeUnless { it.equals(p.app, ignoreCase = true) || it.equals(raw, ignoreCase = true) }
        val saved = library.items.value
        fun savedNamed(t: String?) = t?.let { n -> saved.firstOrNull { it.title.equals(n, ignoreCase = true) } }
        // An episode: the app names only the episode, or the show and then the episode.
        val match = when {
            rawSub != null -> savedNamed(raw)?.takeIf { it.isSeries }?.let { s ->
                library.cached(s.id)?.episodes?.firstOrNull { it.title.equals(rawSub, ignoreCase = true) }?.let { s to it }
            } ?: episodeInMyList(rawSub)?.takeIf { raw == null || it.first.title.equals(raw, ignoreCase = true) }
            raw != null && savedNamed(raw) == null -> episodeInMyList(raw)
            else -> null
        }
        if (match != null) {
            val (show, ep) = match
            return NowPlaying(
                device = "Fire TV", paused = !p.playing, app = p.app,
                positionMs = p.positionMs, positionAtMs = p.positionAtMs,
                durationMs = runtimeFor(show.id, show.imdbId, ep.season, ep.number)?.let { d -> maxOf(d, p.positionMs ?: 0) },
                title = show.title, subtitle = "S${ep.season} E${ep.number} · ${ep.title}",
                artworkUrl = show.poster ?: posterForPlaying(show.title),
                wideArtUrl = wideArtFor(show.title, ep.season, ep.number),
            )
        }
        // Nothing named (or only the app): what Play last opened in this app here, if recent.
        val sent = launches.recent?.takeIf {
            it.room == room && System.currentTimeMillis() - it.at < 6 * 3600_000L && it.service.equals(p.app, ignoreCase = true)
        }
        val name = raw ?: sent?.title
        val known = savedNamed(name)
        val poster = known?.poster ?: sent?.takeIf { it.title.equals(name, ignoreCase = true) }?.poster ?: name?.let { posterForPlaying(it) }
        // A movie (in My List, or TMDB's exact match for the name): its running time draws the bar.
        val dur = when {
            known != null -> if (known.isSeries) null else runtimeFor(known.id, known.imdbId)
            name != null && rawSub == null -> playingHits[name]?.takeIf { it.showType == "movie" && it.title.equals(name, ignoreCase = true) }
                ?.let { runtimeFor(it.id, it.imdbId) }
            else -> null
        }
        return NowPlaying(
            device = "Fire TV", paused = !p.playing, app = p.app,
            positionMs = p.positionMs, positionAtMs = p.positionAtMs,
            durationMs = dur?.let { d -> maxOf(d, p.positionMs ?: 0) },
            title = name ?: p.app, subtitle = rawSub,
            artworkUrl = poster,
            wideArtUrl = name?.let { wideArtFor(it) },
        )
    }

    /** Running times from TMDB in ms (0: TMDB doesn't say), by "movie/1" or "tv/2:season:episode". */
    private val runtimes = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val runtimeLookups = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** A movie's or episode's running time if known yet; otherwise looked up once (Now Playing redraws when it lands). */
    internal fun runtimeFor(id: String?, imdbId: String?, season: Int? = null, episode: Int? = null): Long? {
        val base = id ?: imdbId ?: return null
        val key = if (season != null && episode != null) "$base:$season:$episode" else base
        runtimes[key]?.let { return it.takeIf { ms -> ms > 0 } }
        val t = tmdb ?: return null
        if (runtimeLookups.add(key)) scope.launch {
            val tid = when {
                id != null && (id.startsWith("tv/") || id.startsWith("movie/")) -> id
                else -> (imdbId ?: id?.takeIf { it.startsWith("tt") })?.let { k ->
                    tmdbIdCache[k] ?: tmdbCall { t.findByImdb(k) ?: "" }?.ifBlank { null }?.also { tmdbIdCache[k] = it }
                }
            }
            if (tid == null) { runtimes[key] = 0; return@launch }
            val min = tmdbCall { t.runtimeMinutes(tid, season, episode) ?: 0 }
            // Couldn't reach TMDB: try again on a later look.
            if (min == null) { runtimeLookups.remove(key); return@launch }
            runtimes[key] = min * 60_000L
            if (min > 0) pokes.value++
        }
        return null
    }

    /** Wide pictures from TMDB by "tv/1:season:episode" or "movie/2" ("" while TMDB has none). */
    private val wideArts = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val wideArtLookups = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * A wide, sharp picture for what's playing: My List's title by that name, else TMDB's match
     * for the name. Looked up once in the background; Now Playing redraws when it lands.
     */
    /** A wide still of [title] from TMDB, or null until it's been looked up (asking starts the lookup). */
    fun wideArt(title: String): String? = wideArtFor(title)

    internal fun wideArtFor(title: String?, season: Int? = null, episode: Int? = null): String? {
        val name = title?.trim()?.ifBlank { null } ?: return null
        val t = tmdb ?: return null
        val saved = library.items.value.firstOrNull { it.title.equals(name, ignoreCase = true) }
        val hit = if (saved == null) { posterForPlaying(name); playingHits[name] } else null
        val id = saved?.id ?: hit?.id ?: return null
        val imdb = saved?.imdbId ?: hit?.imdbId
        val key = if (season != null && episode != null) "$id:$season:$episode" else id
        wideArts[key]?.let { return it.ifBlank { null } }
        if (wideArtLookups.add(key)) scope.launch {
            val tid = when {
                id.startsWith("tv/") || id.startsWith("movie/") -> id
                else -> (imdb ?: id.takeIf { it.startsWith("tt") })?.let { k ->
                    tmdbIdCache[k] ?: tmdbCall { t.findByImdb(k) ?: "" }?.ifBlank { null }?.also { tmdbIdCache[k] = it }
                }
            }
            if (tid == null) { wideArts[key] = ""; return@launch }
            val url = tmdbCall { t.wideImage(tid, season, episode) ?: "" }
            // Couldn't reach TMDB: try again on a later look.
            if (url == null) { wideArtLookups.remove(key); return@launch }
            wideArts[key] = url
            if (url.isNotBlank()) pokes.value++
        }
        return null
    }

    /** TMDB's best match for a title Now Playing looked up a poster for. */
    private val playingHits = java.util.concurrent.ConcurrentHashMap<String, app.tvremote.core.search.Show>()

    internal fun posterForPlaying(title: String): String? {
        playingPosters[title]?.let { return it.ifBlank { null } }
        if (!hasFreeSearch) return null
        playingPosters[title] = ""
        scope.launch {
            val hits = runCatching { search(title) }.getOrNull().orEmpty()
            val hit = hits.firstOrNull { it.show.title.equals(title, ignoreCase = true) } ?: hits.firstOrNull()
            hit?.show?.poster?.let { playingPosters[title] = it }
            hit?.show?.let { playingHits[title] = it; pokes.value++ }
        }
        return null
    }

    /** Every TV, Living Room first. */
    fun allTvs(): List<Pair<String, String>> = listOf(LIVING_ROOM to prefs.livingRoomName) + prefs.extraTvs.map { it.id to it.name }

    // ---------------------------------------------------------------- houses

    /** The house a room is in ([HOME] for any room whose house was removed). */
    fun houseOf(roomId: String): String {
        val h = if (roomId == LIVING_ROOM) prefs.livingHouse else prefs.extraTvs.firstOrNull { it.id == roomId }?.house ?: HOME
        return h.takeIf { id -> prefs.houses.any { it.id == id } } ?: prefs.houses.first().id
    }

    /** More than one house: the room lists group by house. With one, everything looks as before. */
    val hasHouses: Boolean get() = prefs.houses.size > 1

    /** A house's rooms, Living Room first. */
    fun roomsIn(house: String): List<Pair<String, String>> = allTvs().filter { houseOf(it.first) == house }

    /** Every house with its rooms; the house you're at first. */
    fun housesWithRooms(): List<Pair<House, List<Pair<String, String>>>> {
        val here = _hereHouse.value ?: houseOf(_activeTvId.value)
        return prefs.houses.sortedBy { if (it.id == here) 0 else 1 }.map { it to roomsIn(it.id) }
    }

    /** A house's name, or null for no house or one that was removed. */
    fun houseName(id: String?): String? = id?.let { i -> prefs.houses.firstOrNull { it.id == i }?.name }

    private val _hereHouse = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** The house whose Wi-Fi the phone is on, once known (null: unknown or none). */
    val hereHouse: kotlinx.coroutines.flow.StateFlow<String?> = _hereHouse

    fun addHouse(name: String): String {
        val id = "house-" + System.currentTimeMillis().toString(36)
        prefs.houses = prefs.houses + House(id, name.trim().ifBlank { "House" })
        return id
    }

    fun renameHouse(id: String, name: String) {
        val n = name.trim().ifBlank { return }
        prefs.updateHouse(id) { it.copy(name = n) }
    }

    /** Removes an empty house (one with rooms must have them moved or removed first). */
    fun removeHouse(id: String) {
        if (prefs.houses.size < 2 || roomsIn(id).isNotEmpty()) return
        prefs.houses = prefs.houses.filterNot { it.id == id }
        if (_hereHouse.value == id) _hereHouse.value = null
    }

    /** Moves a room to another house. */
    fun moveRoom(roomId: String, house: String) {
        if (roomId == LIVING_ROOM) prefs.livingHouse = house else prefs.updateTv(roomId) { it.copy(house = house) }
    }

    private val _playReady = kotlinx.coroutines.flow.MutableStateFlow<Boolean?>(null)
    /**
     * Whether Play can reach anything: the phone is on Wi-Fi and at least one device of some house
     * answers. False greys out every Play button; null (not checked yet) leaves them on.
     */
    val playReady: kotlinx.coroutines.flow.StateFlow<Boolean?> = _playReady
    private val houseCheck = kotlinx.coroutines.sync.Mutex()
    @Volatile private var houseCheckedAt = 0L

    /**
     * Which house the phone is at, and whether its devices can be reached ([playReady]). Each
     * house's devices are tried on their usual ports: a Wi-Fi where they answered before first,
     * then the house you're using, then the rest. The Wi-Fi is remembered for the house that
     * answers. If none answers, a Wi-Fi known for a house still says which house you're at,
     * but Play stays greyed out. Null off Wi-Fi or with no house here.
     */
    suspend fun findHouseHere(): String? = houseCheck.withLock {
        houseCheckedAt = System.currentTimeMillis()
        val houses = prefs.houses
        val print = HomeNetwork.currentFingerprint(app)
        if (print == null) return@withLock setHere(null, false)
        val known = houses.firstOrNull { print in it.networks }?.id
        val current = houseOf(_activeTvId.value)
        val order = houses.sortedBy { when (it.id) { known -> 0; current -> 1; else -> 2 } }
        val found = coroutineScope {
            order.map { h -> async { h.id.takeIf { roomsIn(h.id).any { (id, _) -> reachable(id) } } } }.awaitAll().firstOrNull { it != null }
        }
        if (found != null && found != known) {
            // A Wi-Fi belongs to one house: forget it from any other.
            prefs.houses = prefs.houses.map { h ->
                if (h.id == found) h.copy(networks = (h.networks + print).toList().takeLast(5).toSet()) else h.copy(networks = h.networks - print)
            }
        }
        setHere(found ?: known, found != null)
    }

    private var pretending = false

    /** What a check found, unless a test said where the phone is: a check already on its way then doesn't undo that. */
    @Synchronized private fun setHere(house: String?, ready: Boolean?): String? {
        if (!pretending) { _hereHouse.value = house; _playReady.value = ready }
        return _hereHouse.value
    }

    /** For tests: as if the phone were at [house], its devices answering or not, from now on. */
    @Synchronized internal fun pretendAt(house: String?, ready: Boolean?) { pretending = true; _hereHouse.value = house; _playReady.value = ready; houseCheckedAt = System.currentTimeMillis() + 3_600_000 }

    /** Re-checks [playReady] in the background, at most every few seconds. */
    fun refreshHouse(force: Boolean = false) {
        if (!force && System.currentTimeMillis() - houseCheckedAt < 5000) return
        scope.launch { runCatching { findHouseHere() } }
    }

    /** When you last picked a room yourself; the automatic pick leaves that choice alone for a while. */
    @Volatile private var pickedByHandAt = 0L

    fun switchTo(id: String, byHand: Boolean = true) {
        if (byHand) pickedByHandAt = System.currentTimeMillis()
        val leaving = _activeTvId.value
        if (id != leaving) {
            // What the room you're leaving shows now is what the house and the round button say about it.
            glances.leave(leaving, nowPlaying.value, activeOn.value)
            // A power press still waiting for its answer was about that room.
            powerTurn.incrementAndGet(); _poweringOn.value = false; _poweringOff.value = false
            looksInVain = 0; lookedAt = 0L
        }
        assistDismiss()
        prefs.activeTvId = id
        syncActiveTv()
        wake()
    }

    /**
     * The room the round button goes to: the next one at this house, in the order of the room list
     * and around to the first again, so tapping on reaches every remote here. A room with nothing
     * set up has no remote and is passed over. Null with no other room to go to.
     */
    fun nextRoom(): String? {
        val here = _activeTvId.value
        val rooms = roomsIn(houseOf(here)).map { it.first }
        val at = rooms.indexOf(here)
        return (rooms.drop(at + 1) + rooms.take(at)).firstOrNull { devicesIn(it).isNotEmpty() }
    }

    /**
     * Opening the app: go to the room you're in. With more than one house, first the house whose
     * Wi-Fi you're on, then a room in it. A room whose TV is on wins, the Living Room first. With
     * nothing confirmed on, a room none of whose devices answer on this Wi-Fi (you're somewhere
     * else) gives way to one that does. A room you picked yourself in the last 10 minutes is kept.
     */
    fun pickRoomOnOpen() {
        if (prefs.extraTvs.isEmpty()) return
        if (System.currentTimeMillis() - pickedByHandAt < 10 * 60_000L) return
        scope.launch {
            val house = if (hasHouses) findHouseHere() else null
            val ids = (if (house != null) roomsIn(house) else allTvs()).map { it.first }
            if (ids.isEmpty()) return@launch
            val active = _activeTvId.value
            val on = coroutineScope { ids.map { id -> async { id.takeIf { tvOnIn(id) == true } } }.awaitAll().filterNotNull() }
            val target = when {
                on.isNotEmpty() -> if (active in on && LIVING_ROOM !in on) return@launch else on.first()
                else -> {
                    if (active in ids && reachable(active)) return@launch
                    val here = coroutineScope { ids.map { id -> async { id.takeIf { reachable(it) } } }.awaitAll().filterNotNull() }
                    // At another house whose devices are all off: still move to that house.
                    here.firstOrNull() ?: ids.firstOrNull()?.takeIf { house != null && active !in ids } ?: return@launch
                }
            }
            if (target != _activeTvId.value && System.currentTimeMillis() - pickedByHandAt >= 10 * 60_000L) {
                kotlinx.coroutines.withContext(Dispatchers.Main) { switchTo(target, byHand = false) }
            }
        }
    }

    /** Whether a room's TV is on: true, false, or null when it has no TV or can't tell. */
    private suspend fun tvOnIn(id: String): Boolean? = runCatching {
        kotlinx.coroutines.withTimeout(3000) {
            val e = prefs.extraTvs.firstOrNull { it.id == id }
            when {
                // A Roku player always says it's on; only playback says the TV is on.
                e?.kind == "roku" && e.isTv == false -> RokuClient(e.ip).mediaPlayer().playing.takeIf { it }
                e?.kind == "roku" -> RokuClient(e.ip).deviceInfo().isOn
                e?.kind == "firetv" -> if (fireTv.entry?.id == id) fireTv.refreshPower() else kotlinx.coroutines.withContext(Dispatchers.IO) {
                    AdbConnection(e.ip, prefs.adbKey).use {
                        it.connect(2500); FireTv.parseState(it.shell(FireTv.STATE_COMMAND, 2500)).awake
                    }
                }
                e?.kind == "googletv" -> if (googleTv.entry?.id == id) googleTv.refreshPower() else kotlinx.coroutines.withContext(Dispatchers.IO) {
                    GoogleTvRemote(e.ip, prefs.googleTvIdentity).use { it.connect(2500); it.isOn }
                }
                prefs.devices(id).tvIp != null -> links(id).tv.refreshPower()
                else -> null
            }
        }
    }.getOrNull()

    /** Every saved device's address and usual port, in every room (to tell whether you're home). */
    fun probeTargets(): List<Pair<String, Int>> = allTvs().flatMap { (id, _) -> probeTargets(id) }.distinct()

    /** A room's devices' addresses and the ports they answer on. */
    private fun probeTargets(id: String): List<Pair<String, Int>> {
        val d = prefs.devices(id)
        val e = prefs.extraTvs.firstOrNull { it.id == id }
        return listOfNotNull(
            e?.takeIf { it.kind == "roku" && it.ip.isNotBlank() }?.let { it.ip to 8060 },
            e?.takeIf { it.kind == "googletv" && it.ip.isNotBlank() }?.let { it.ip to 6466 },
            e?.takeIf { it.kind == "firetv" && it.ip.isNotBlank() }?.let { it.ip to 5555 },
            d.tvIp?.let { it to 8001 },
            d.atvHost?.let { h -> h to d.atvPort.takeIf { it > 0 } },
            d.sonosIp?.let { it to 1400 },
            d.vizioHost?.let { h -> h.substringBefore(':') to h.substringAfter(':', "7345").toIntOrNull() },
            d.lgHost?.let { it to LgClient.WSS_PORT },
        ).mapNotNull { (h, p) -> p?.let { h to it } }
    }

    /** Whether any of a room's devices answers on this network. */
    private suspend fun reachable(id: String): Boolean {
        // Already connected to its Fire TV: no need to knock on its door as well.
        if (fireTv.entry?.id == id && fireTv.status.value == LinkStatus.CONNECTED) return true
        val targets = probeTargets(id)
        if (targets.isEmpty()) return false
        return coroutineScope {
            targets.map { (h, p) ->
                async(Dispatchers.IO) {
                    runCatching { HomeSockets.socket().use { it.connect(java.net.InetSocketAddress(h, p), 1200) }; true }.getOrDefault(false)
                }
            }.awaitAll().any { it }
        }
    }

    private fun syncActiveTv() {
        val id = prefs.activeTvId
        roku.entry = prefs.extraTvs.firstOrNull { it.id == id && it.kind == "roku" }
        googleTv.entry = prefs.extraTvs.firstOrNull { it.id == id && it.kind == "googletv" }
        fireTv.entry = prefs.extraTvs.firstOrNull { it.id == id && it.kind == "firetv" }
        // Switching rooms: what the old room was doing (and a button's pending state) goes with it.
        if (id != _activeTvId.value) { pending = null; pokes.value++ }
        val old = _activeLinks.value
        val now = links(id)
        if (now !== old) {
            // Only the room you're in stays connected.
            old.appleTv.keepAlive = false; old.appleTv.inForeground = false
            old.appleTv.disconnect(); old.tv.disconnect(); old.airplay.stop()
            now.appleTv.keepAlive = keepAlive; now.appleTv.inForeground = inForeground
            _activeLinks.value = now
        }
        if (id != _activeTvId.value) { vizio.reset(); lg.reset() }
        _activeTvId.value = id
    }

    /** Saves a newly set up TV (or updates one set up again) and switches to it. */
    fun addTv(entry: TvEntry) {
        val list = prefs.extraTvs
        val same = list.firstOrNull { (entry.serial != null && it.serial == entry.serial) || it.id == entry.id }
        prefs.extraTvs = if (same != null) list.map { if (it === same) entry.copy(id = same.id, inputLabels = same.inputLabels) else it } else list + entry
        switchTo(same?.id ?: entry.id)
    }

    /** A new, empty room; devices are added to it next. Returns its id. */
    fun addRoom(name: String, house: String = _hereHouse.value ?: houseOf(_activeTvId.value)): String {
        val id = "room-" + System.currentTimeMillis().toString(36)
        prefs.extraTvs = prefs.extraTvs + TvEntry(id = id, kind = "room", name = name.trim().ifBlank { "Room" }, ip = "", house = house)
        return id
    }

    /** Makes [entry] (a Roku found by "Add a device") the TV of [roomId]. */
    fun setRoomRoku(roomId: String, entry: TvEntry) {
        // Set up again: the power and volume tests start over (the guide runs them next).
        prefs.updateTv(roomId) {
            it.copy(kind = "roku", ip = entry.ip, serial = entry.serial, mac = entry.mac, isTv = entry.isTv, cecVolume = null, cecPowerOff = null, cecPowerOn = null)
        }
        syncActiveTv()
    }

    /** Makes the Google TV at [ip] (paired by "Add a device") the TV of [roomId]. */
    fun setRoomGoogleTv(roomId: String, ip: String, serviceName: String?) {
        prefs.updateTv(roomId) { it.copy(kind = "googletv", ip = ip, serial = serviceName, mac = null) }
        syncActiveTv()
        googleTv.ensure()
    }

    /** Makes the Fire TV at [ip] (approved by "Add a device") the smart device of [roomId]. */
    fun setRoomFireTv(roomId: String, ip: String, serial: String?, model: String?) {
        prefs.updateTv(roomId) { 
            // Set up again: the same Fire TV keeps its remote's token, another one needs its own PIN.
            val token = it.remoteToken?.takeIf { _ -> it.kind == "firetv" && serial != null && it.serial == serial }
            it.copy(kind = "firetv", ip = ip, serial = serial, mac = null, model = model, remoteToken = token)
        }
        syncActiveTv()
        fireTv.ensure()
    }

    /** Saves the token the room's Fire TV gave for its PIN: buttons then go through its own remote service. */
    fun setFireTvRemote(roomId: String, token: String) {
        prefs.updateTv(roomId) { it.copy(remoteToken = token) }
        syncActiveTv()
    }

    /** Saves what the setup test found: whether the TV follows the Fire TV's (or Roku's) volume and power. */
    fun setFireTvCec(roomId: String, volume: Boolean? = null, powerOff: Boolean? = null, offKey: Int? = null, powerOn: Boolean? = null) {
        prefs.updateTv(roomId) {
            it.copy(cecVolume = volume ?: it.cecVolume, cecPowerOff = powerOff ?: it.cecPowerOff, offKey = offKey ?: it.offKey, cecPowerOn = powerOn ?: it.cecPowerOn)
        }
        syncActiveTv()
    }

    /** Removes one device from a room: "appletv", "samsung", "sonos", "roku", "googletv" or "firetv". */
    fun removeDevice(roomId: String, kind: String) {
        val d = prefs.devices(roomId)
        when (kind) {
            "appletv" -> { d.atvCredentials = null; d.airplayCredentials = null; d.atvHost = null; d.atvName = null; d.atvServiceName = null; d.cachedApps = emptyMap() }
            "samsung" -> { d.tvIp = null; d.tvName = null; d.tvMac = null; d.tvWsToken = null; d.tvIpControlToken = null; d.inputMethod = null }
            "sonos" -> { d.sonosIp = null; d.sonosName = null }
            "vizio" -> { d.vizioHost = null; d.vizioToken = null; d.vizioName = null; d.vizioModel = null; vizio.reset() }
            "lg" -> { d.lgHost = null; d.lgKey = null; d.lgName = null; d.lgModel = null; d.lgMacs = emptyList(); lg.reset() }
            "roku", "googletv", "firetv" -> prefs.updateTv(roomId) { it.copy(kind = "room", ip = "", serial = null, mac = null, model = null, cecVolume = null, cecPowerOff = null, offKey = null, cecPowerOn = null, isTv = null, remoteToken = null) }
        }
        links(roomId).let { l -> l.appleTv.reset(); l.tv.reset(); l.sonos.reset(); l.airplay.stop() }
        syncActiveTv()
    }

    /** The devices set up in a room, for Settings and the remote's pages. */
    fun devicesIn(roomId: String): List<String> {
        val d = prefs.devices(roomId)
        val e = prefs.extraTvs.firstOrNull { it.id == roomId }
        return listOfNotNull(
            "appletv".takeIf { d.atvCredentials != null },
            "samsung".takeIf { d.tvIp != null },
            "roku".takeIf { e?.kind == "roku" },
            "googletv".takeIf { e?.kind == "googletv" },
            "firetv".takeIf { e?.kind == "firetv" },
            "vizio".takeIf { d.vizioToken != null },
            "lg".takeIf { d.lgKey != null },
            "sonos".takeIf { d.sonosIp != null },
        )
    }

    fun removeTv(id: String) {
        if (id == LIVING_ROOM) return
        prefs.extraTvs = prefs.extraTvs.filterNot { it.id == id }
        roomLinks.remove(id)?.let { l -> l.appleTv.disconnect(); l.tv.disconnect(); l.airplay.stop() }
        prefs.devices(id).clear()
        if (prefs.activeTvId == id || _activeTvId.value == id) switchTo(LIVING_ROOM) else syncActiveTv()
    }

    fun renameTv(id: String, name: String) {
        val n = name.trim().ifBlank { return }
        if (id == LIVING_ROOM) prefs.livingRoomName = n else prefs.updateTv(id) { it.copy(name = n) }
        syncActiveTv()
    }

    fun setRokuInputLabel(input: String, label: String) {
        val e = smart?.entry ?: return
        setRokuInputLabel(e.id, input, label)
    }

    /** Names an input of a Roku room, whichever room the remote is on. */
    fun setRokuInputLabel(roomId: String, input: String, label: String) {
        prefs.updateTv(roomId) { it.copy(inputLabels = it.inputLabels + (input to label.trim())) }
        syncActiveTv()
    }

    /** Re-reads whether the active TV is on. */
    suspend fun refreshActivePower(): Boolean? = when {
        tvPanel != null -> { runCatching { smart?.refreshPower() }; tvPanel?.refreshPower() }
        tvIsSmart -> smart?.refreshPower()
        dp.tvIp != null -> tv.refreshPower()
        else -> { appleTv.refreshAwake(); appleTv.awake.value }
    }

    @Volatile private var flagsChangedAt = 0L
    /** Last time the Apple TV room was seen off (or turned off from here); older Now Playing is stale. */
    @Volatile private var atvOffAt = 0L

    init {
        syncActiveTv()
        watchNetwork()
        // Companion's play/pause flags are live; when they change, re-ask AirPlay so the
        // position and state are fresh even if the Apple TV didn't push an update.
        scope.launch {
            _activeLinks.flatMapLatest { it.appleTv.mediaFlags }
                .collect {
                    val at = System.currentTimeMillis()
                    flagsChangedAt = at
                    if (it != null) {
                        // Play/pause changed: if the AirPlay session stays silent (it often stops
                        // sending after its first snapshot), reopen it for a fresh one.
                        scope.launch { delay(4500); if (flagsChangedAt == at) airplay.restartIfQuietSince(at) }
                        airplay.refresh(); delay(1500); airplay.refresh()
                    }
                }
        }
    }

    /** Messages that came from a failure (they show with a red dot). */
    private val errorTexts = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    fun isError(msg: String) = msg in errorTexts

    fun report(e: Throwable) {
        val msg = when (e) {
            is IOException -> e.message ?: "Couldn't reach the device"
            else -> "Something went wrong: ${e.message ?: e::class.simpleName}"
        }
        if (errorTexts.size > 200) errorTexts.clear()
        errorTexts += msg
        _messages.tryEmit(msg)
    }

    /** Fire-and-forget helper for button handlers; errors become a short message. */
    fun act(block: suspend DeviceHub.() -> Unit) {
        // From a key on a remote: that key hears about it when the press doesn't get there.
        val key = Presses.current
        scope.launch(key ?: kotlin.coroutines.EmptyCoroutineContext) {
            try {
                block()
            } catch (e: Throwable) {
                if (e !is kotlinx.coroutines.CancellationException) key?.missed()
                throw e
            }
        }
    }

    /** Called when the app or notification becomes visible. */
    fun wake() {
        refreshHouse()
        lookSoon()
        _musicPokes.value++
        googleTv.ensure()
        fireTv.ensure()
        smart?.let { st -> scope.launch { runCatching { st.refreshState() } } }
        scope.launch { sonos.refresh() }
        if (isSmart) return
        airplay.ensure()
        // Opening the app: a session that has said nothing for 5 minutes may be showing old news.
        airplay.restartIfQuietSince(System.currentTimeMillis() - 5 * 60_000L)
        appleTv.nudge()
        tv.warmUp()
        refreshPowerStates()
    }

    /** Re-reads whether the TV is on and the Apple TV is awake. */
    fun refreshPowerStates() {
        smart?.let { st -> scope.launch { runCatching { st.refreshState() } } }
        tvPanel?.let { p -> scope.launch { p.refreshPower() } }
        if (isSmart) return
        if (dp.tvIp != null) scope.launch {
            // While it's on, ask the TV which input it's really on, so the remotes match the room.
            if (runCatching { tv.refreshPower() }.getOrNull() == true) {
                val now = runCatching { tv.currentInput() }.getOrNull()?.uppercase()?.filter { it.isLetterOrDigit() }
                if (now != null && now.matches(Regex("HDMI[1-4]"))) noteInput(_activeTvId.value, now)
            }
        }
        scope.launch { appleTv.refreshAwake() }
    }

    init {
        // Keep the on/off states current while anyone can see them (app open or notification running),
        // so a TV turned on with its own remote shows up as on here too.
        scope.launch {
            while (true) {
                delay(15_000)
                if (keepAlive || inForeground || tvIsRoku) refreshPowerStates()
                // Devices come and go (a TV unplugged, leaving the house): keep Play's state true.
                if (inForeground) { refreshHouse(); lookIfGone() }
            }
        }
    }

    init {
        // Music on the Sonos: asked often while you're looking, now and then for the notification,
        // and less and less while the speaker doesn't answer (you're out).
        scope.launch {
            var missed = 0
            while (true) {
                val seen = _musicPokes.value
                val room = _activeTvId.value
                val watching = inForeground
                if ((watching || keepAlive) && dp.sonosIp != null) {
                    missed = if (runCatching { sonos.lookForMusic() }.getOrDefault(false)) 0 else missed + 1
                    // Someone else's hand on the volume (the Spotify app) shows too.
                    if (watching && sonos.music.value != null && System.currentTimeMillis() - sonos.userChangedAt > 4000) sonos.levelNow()
                }
                val rest = when {
                    missed > 0 -> 10_000L * minOf(missed, 6)
                    !watching -> 15_000L
                    sonos.music.value != null -> 2_500L
                    else -> 4_000L
                }
                kotlinx.coroutines.withTimeoutOrNull(rest) {
                    kotlinx.coroutines.flow.combine(_musicPokes, _activeTvId) { p, r -> p to r }.first { it != seen to room }
                }
            }
        }
    }

    private fun watchNetwork() {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    delay(500) // let routes settle
                    // A Wi-Fi joined: a device that isn't where it was may just have a new address here.
                    lookedAt = 0L; looksInVain = 0; joinedWifi = true
                    wake()
                }
            }

            override fun onLost(network: Network) {
                refreshHouse(force = true)
                tv.disconnect()
                googleTv.disconnect()
                fireTv.disconnect()
                appleTv.networkLost()
                airplay.stop()
            }
        })
    }

    // -------------------------------------------------------------- remote

    /**
     * True when the remote page's device is off or asleep, so a button must not wake it: only the
     * power button and Play on a title turn things on (Ryan, Dec 15). Any Roku, Apple TV or Fire TV
     * button wakes the device (and the TV over HDMI-CEC), so the press is held back with a note.
     * Checks again first, so a stale "off" never swallows a press on a device that's on.
     */
    private suspend fun remoteAsleep(): Boolean {
        val st = smart
        // Said only when it really is off (below): on its way on, off and not answering read differently.
        fun sayAsleep() = say(when {
            _poweringOn.value -> "${activeName} is still turning on."
            notAnswering() && !gone(ignoreOff = false) -> "${activeName} is off. Press the power button to turn it on."
            notAnswering() -> "${activeName} isn't answering. Press the power button to try turning it on."
            else -> "${activeName} is off. Press the power button to turn it on."
        })
        tvPanel?.let { p ->
            // The Vizio or LG knows whether the TV is on, which a stick can't tell.
            if (p.isOn.value != false) return false
            p.refreshPower()
            if (p.isOn.value != false) return false
            Presses.missed(); sayAsleep()
            return true
        }
        if (isSmart && st != null) {
            if (st.isOn.value != false) return false
            // Asking again also catches a Roku player that was woken since (it says PowerOn after asleep).
            runCatching { st.refreshPower() }
            if (st.isOn.value != false) return false
            Presses.missed(); sayAsleep()
            return true
        }
        if (!hasAppleTv) return false
        if (appleTv.awake.value != false) return false
        runCatching { appleTv.refreshAwake() }
        if (appleTv.awake.value != false) return false
        Presses.missed(); say("The Apple TV is asleep. Press the power button to turn it on.")
        return true
    }

    /** The same for the TV remote page (the room's TV: Samsung, or a smart TV beside an Apple TV). */
    private suspend fun tvAsleep(): Boolean {
        val st = smart
        val on = if (st != null) st.isOn.value else if (dp.tvIp != null) tv.isOn.value else null
        if (on != false) return false
        val again = runCatching { if (st != null && !(st === roku && roku.isPlayer)) st.refreshPower() else if (st == null) tv.refreshPower() else on }.getOrNull()
        if (again != false) return false
        Presses.missed(); say("The TV is off. Press the power button to turn it on.")
        return true
    }

    fun press(button: AtvButton, fromLaunch: Boolean = false) {
        if (!fromLaunch) { launches.onPress(button); shuffle.touched() }
        if (button == AtvButton.HOME && !isSmart) appleTv.noteLeft(null)
        act {
            if (!fromLaunch && remoteAsleep()) return@act
            val st = smart; if (isSmart && st != null) st.press(button) else appleTv.withClient { it.press(button) }
        }
    }
    fun longPress(button: AtvButton) = act { if (remoteAsleep()) return@act; val st = smart; if (isSmart && st != null) st.longPress(button) else appleTv.withClient { it.longPress(button) } }
    /** Jumps to [ms] in what's playing (Apple TV, through AirPlay). */
    fun seekTo(ms: Long) { pending = Pending(paused = null, positionMs = ms); act { airplay.seek(ms / 1000.0) } }

    /**
     * What a button just did, shown right away (play/pause icon, position after a skip) until
     * the device confirms it or a few seconds pass.
     */
    private data class Pending(val paused: Boolean?, val positionMs: Long?, val at: Long = System.currentTimeMillis())
    @Volatile private var pending: Pending? = null
        set(v) { field = v; pokes.value++ }
    /** Bumped to refresh Now Playing at once instead of at the next poll. */
    private val pokes = kotlinx.coroutines.flow.MutableStateFlow(0)

    private fun NowPlaying.withPending(): NowPlaying {
        val p = pending ?: return this
        if (System.currentTimeMillis() - p.at > 4000) { pending = null; return this }
        return copy(
            paused = p.paused ?: paused,
            positionMs = p.positionMs ?: positionMs,
            positionAtMs = if (p.positionMs != null) p.at else positionAtMs,
        )
    }

    fun playPause() {
        // The TV is off and music is on: there's only one thing Play/Pause can mean.
        if (frontMusic.value != null) { musicToggle(); return }
        shuffle.touched()
        launches.onPress(AtvButton.PLAY_PAUSE)
        nowPlaying.value?.let { pending = Pending(paused = !it.paused, positionMs = it.positionNow()) }
        act { if (remoteAsleep()) return@act; val st = smart; if (isSmart && st != null) st.playPause() else appleTv.withClient { it.press(AtvButton.PLAY_PAUSE) } }
    }

    /** Pauses what's playing in the active room (play/pause, only when it's playing). */
    internal suspend fun pauseNow() {
        val np = nowPlaying.value ?: playingNow()
        if (np == null || np.paused) return
        pending = Pending(paused = true, positionMs = np.positionNow())
        val st = smart
        if (isSmart && st != null) st.playPause() else appleTv.withClient { it.press(AtvButton.PLAY_PAUSE) }
        pokes.value++
    }

    /** Moving what's playing to another room (see [RoomMove]). */
    val moves = RoomMove(this)
    /** What's on in the other rooms, for the house and the round button (see [Glances]). */
    val glances = Glances(this)

    fun skip(seconds: Int) {
        shuffle.touched()
        val np = nowPlaying.value
        val pos = np?.positionNow()
        if (!isSmart && np != null && np.canSeek && pos != null) {
            // Apple TV: jump to an exact time, which works in every app (the skip commands don't).
            val target = (pos + seconds * 1000L).coerceIn(0L, np.durationMs?.takeUnless { np.live } ?: Long.MAX_VALUE)
            pending = Pending(paused = null, positionMs = target)
            act { airplay.seek(target / 1000.0) }
            return
        }
        act {
            if (remoteAsleep()) return@act
            val st = smart
            if (isSmart && st != null) { st.skip(seconds > 0); return@act }
            appleTv.withClient { if (seconds > 0) it.media(AtvMediaCommand.NEXT) else it.media(AtvMediaCommand.PREVIOUS) }
        }
    }
    fun swipe(dx: Int, dy: Int) = act {
        if (remoteAsleep()) return@act
        val st = smart
        if (isSmart && st != null) {
            st.press(if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) (if (dx > 0) AtvButton.RIGHT else AtvButton.LEFT) else (if (dy > 0) AtvButton.DOWN else AtvButton.UP))
            return@act
        }
        appleTv.withClient { it.swipe(500, 500, 500 + dx, 500 + dy, 150) } }

    /**
     * Volume goes straight to the Sonos when it's set up (works on any TV input, even with the
     * Apple TV asleep). Otherwise it goes through the Apple TV, the same way the Siri remote and
     * the iPhone remote do: the Apple TV passes it on over HDMI to the TV and the soundbar.
     */
    /** Last volume change made from the app: when and which way. Drives the on-screen indicator. */
    val volumePulse = kotlinx.coroutines.flow.MutableStateFlow(0L to 0)

    /** The last volume or mute press, for the edge light. */
    val volumeMove = kotlinx.coroutines.flow.MutableStateFlow(VolumeMove())

    /**
     * What the TV itself says its volume is, in a room without a Sonos: a Google TV, or a Vizio or
     * LG beside a stick. A Roku, a Fire TV, and a TV reached through the Apple TV never say.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val tvSays: kotlinx.coroutines.flow.StateFlow<RoomVolume?> =
        _activeLinks.flatMapLatest { l ->
            kotlinx.coroutines.flow.combine(googleTv.volume, vizio.volume, lg.volume) { g, v, w ->
                when (tvPanel) { vizio -> v; lg -> w; else -> g.takeIf { tvIsGoogle } }.takeIf { l.dp.sonosIp == null }
            }
        }.stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)

    /**
     * A level that stayed put while you changed the volume (room to level): a streaming stick or a TV with
     * the sound on a soundbar names one that isn't what you hear. Believed again once it moves.
     */
    private val stuckAt = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, Int>?>(null)

    /** The active room's volume when it's known: the Sonos's, or else the TV's own. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val roomVolume: kotlinx.coroutines.flow.StateFlow<RoomVolume?> =
        _activeLinks.flatMapLatest { l ->
            kotlinx.coroutines.flow.combine(l.sonos.volume, l.sonos.muted, tvSays, stuckAt) { level, muted, tv, stuck ->
                if (l.dp.sonosIp != null) level?.let { RoomVolume(it, muted) }
                else tv?.takeIf { stuck != l.id to it.level }
            }
        }.stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)

    /** The Sonos after a press that went over HDMI, and a Vizio after any: neither announces a change. */
    private val volumeLook = VolumeLook(scope) { if (dp.sonosIp != null) sonos.refresh() else tvPanel?.refreshVolume() }

    fun volume(steps: Int) = pressVolume(steps) { sendVolume(steps) }

    private fun pressVolume(steps: Int, send: suspend () -> Unit) {
        volumePulse.value = System.currentTimeMillis() to steps
        val move = volumeMove.updateAndGet { it.then(steps, _activeTvId.value, System.currentTimeMillis()) }
        val before = tvSays.value
        act {
            telling(move, send)
            if (dp.sonosIp == null) { volumeLook.soon(); checkItMoves(steps, before) }
        }
    }

    /** Runs what [move] sends, and lets the edge light know whether it got there. */
    private suspend fun telling(move: VolumeMove, send: suspend () -> Unit) {
        try {
            send()
            volumeMove.update { if (it.missed && it.room == move.room) it.copy(missed = false) else it }
        } catch (e: Throwable) {
            if (e !is kotlinx.coroutines.CancellationException) volumeMove.update { if (it.room == move.room) it.copy(missed = true, n = 0, at = System.currentTimeMillis()) else it }
            throw e
        }
    }

    private var moveCheck: kotlinx.coroutines.Job? = null

    /** The TV took the press: a level it names that doesn't move now isn't the one you hear (see [stuckAt]). */
    private fun checkItMoves(steps: Int, before: RoomVolume?) {
        // Off, muted, or already at the end: it has every reason to stay.
        if (before == null || before.muted || activeOn.value == false) return
        if (if (steps > 0) before.level >= before.max else before.level <= 0) return
        if (moveCheck?.isActive == true) return
        val room = _activeTvId.value
        moveCheck = scope.launch {
            val moved = kotlinx.coroutines.withTimeoutOrNull(2_500) { tvSays.first { it != before } } != null
            if (!moved && room == _activeTvId.value) stuckAt.value = room to before.level
        }
    }

    private suspend fun sendVolume(steps: Int) {
        shuffle.touched()
        if (dp.sonosIp != null) {
            // Ask first: a volume press could wake an Apple TV that went to sleep on its own.
            if (hasAppleTv && !isSmart) appleTv.refreshAwake()
            // Watching the Apple TV: go over HDMI like the Siri remote (see sonosViaHdmi). Else Wi-Fi.
            if (sonosViaHdmi() && runCatching { appleTvVolume(steps) }.isSuccess) {
                volumeLook.soon()
                return
            }
            sonos.change(steps); return
        }
        val n = kotlin.math.abs(steps)
        when {
            panelTv -> tvPanel?.let { p -> repeat(n) { p.volumeStep(steps > 0) } }
            isSmart -> repeat(n) { smart?.volumeStep(steps > 0) }
            // A Roku with an Apple TV in the room: the Roku changes the TV's volume directly,
            // unless its volume test said it can't (then the Apple TV tries over HDMI).
            tvIsRoku && roku.entry?.cecVolume != false -> repeat(n) { roku.volumeStep(steps > 0) }
            hasAppleTv -> appleTv.withClient { atv -> repeat(n) { atv.press(if (steps > 0) AtvButton.VOLUME_UP else AtvButton.VOLUME_DOWN) } }
            dp.tvIp != null -> repeat(n) { tv.key(if (steps > 0) "KEY_VOLUP" else "KEY_VOLDOWN") }
            else -> throw IOException("Nothing in ${activeName} controls volume yet.")
        }
    }

    /** Where the slider is, and the presses on their way there (see [volumeTo]). */
    @Volatile private var slideTo = 0
    private var sliding: kotlinx.coroutines.Job? = null

    /**
     * The volume slider (rooms with a Sonos): goes to [level] as you drag. It takes the same route
     * as the volume buttons (see [sonosViaHdmi]): straight to the Sonos, or while you watch the
     * Apple TV as presses over HDMI, so the TV's own idea of the volume moves along and the next
     * press on a remote doesn't jump back.
     */
    fun volumeTo(level: Int) {
        val l = activeLinks.value
        if (l.dp.sonosIp == null) { slideTv(level); return }
        val to = level.coerceIn(0, 100)
        if (!sonosViaHdmi()) {
            l.sonos.set(to)
            // Like the buttons: turning it up unmutes.
            if (to > 0 && l.sonos.muted.value) act { l.sonos.setMuted(false) }
            return
        }
        slideTo = to
        val from = l.sonos.volume.value ?: to
        l.sonos.show(to)
        if (sliding?.isActive == true) return
        sliding = scope.launch {
            var at = from
            val sent = runCatching {
                while (true) {
                    val gap = slideTo - at
                    if (gap == 0) { delay(500); if (slideTo == at) break else continue }
                    val n = gap.coerceIn(-4, 4)
                    l.appleTv.withClient { atv -> repeat(kotlin.math.abs(n)) { atv.press(if (n > 0) AtvButton.VOLUME_UP else AtvButton.VOLUME_DOWN) } }
                    at += n
                }
                // Where it really ended up, and the last bit if presses count for more or less than one.
                val now = l.sonos.levelNow()
                if (now != null && kotlin.math.abs(now - slideTo) > 1) stepSonosOverHdmi(l, slideTo) { }
            }
            if (sent.isFailure) l.sonos.set(slideTo)
        }
    }

    /**
     * The slider on a TV that says its level: straight there on an LG, and by presses on the others. It
     * goes by what the TV says after each few, so it can't run past where you let go.
     */
    private fun slideTv(level: Int) {
        slideTo = level.coerceIn(0, roomVolume.value?.max ?: return)
        if (sliding?.isActive == true) return
        val room = _activeTvId.value
        sliding = scope.launch {
            var turns = 0
            var last = 0
            while (room == _activeTvId.value) {
                val now = roomVolume.value ?: break
                val to = slideTo
                val gap = to - now.level
                if (gap == 0) { delay(400); if (slideTo == roomVolume.value?.level) break else { turns = 0; last = 0; continue } }
                val way = if (gap > 0) 1 else -1
                if (last == -way) turns++
                // A TV that moves two at a time can't land on every number: near enough.
                if (turns > 2) break
                last = way
                if (tvPanel?.setVolume(to) != true) {
                    val st: suspend () -> Unit = { tvPanel?.volumeStep(way > 0) ?: smart?.volumeStep(way > 0) }
                    repeat(if (turns > 0) 1 else kotlin.math.abs(gap).coerceAtMost(4)) { st() }
                }
                volumeLook.soon()
                kotlinx.coroutines.withTimeoutOrNull(2_000) { roomVolume.first { it?.level != now.level } } ?: break
                // The rest of those presses, still on their way.
                while (true) { val v = roomVolume.value; kotlinx.coroutines.withTimeoutOrNull(300) { roomVolume.first { it?.level != v?.level } } ?: break }
                if (slideTo != to) { turns = 0; last = 0 }
            }
        }
    }

    private suspend fun appleTvVolume(steps: Int) = appleTv.withClient { atv ->
        repeat(kotlin.math.abs(steps)) { atv.press(if (steps > 0) AtvButton.VOLUME_UP else AtvButton.VOLUME_DOWN) }
    }

    /**
     * Whether app volume for a Sonos should go through the Apple TV over HDMI instead of
     * straight to the Sonos over Wi-Fi.
     *
     * After the TV comes on (however it was turned on), the HDMI chain from the TV to the
     * Sonos starts silent, and only a volume press that travels over HDMI wakes it: the Siri or
     * Samsung remote does that, a Wi-Fi volume change to the Sonos doesn't (its level moves on
     * screen but there's still no sound). So while you're watching the Apple TV, the app's
     * volume takes the same HDMI route as the Siri remote. On another input, or with the Apple
     * TV asleep, it goes straight to the Sonos as before. Only rooms with a Sonos and an Apple TV.
     */
    private fun sonosViaHdmi(): Boolean {
        if (dp.sonosIp == null || !hasAppleTv || isSmart) return false
        if (appleTv.awake.value != true) return false
        // Its own music has the speaker, not the TV: the TV's idea of the volume isn't in play.
        if (sonos.music.value?.paused == false && nowPlaying.value?.paused != false) return false
        val input = _roomInput.value[_activeTvId.value]
        return input == null || input == dp.appleTvInput
    }

    /**
     * Right after the app turns things on: one volume-up through the Apple TV over HDMI, so
     * there's sound without having to press volume first, then the Sonos goes to the room's
     * start volume (Settings), or back to the level it had. Only rooms with a Sonos; the HDMI
     * press only with an Apple TV.
     *
     * The level is reached with HDMI presses where there's an Apple TV (stepSonosOverHdmi), over
     * Wi-Fi otherwise. Setting the level once wasn't enough (Ryan, Dec 13: it only sometimes held). While the TV
     * and Sonos finish their HDMI handshake, which can take many seconds after the picture is
     * up, the Sonos can be set to another level or muted over HDMI. So after setting it, the
     * Sonos is watched for [START_GUARD_MS] and the level is put back if it drops below the
     * start volume or mutes, unless you change the volume yourself in that time. Each run is
     * logged under the setting in Settings, so a miss shows what happened.
     */
    private suspend fun wakeSoundbarOverHdmi() {
        val l = _activeLinks.value
        if (l.dp.sonosIp == null) return
        val begun = System.currentTimeMillis()
        val start = l.dp.startVolume
        val before = if (start == null) l.sonos.levelNow() else null
        val log = StringBuilder()
        fun note(s: String) { log.append(clock()).append(' ').append(s).append('\n'); saveStartLog(l.dp, log) }
        note(if (start != null) "Start volume $start" else "Restore volume ${before ?: "?"}")
        if (l.dp.atvCredentials != null) {
            delay(2500) // let the Apple TV's HDMI announcement settle first
            val woke = runCatching { l.appleTv.withClient { it.press(AtvButton.VOLUME_UP) } }
            note(if (woke.isSuccess) "HDMI volume press sent" else "HDMI volume press failed: ${woke.exceptionOrNull()?.message}")
            if (woke.isFailure && start == null) { saveStartLog(l.dp, log); return }
            delay(1500)
        }
        val target = start ?: before?.takeIf { it > 0 }
        if (target == null) { l.sonos.refresh(); note("Nothing to set"); saveStartLog(l.dp, log); return }

        suspend fun apply(why: String) {
            // Over HDMI first, so the TV's own idea of the volume moves with the Sonos (see stepSonosOverHdmi).
            if (l.dp.atvCredentials != null) {
                val got = runCatching { stepSonosOverHdmi(l, target, ::note) }.getOrNull()
                if (got != null) { note("Stepped to $got over HDMI ($why)"); return }
            }
            val r = runCatching { l.sonos.setNow(target); if (l.sonos.mutedNow() == true) l.sonos.setMuted(false) }
            note(if (r.isSuccess) "Set $target over Wi-Fi ($why)" else "Set $target failed ($why): ${r.exceptionOrNull()?.message}")
        }
        apply("first")
        // Watch for the TV's own volume sync overriding it; stop as soon as you touch the volume.
        var fixes = 0
        while (System.currentTimeMillis() - begun < START_GUARD_MS && fixes < 4) {
            delay(2000)
            if (volumePulse.value.first > begun || l.sonos.userChangedAt > begun) { note("You changed the volume, stopped watching"); break }
            val now = l.sonos.levelNow() ?: continue
            val muted = l.sonos.mutedNow() == true
            if (now < target - 1 || muted) { fixes++; apply("Sonos went to $now${if (muted) ", muted" else ""}") }
        }
        note("Done, Sonos at ${l.sonos.levelNow() ?: "?"}")
        saveStartLog(l.dp, log)
    }

    // Long enough to cover Play from off, where the app's sound only starts well after power-on.
    private val START_GUARD_MS = 120_000L

    /**
     * Moves the Sonos to [target] with volume presses through the Apple TV over HDMI, reading the
     * Sonos after each press, and returns where it ended up (null if HDMI presses don't move it).
     *
     * Why not just set the level over Wi-Fi: the TV keeps its own volume for the soundbar and
     * after power-on that's silent (0 or muted). A Wi-Fi set changes the number the Sonos reports
     * but the sound stays off, and the next HDMI volume press puts the Sonos back to the TV's
     * value (Ryan, Dec 15: app said 27, no sound, first press showed 0). Stepping over HDMI moves
     * the TV's value and the Sonos together, the same as holding volume up on the Siri remote.
     */
    private suspend fun stepSonosOverHdmi(l: RoomLinks, target: Int, note: (String) -> Unit): Int? {
        var now = l.sonos.levelNow() ?: return null
        // First make sure the TV is taking HDMI volume presses and the Sonos shows the TV's value.
        // Without this, a Sonos already at the target (left there by last time) got no presses at
        // all, so the TV stayed at its silent 0 while the app showed the right number; the next
        // press then snapped the Sonos to 0 (Ryan, Dec 27: showed 28, no sound, then 0). One
        // volume-down press is sent until the Sonos level changes, which proves the TV took it.
        val pre = now
        var synced = false
        for (attempt in 1..8) {
            l.appleTv.withClient { it.press(AtvButton.VOLUME_DOWN) }
            val until = System.currentTimeMillis() + 3000
            while (System.currentTimeMillis() < until) {
                delay(300)
                val r = l.sonos.levelNow() ?: return null
                if (r != pre) { now = r; synced = true; break }
            }
            if (synced) break
        }
        if (!synced) { note("The TV isn't taking HDMI volume presses yet (Sonos stays at $pre)"); return null }
        delay(600)
        now = l.sonos.levelNow() ?: return null
        note("TV and Sonos in step at $now")
        var presses = 0
        var stuck = 0
        var lastDir = 0
        while (presses < 80) {
            val diff = target - now
            if (kotlin.math.abs(diff) <= 1) break
            val dir = if (diff > 0) 1 else -1
            if (lastDir != 0 && dir != lastDir && kotlin.math.abs(diff) <= 2) break // one step would overshoot
            val batch = if (kotlin.math.abs(diff) > 8) 3 else 1
            l.appleTv.withClient { atv -> repeat(batch) { atv.press(if (dir > 0) AtvButton.VOLUME_UP else AtvButton.VOLUME_DOWN) } }
            presses += batch; lastDir = dir
            delay(400)
            val read = l.sonos.levelNow() ?: return null
            if (read == now) { if (++stuck >= 4) { note("HDMI presses aren't moving the Sonos (at $now)"); return null } } else stuck = 0
            now = read
        }
        return now
    }

    private fun clock() = java.text.SimpleDateFormat("h:mm:ss a", java.util.Locale.US).format(java.util.Date())
    private fun saveStartLog(dp: DevicePrefs, log: CharSequence) { dp.startVolumeLog = log.toString().trimEnd() }

    fun toggleMute() {
        val move = volumeMove.updateAndGet { VolumeMove(it.id + 1, System.currentTimeMillis(), _activeTvId.value, mute = true) }
        act {
            telling(move) {
                when {
                    dp.sonosIp != null -> sonos.toggleMute()
                    panelTv -> tvPanel?.mute()
                    tvIsSmart -> smart?.mute()
                    dp.tvIp != null -> tv.key("KEY_MUTE")
                    else -> throw IOException("Mute needs a Sonos or a TV set up in this room.")
                }
            }
            if (panelTv) volumeLook.soon()
        }
    }

    // --------------------------------------------------------------- power

    /** Turns the room's TV on (if it isn't) and goes to [input]; quietly nothing without a TV of ours. */
    private suspend fun tvOnAndTo(input: String, throwIfOff: Boolean) {
        when {
            // The Apple TV turns the TV on and switches to itself over HDMI; waking the Fire TV would steal the screen.
            tvIsFire && hasAppleTv -> return
            tvIsSmart -> { ensureSmartOn(); smart?.goTo(input) }
            dp.tvIp != null -> {
                settleAfterOff(_activeTvId.value)
                if (tv.refreshPower() != true) {
                    tv.powerOn()
                    if (!tv.waitUntilAwake()) {
                        if (throwIfOff) throw IOException("The TV didn't turn on. Check that it's on the network.")
                        return
                    }
                    delay(1500) // the TV ignores input changes for a moment after waking
                }
                tv.setInput(input)
            }
            else -> return
        }
        noteInput(_activeTvId.value, input)
    }

    /**
     * The last time you turned things on or off from the app, in which room and for what: "all"
     * (the room's power button, the pad), "tv" (the TV's own remote) or "atv". The remote holds
     * its look steady in that direction for a moment, so a device that reports on/off/on while it
     * wakes or sleeps doesn't make the pad hop back and forth, and plays its power animations
     * only for these (not when you just switch to a remote that's already off).
     */
    data class PowerIntent(val on: Boolean, val room: String, val scope: String, val at: Long = System.currentTimeMillis())
    private val _powerIntent = kotlinx.coroutines.flow.MutableStateFlow<PowerIntent?>(null)
    val powerIntent: kotlinx.coroutines.flow.StateFlow<PowerIntent?> = _powerIntent
    private fun notePowerIntent(on: Boolean, scope: String) { _powerIntent.value = PowerIntent(on, _activeTvId.value, scope) }

    private val _poweringOn = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Turning on from here: true until the devices themselves say they're on, or it's clear they won't. */
    val poweringOn: kotlinx.coroutines.flow.StateFlow<Boolean> = _poweringOn
    private val _poweringOff = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** The same for turning off. */
    val poweringOff: kotlinx.coroutines.flow.StateFlow<Boolean> = _poweringOff
    /** Bumped by every power press: an older one still waiting for its answer then gives way. */
    private val powerTurn = java.util.concurrent.atomic.AtomicInteger()
    /** When each room was last told to turn off, until it's told to turn on again. */
    private val offSentAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Play is turning the room on (Turn on & resume): "Turning on…" until the devices say they're on, or 30 s. */
    private fun notePoweringOn() {
        val turn = powerTurn.incrementAndGet()
        _poweringOn.value = true; _poweringOff.value = false
        val room = _activeTvId.value
        scope.launch {
            kotlinx.coroutines.withTimeoutOrNull(30_000) {
                kotlinx.coroutines.flow.combine(activeOn, appleTv.awake, _activeTvId) { on, atv, r -> on == true && (!hasAppleTv || atv == true) || r != room }.first { it }
            }
            if (powerTurn.get() == turn) _poweringOn.value = false
        }
    }

    /** Whether [scope] ("tv" or "atv") is being turned off right now. */
    fun turningOff(scope: String): Boolean = _poweringOff.value && _powerIntent.value.let { it != null && (it.scope == "all" || it.scope == scope) }

    /**
     * The room's player is a stick or box that can't see its TV, and no Vizio or LG is paired to
     * say. The app then knows only whether the stick is awake, and must not claim more.
     */
    val tvUnseen: Boolean get() = isSmart && tvPanel == null && smart?.cantSeeTv == true

    /**
     * One way on or off for every device: send it, then believe only what the device answers. Until
     * then the remote says "Turning on…" (or off); no answer to that effect and it's sent once
     * more; still nothing and it says so, and the status goes back to what the device last said.
     */
    private fun power(on: Boolean, what: String, quietly: Boolean = false, send: suspend () -> Unit) {
        val room = _activeTvId.value
        val turn = powerTurn.incrementAndGet()
        notePowerIntent(on, what)
        _poweringOn.value = on; _poweringOff.value = !on
        fun mine() = powerTurn.get() == turn && _activeTvId.value == room
        act {
            try {
                val quick = on && settleAfterOff(room)
                if (!mine()) return@act
                send()
                if (!sawPower(on, what, FIRST_POWER_MS, ::mine)) {
                    if (!mine()) return@act
                    send()
                    if (!sawPower(on, what, SECOND_POWER_MS, ::mine)) {
                        if (!mine()) return@act
                        throw IOException(powerFailed(on, what))
                    }
                }
                if (on && what != "atv" && tvUnseen && mine()) scope.launch { afterStickOn(System.currentTimeMillis(), quick, quietly, ::mine) }
            } catch (e: Throwable) {
                // It didn't happen: the pad mustn't hold on to it.
                if (mine()) _powerIntent.value = null
                throw e
            } finally {
                if (powerTurn.get() == turn) { _poweringOn.value = false; _poweringOff.value = false }
            }
        }
    }

    private fun powerFailed(on: Boolean, what: String): String {
        val name = when { what == "atv" -> "The Apple TV"; what == "tv" && hasAppleTv -> "The TV"
            hasAppleTv && hasTv && activeOn.value == on -> "The Apple TV"; else -> activeName }
        return if (on) "$name didn't turn on. Tried twice. Check that it's plugged in and on this Wi-Fi."
            else "$name didn't turn off. Tried twice."
    }

    /** Asks the devices until they say they're [on] (or off), for up to [ms]. Switching rooms or another press ends it. */
    private suspend fun sawPower(on: Boolean, what: String, ms: Long, mine: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (mine()) {
            // The last look can't be an answer kept from before: it's asked on a fresh connection.
            val last = System.currentTimeMillis() >= end
            if (saysPower(on, what, fresh = last)) return true
            if (last) return false
            delay(700)
        }
        return true
    }

    /** Whether what was turned on (or off) now says it's [on]. A TV that left the network after "off" is off. */
    private suspend fun saysPower(on: Boolean, what: String, fresh: Boolean): Boolean {
        val st = smart
        val p = tvPanel
        // Turning on beside an Apple TV, a Fire TV is left alone (see tvOnAndTo).
        val skipTv = what == "atv" || (what == "all" && on && tvIsFire && hasAppleTv)
        val tvSays: Boolean? = when {
            skipTv -> on
            p != null -> { runCatching { st?.refreshState() }; runCatching { p.refreshPower() }.getOrNull() ?: false }
            st != null -> runCatching { if (fresh) st.askPower() else st.refreshPower() }.getOrNull() ?: false
            dp.tvIp != null -> runCatching { tv.refreshPower() }.getOrNull() ?: false
            else -> on
        }
        if (tvSays != on) return false
        if (what == "tv" || !hasAppleTv) return true
        appleTv.refreshAwake()
        // An Apple TV that can't say doesn't hold it up.
        return appleTv.awake.value != !on
    }

    /** Lets the Apple TV itself say it's awake: asked until it does (a woken one takes a second or two). */
    private fun appleTvSays(on: Boolean) {
        val atv = appleTv
        scope.launch {
            val end = System.currentTimeMillis() + 8000
            do { atv.refreshAwake(); if (atv.awake.value == on) return@launch; delay(700) } while (System.currentTimeMillis() < end)
        }
    }

    /**
     * Turned off a moment ago: a TV still shutting down misses a wake sent over HDMI-CEC, and one
     * sent over the network can be undone by the rest of the shutdown. So wait until it has said
     * it's off and had time to finish. True when it had to wait.
     */
    private suspend fun settleAfterOff(room: String): Boolean {
        val at = offSentAt.remove(room) ?: return false
        fun since() = System.currentTimeMillis() - at
        if (since() > SETTLE_CAP_MS) return false
        val stick = isSmart && smart?.cantSeeTv == true
        val least = if (stick || (hasAppleTv && !tvIsSmart && dp.tvIp == null)) CEC_SETTLE_MS else SETTLE_MS
        while (since() < SETTLE_CAP_MS && _activeTvId.value == room) {
            if (since() >= least && saysPower(false, if (hasTv) "tv" else "atv", fresh = false)) break
            delay(300)
        }
        return true
    }

    /**
     * A stick is awake, but only you can see whether its TV came on. After a quick off and on it's
     * woken once more, in case the TV was still shutting down (never over something you did
     * meanwhile). Then the question, with a way to turn the TV on without turning anything off first.
     */
    private suspend fun afterStickOn(wokenAt: Long, quick: Boolean, quietly: Boolean, mine: () -> Boolean) {
        val st = smart ?: return
        fun untouched() = mine() && st.usedAt <= wokenAt && nowPlaying.value?.paused != false
        delay(STICK_AGAIN_MS)
        if (!untouched()) return
        if (quick) { runCatching { st.wakeAgain(byHand = false) }; delay(1500) }
        if (mine() && !quietly && inForeground && nowPlaying.value?.paused != false) offer(Offer("TV still off?", "Turn on again") { wakeTvAgain() })
    }

    /** You say the TV behind the stick is still off: wake it again, without turning anything off first. */
    fun wakeTvAgain() = power(true, "all") { smart?.wakeAgain(byHand = true) }

    /** Everything on: the Apple TV (if any) and the TV, switched to the Apple TV's input. */
    fun allOn(): Unit = power(true, "all") { allOnNow() }
    private suspend fun allOnNow() {
        val st = smart
        if (panelTv && st != null) { panelAndStickOn(st); return }
        if (isSmart && st != null) { st.powerOn(); return }
        val wasOn = activeOn.value == true
        // TV first, then the Apple TV (see wakeAppleTvAfterTv for why the order matters).
        val tvResult = runCatching { tvOnAndTo(dp.appleTvInput, throwIfOff = true) }
        val atv = runCatching { wakeAppleTvAfterTv() }
        // A TV the network couldn't turn on still comes on over HDMI when the Apple TV wakes.
        if (atv.isFailure) tvResult.getOrThrow()
        atv.getOrThrow()
        scope.launch {
            if (!wasOn) wakeSoundbarOverHdmi()
            else if (dp.sonosIp != null) saveStartLog(dp, "${clock()} Skipped: the TV already looked on")
            sonos.refresh()
        }
    }

    fun allOff() { shuffle.end(); power(false, "all") { allOffNow() } }

    /**
     * A Vizio or LG beside a stick: the TV on over the network, then the stick woken, which also
     * switches the TV to it over HDMI-CEC. The stick is woken even if the TV didn't answer
     * (CEC may still turn the TV on); the TV's error is shown after.
     */
    private suspend fun panelAndStickOn(st: SmartTv) {
        val p = tvPanel ?: return st.powerOn()
        val tvOn = runCatching { p.powerOn() }
        st.powerOn()
        tvOn.getOrThrow()
    }

    /** The stick to sleep (it may not, which is fine), then the Vizio or LG off over the network. */
    private suspend fun panelAndStickOff(st: SmartTv) {
        val p = tvPanel ?: return st.powerOff()
        runCatching { st.powerOff() }
        p.powerOff()
    }

    /** [allOff], waited for (a move to another room turns the old room off before going on). */
    internal suspend fun allOffNow() {
        val st = smart
        offSentAt[_activeTvId.value] = System.currentTimeMillis()
        if (panelTv && st != null) { panelAndStickOff(st); return }
        if (isSmart && st != null) { st.powerOff(); return }
        atvOffAt = System.currentTimeMillis()
        val atv = runCatching { appleTv.withClient { it.sleep() } }
        when {
            st != null -> st.powerOff()
            dp.tvIp != null -> tv.powerOff()
        }
        atv.getOrThrow()
    }

    /** Turns the TV on (if needed) and goes to [input]. Wakes the Apple TV too if that's its input. */
    fun tvOnTo(input: String) = act {
        noteInput(_activeTvId.value, input)
        if (hasAppleTv && input == dp.appleTvInput) scope.launch { if (runCatching { appleTv.withClient { it.wake() } }.isSuccess) appleTvSays(true) }
        smart?.let { st ->
            ensureSmartOn()
            st.goTo(input)
            return@act
        }
        tvOnAndTo(input, throwIfOff = true)
    }

    fun tvInput(input: String) = act { noteInput(_activeTvId.value, input); smart?.goTo(input) ?: tv.setInput(input) }
    fun tvKey(key: String) = act {
        // Power and volume never wake a sleeping device by themselves; every other key would.
        if (key != "KEY_POWER" && key != "KEY_VOLUP" && key != "KEY_VOLDOWN" && key != "KEY_MUTE" &&
            (if (isSmart) remoteAsleep() else tvAsleep())) return@act
        tvPanel?.let { p ->
            when (key) {
                "KEY_POWER" -> { smart?.let { panelAndStickOff(it) }; return@act }
                "KEY_VOLUP", "KEY_VOLDOWN" -> { p.volumeStep(key == "KEY_VOLUP"); return@act }
                "KEY_MUTE" -> { p.mute(); return@act }
                else -> Unit
            }
        }
        smart?.tvKey(key) ?: tv.key(key)
    }
    /** Types [text] into the search box open on the room's Roku or Fire TV. */
    /** Types [text] into the search box that's open on the Apple TV, replacing what's there. */
    fun typeOnAppleTv(text: String) = act { appleTv.withClient { it.typeText(text) } }

    fun typeOnTv(text: String) = act { if (remoteAsleep()) return@act; smart?.typeText(text) }

    /** Volume from the TV remote page: the Sonos if there is one, otherwise the TV's own volume keys. */
    fun tvVolume(steps: Int) =
        pressVolume(steps) {
            if (dp.sonosIp != null) sonos.change(steps)
            else if (panelTv) tvPanel?.let { p -> repeat(kotlin.math.abs(steps)) { p.volumeStep(steps > 0) } }
            else if (tvIsSmart) repeat(kotlin.math.abs(steps)) { smart?.volumeStep(steps > 0) }
            else repeat(kotlin.math.abs(steps)) { tv.key(if (steps > 0) "KEY_VOLUP" else "KEY_VOLDOWN") }
        }
    fun tvPower(on: Boolean) = power(on, "tv") {
        if (!on) offSentAt[_activeTvId.value] = System.currentTimeMillis()
        val st = smart
        when {
            st != null && panelTv -> if (on) panelAndStickOn(st) else panelAndStickOff(st)
            st != null -> if (on) st.powerOn() else st.powerOff()
            else -> if (on) tv.powerOn() else tv.powerOff()
        }
    }
    fun appleTvPower(on: Boolean) = power(on, "atv") {
        if (!on) atvOffAt = System.currentTimeMillis()
        appleTv.withClient { if (on) it.wake() else it.sleep() }
    }

    // ------------------------------------------------------- finding devices

    private val _looking = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** The app is looking through the Wi-Fi for this room's devices. */
    val looking: kotlinx.coroutines.flow.StateFlow<Boolean> = _looking
    @Volatile private var lookedAt = 0L
    @Volatile private var looksInVain = 0
    @Volatile private var joinedWifi = false

    /** What the phone itself can tell about why [what] doesn't answer (another network, no Wi-Fi), or null. */
    internal fun whyApart(what: String, ip: String?): String? {
        ip ?: return null
        val me = runCatching { discovery.myIpv4() }.getOrNull()
        return HomeWifi.apart(what, ip, me?.address?.hostAddress, me?.prefixLength ?: 24)
    }

    /** The room's Roku, Google TV, Fire TV, Vizio, LG or Samsung doesn't answer at its last address. */
    fun notAnswering(): Boolean = gone(ignoreOff = true)

    /** [notAnswering]; unless [ignoreOff], a TV that said it was off first doesn't count: it left the network as it should. */
    private fun gone(ignoreOff: Boolean): Boolean {
        val off = !ignoreOff && dp.tvSaidOff
        val st = smart
        if (st != null && st.status.value == LinkStatus.OFFLINE && !(off && !st.cantSeeTv)) return true
        if (tvPanel?.status?.value == LinkStatus.OFFLINE && !off) return true
        return st == null && dp.tvIp != null && tv.answers.value == false && !off
    }

    /** Once the room has had time to answer, looks for what didn't. */
    private fun lookSoon() { scope.launch { delay(4000); lookIfGone() } }

    /**
     * Looks for this room's devices when one isn't answering: at once the first time and on
     * joining a Wi-Fi, then less and less often, and only while the app is on screen.
     */
    private suspend fun lookIfGone() {
        if (!inForeground || _poweringOn.value || _poweringOff.value) return
        if (!gone(ignoreOff = joinedWifi)) { if (!notAnswering()) looksInVain = 0; joinedWifi = false; return }
        val rest = listOf(0L, 60_000L, 120_000L, 300_000L).let { it[looksInVain.coerceAtMost(it.lastIndex)] }
        if (System.currentTimeMillis() - lookedAt < rest) return
        joinedWifi = false
        lookForDevices(byHand = false)
    }

    /** Look again: searches the Wi-Fi for everything in this room, and says what it found. */
    fun lookAgain() { scope.launch { lookForDevices(byHand = true) } }

    internal suspend fun lookForDevices(byHand: Boolean) {
        if (!_looking.compareAndSet(expect = false, update = true)) return
        val room = _activeTvId.value
        val seen: List<Pair<String, Boolean>>
        var before: String? = null
        try {
            // How things stand before the search, which may well end it (a sleepy Wi-Fi wakes up).
            if (notAnswering()) before = runCatching { HomeWifi.report(app, probeTargets(room)) }.getOrNull()
            val st = smart; val p = tvPanel; val l = _activeLinks.value
            seen = coroutineScope {
                val others = async { runCatching { findOtherRooms(room) } }
                listOfNotNull(
                    st?.let { async { it.kindName to it.look(byHand) } },
                    p?.let { async { it.brand to it.look() } },
                    if (st == null && dp.tvIp != null) async { "TV" to l.tv.look() } else null,
                    if (hasAppleTv) async { l.appleTv.refreshAwake(); "Apple TV" to (l.appleTv.status.value == LinkStatus.CONNECTED) } else null,
                    if (dp.sonosIp != null) async { l.sonos.refresh(); "Sonos" to (l.sonos.status.value == LinkStatus.CONNECTED) } else null,
                ).awaitAll().also { others.await() }
            }
            runCatching { findHouseHere() }
        } finally {
            lookedAt = System.currentTimeMillis()
            _looking.value = false
        }
        looksInVain = if (seen.all { it.second }) 0 else looksInVain + 1
        before?.let {
            val at = java.text.SimpleDateFormat("MMM d, h:mm:ss a", java.util.Locale.US).format(java.util.Date())
            prefs.connectionLog = listOf("$at, ${roomName(room)}\n$it\n${lookWords(seen).first}") + prefs.connectionLog
        }
        if (byHand && _activeTvId.value == room) {
            val (msg, bad) = lookWords(seen)
            if (bad) errorTexts += msg
            _messages.tryEmit(msg)
        }
    }

    /**
     * The other rooms' Rokus and Samsungs that moved too (a router that gave one a new address
     * usually did it to all): found by serial number or MAC, so never another house's TV.
     */
    private suspend fun findOtherRooms(active: String) = coroutineScope {
        val rokus = prefs.extraTvs.filter { it.id != active && it.kind == "roku" && it.serial != null }
        val samsungs = allTvs().map { it.first }.filter { it != active }.map { prefs.devices(it) }.filter { it.tvIp != null && it.tvMac != null }
        if (rokus.isNotEmpty()) launch {
            val found = runCatching { discovery.rokus() }.getOrDefault(emptyList())
            for (e in rokus) found.firstOrNull { it.info.serial == e.serial && it.ip != e.ip }?.let { f -> prefs.updateTv(e.id) { it.copy(ip = f.ip) } }
        }
        if (samsungs.isNotEmpty()) launch {
            val found = runCatching { discovery.samsungTvs() }.getOrDefault(emptyList())
            for (d in samsungs) found.firstOrNull { it.mac.equals(d.tvMac, ignoreCase = true) && it.ip != d.tvIp }?.let { d.tvIp = it.ip }
        }
    }

    // ---------------------------------------------------------- watching

    suspend fun installedApps(refresh: Boolean = false): Map<String, String> {
        if (isRoku) return roku.apps(refresh)
        if (isGoogleTv) return GoogleTvLinks.appLinks.keys.filter { it != "hulu" }
            .associate { id -> "gtv:$id" to (Services.byApiId(id)?.displayName ?: id) }
        if (isFireTv) return fireTv.userApps().mapKeys { "ftv:" + it.key }
        if (!refresh && dp.cachedApps.isNotEmpty()) return dp.cachedApps
        return appleTv.withClient { it.appList() }.also { dp.cachedApps = it }
    }

    /** Opens a streaming app on the Apple TV, making sure the TV is on the Apple TV first. */
    fun launchService(service: StreamingService) = act {
        if (isRoku) {
            ensureSmartOn()
            val id = RokuLinks.resolveApp(service, runCatching { roku.apps() }.getOrDefault(emptyMap()))
                ?: RokuLinks.resolveApp(service, roku.apps(refresh = true))
                ?: throw IOException("${service.displayName} isn't installed on ${activeName}")
            roku.launch(id)
            return@act
        }
        if (isFireTv) {
            ensureSmartOn()
            try { fireTv.launchService(service.apiId) } catch (e: IOException) {
                throw IOException("${service.displayName}: ${e.message}", e)
            }
            return@act
        }
        if (isGoogleTv) {
            ensureSmartOn()
            val id = if (service.apiId == "hulu") "disney" else service.apiId
            googleTv.openLink(GoogleTvLinks.appLinks[id] ?: throw IOException("${service.displayName} can't be opened on ${activeName} yet"))
            return@act
        }
        ensureWatching()
        val bundle = Services.resolveBundle(service, installedApps())
            ?: Services.resolveBundle(service, installedApps(refresh = true))
            ?: throw IOException("${service.displayName} isn't installed on the Apple TV")
        appleTv.launchApp(bundle)
    }

    fun launchBundle(bundleId: String) = act {
        if (isRoku) { ensureSmartOn(); roku.launch(bundleId); return@act }
        if (isFireTv) { ensureSmartOn(); fireTv.launch(bundleId.removePrefix("ftv:")); return@act }
        if (isGoogleTv) {
            ensureSmartOn()
            googleTv.openLink(GoogleTvLinks.appLinks[bundleId.removePrefix("gtv:")] ?: throw IOException("Can't open that app on ${activeName}"))
            return@act
        }
        ensureWatching()
        appleTv.launchApp(bundleId)
    }

    /**
     * Plays a title on the Apple TV by the route known to work for its app ([ROUTES]):
     *  1. the app's own link to the title (most apps);
     *  2. the title's page in the Apple TV app (Paramount+, Hulu titles whose Disney+ page isn't found;
     *     looked up in Apple's own search when the catalog lists none, see [applePage]),
     *     which is also the first backup when a direct link fails;
     *  3. opening the app and typing the title into its search (Netflix, which isn't in the
     *     Apple TV app). Apps that take links just open, with a note on what went wrong.
     */
    /** [ep]: the episode's season and number, when playing one episode of a show. [showId]: the title's id, when known (episode options don't carry it). [quiet]: started by itself, so the app stays on the page you're on. */
    fun watch(picked: WatchOption, title: String? = null, series: Boolean? = null, episode: Boolean = false, ep: Pair<Int, Int>? = null, showId: String? = null, quiet: Boolean = false): kotlinx.coroutines.Job {
        // Playing anything else ends a shuffle.
        shuffle.onPlay()
        val name = if (picked.viaHulu) "Disney+" else picked.serviceName
        // A saved show or movie you just played moves to the front of Continue watching.
        title?.takeUnless { shuffle.isShuffling(it) }?.let { library.touchByTitle(it) }
        val id = launches.begin(title ?: name, name, if (picked.viaHulu) "disney" else picked.serviceId, title?.let { launchPoster(it) }, quiet)
        // Episode options don't carry the title's id; a Hulu one needs it to find its Disney+ page.
        val needsId = picked.viaHulu || picked.url.isBlank()
        // So does one that plays through its Apple TV app page, when its episode came without that page.
        val needsPage = routeFor(picked) == Route.APPLE_TV_APP && picked.appleTvUrl == null
        val titleId = showId ?: picked.showId ?: if (needsId || needsPage) savedIdFor(title, series) else null
        launches.noteSent(id, if (needsId) picked.copy(showId = titleId) else picked, series, ep)
        val asked = picked
        return scope.launch {
            runCatching {
                val picked = readyToPlay(asked, titleId, ep)
                when {
                    // A YouTube TV recording, or YouTube TV's own on-demand: there's no link to
                    // either, so YouTube TV opens and you pick it from your Library.
                    picked.serviceId == "youtubetv" && picked.url.isBlank() -> watchOnYouTubeTv(title, id)
                    isRoku -> watchOnRoku(picked, title, series, episode, id, titleId)
                    isGoogleTv -> watchOnGoogleTv(picked, title, id, ep, titleId)
                    isFireTv -> watchOnFireTv(picked, title, id, ep, titleId)
                    else -> watchOnAppleTv(picked, title, id, titleId, series, ep)
                }
            }.onFailure { launches.failed(id); if (it is kotlinx.coroutines.CancellationException) throw it; report(it) }
        }
    }

    /** Opens YouTube TV on this room's TV (each device's usual way to open an app). */
    private suspend fun watchOnYouTubeTv(title: String?, id: Long) {
        val service = Services.byApiId("youtubetv") ?: throw IOException("YouTube TV isn't set up")
        val target = when {
            isRoku -> {
                ensureSmartOn()
                val app = RokuLinks.resolveApp(service, runCatching { roku.apps() }.getOrDefault(emptyMap()))
                    ?: RokuLinks.resolveApp(service, roku.apps(refresh = true))
                    ?: throw IOException("YouTube TV isn't installed on ${activeName}")
                roku.launch(app)
                Launches.Target(appId = app)
            }
            isFireTv -> { ensureSmartOn(); Launches.Target(appId = fireTv.launchService("youtubetv")) }
            isGoogleTv -> {
                ensureSmartOn()
                googleTv.openLink(GoogleTvLinks.appLinks["youtubetv"] ?: throw IOException("YouTube TV can't be opened on ${activeName} yet"))
                Launches.Target(appId = "YouTube TV")
            }
            else -> {
                ensureWatching()
                val bundle = Services.resolveBundle(service, installedApps())
                    ?: Services.resolveBundle(service, installedApps(refresh = true))
                    ?: throw IOException("YouTube TV isn't installed on the Apple TV")
                appleTv.launchApp(bundle)
                Launches.Target()
            }
        }
        // The Starting card says to find it with the remote: there's no link to a recording.
        launches.sent(id, Launches.Landing.APP, target)
    }

    internal fun launchPoster(title: String): String? =
        library.items.value.firstOrNull { it.title.equals(title, ignoreCase = true) }?.poster ?: posterForPlaying(title)

    private suspend fun watchOnAppleTv(picked: WatchOption, title: String?, id: Long, showId: String? = null, series: Boolean? = null, ep: Pair<Int, Int>? = null) {
        // A TMDB option gets its link here; if the catalog has none, the later steps still work.
        val looked = if (picked.url.isNotBlank()) null else runCatching { resolve(picked) }
        val option = huluInDisney(looked?.getOrNull() ?: picked, showId)
        val route = routeFor(option)
        val titleId = showId ?: picked.showId
        val savedPage = option.appleTvUrl ?: titleId?.let { id -> cachedDetails(id) }?.let(::pageIn)
        // An app that only plays through that page: found while the TV comes on, so it costs no time.
        val page = if (route == Route.APPLE_TV_APP) scope.async { applePage(savedPage, titleId, title, series, ep) } else null
        ensureWatching()
        val bundle = option.service?.let { Services.resolveBundle(it, installedApps()) }
        val appleUrl = if (page != null) page.await() else savedPage

        // 1. Direct link, for apps known to honor it.
        val t0 = System.currentTimeMillis()
        if (route == Route.DIRECT && option.url.isNotBlank() && runCatching { appleTv.openUrl(option.url) }.isSuccess) {
            // Apps can drop a link while starting up (profile picker); sending it again goes straight there.
            launches.sent(id, Launches.Landing.TITLE, again = { appleTv.openUrl(option.url) }, sentAtMs = t0)
            return
        }

        // 2. The Apple TV app's page for it, which hands off to the service at the right title.
        val t1 = System.currentTimeMillis()
        if (route != Route.SEARCH && option.serviceId != "apple" && appleUrl != null &&
            openPage(appleUrl)
        ) {
            // The Apple TV app's page: its Play button hands off to the service. Learned apart from
            // the service's own links, since it's a different screen, and app by app: each starts at its own pace.
            launches.sent(id, Launches.Landing.TITLE, serviceKey = "tvapp:${option.serviceId}", sentAtMs = t1, handsOff = true, mayPress = option.included)
            return
        }

        // 3. Open the app. Searching in it is the plan only for apps that can't take links
        // (Netflix, Hulu inside Disney+); for the rest, say why the link didn't work.
        bundle ?: throw IOException("${option.serviceName} isn't installed on the Apple TV")
        appleTv.launchApp(bundle)
        // Search is for apps that aren't in the Apple TV app (Netflix), or when the Apple TV app
        // route was the plan but there was no page for it.
        if ((route == Route.SEARCH || route == Route.APPLE_TV_APP) && title != null) {
            typeWhenSearchOpens(title, option.serviceName, option.serviceId)
            launches.sent(id, Launches.Landing.SEARCH)
        } else {
            val why = looked?.exceptionOrNull()?.message ?: "its link didn't open"
            _messages.tryEmit("Opened ${option.serviceName}, but couldn't go straight to ${title ?: "the title"}: $why")
            launches.sent(id, Launches.Landing.APP)
        }
    }

    private fun pageIn(s: app.tvremote.core.search.Show): String? = watchOptions(s.streamingOptions).firstNotNullOfOrNull { it.appleTvUrl }

    private val appleLinks by lazy { app.getSharedPreferences("apple_links", android.content.Context.MODE_PRIVATE) }
    /** Reads Apple's pages; a test puts its own in. */
    internal var applePages = ApplePages { url ->
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                huluHttp.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) r.body!!.string() else null }
            }.getOrNull()
        }
    }

    /**
     * The Apple TV app page to open for a title: [saved] from the catalog when it's already the
     * right one, else from Apple's own search ([ApplePages]; free, no quota), kept on the phone.
     * For an episode ([ep]) its own page, or its show's when that can't be told for sure.
     */
    internal suspend fun applePage(saved: String?, titleId: String?, title: String?, series: Boolean?, ep: Pair<Int, Int>?): String? {
        if (saved != null && (ep == null || !ApplePages.isShowPage(saved))) return saved
        var best = saved
        val found = kotlinx.coroutines.withTimeoutOrNull(APPLE_PAGE_MS) {
            val epKey = ep?.let { "$titleId:S${it.first}E${it.second}" }.takeIf { titleId != null }
            epKey?.let { appleLinks.getString(it, null) }?.let { return@withTimeoutOrNull it }
            if (best == null) {
                best = titleId?.let { appleLinks.getString(it, null) } ?: run {
                    val info = titleId?.let { id -> knownTitleInfo(id) ?: runCatching { titleInfo(id) }.getOrNull() }
                    val name = title ?: info?.title ?: return@withTimeoutOrNull null
                    val isSeries = series ?: info?.isSeries ?: titleId?.startsWith("tv/") ?: (ep != null)
                    val year = info?.year ?: titleId?.let { id -> library.byId(id)?.year }
                    applePages.titlePage(name, year, isSeries)
                        ?.also { p -> if (titleId != null) appleLinks.edit().putString(titleId, p).apply() }
                }
            }
            val show = best?.takeIf(ApplePages::isShowPage) ?: return@withTimeoutOrNull null
            if (ep == null || titleId == null) return@withTimeoutOrNull null
            val name = library.cached(titleId)?.episodes?.firstOrNull { it.season == ep.first && it.number == ep.second }?.title
            applePages.episodePage(show, ep.first, ep.second, name)?.also { p -> appleLinks.edit().putString(epKey, p).apply() }
        }
        return found ?: best
    }

    /** Opens a page on the Apple TV, once more after a moment: one that has just woken can miss the first. */
    private suspend fun openPage(url: String): Boolean {
        repeat(2) { attempt ->
            if (attempt > 0) delay(1500)
            try { appleTv.openUrl(url); return true } catch (e: IOException) { /* once more */ }
        }
        return false
    }

    /** The "find it in Netflix" helper shown over any screen while it's working. */
    data class SearchAssist(
        val text: String, val service: String, val stage: Stage, val serviceId: String = "",
        /** The TV can't tell when a search box is open (Roku): the title is typed when you tap Type it. */
        val typeOnTap: Boolean = false,
        /** What started playing instead of the title, when Now Playing says it's another one. */
        val playingInstead: String? = null,
    ) {
        /** Only Netflix's layout is known well enough to walk to Search automatically. */
        val canNavigate: Boolean get() = serviceId == "netflix" && !typeOnTap
        /** Netflix on the Apple TV: once typed, the top result's page is opened for you (never played). */
        val picksTop: Boolean get() = serviceId == "netflix" && !typeOnTap
        enum class Stage {
            WAITING, NAVIGATING, TYPED, NOT_FOUND,
            /** Moving from the search box to the top result and opening it. */
            OPENING,
            /** The top result's page is open: Press Play, or go back to the results. */
            RESULT,
            /** Play was pressed on that page; waiting for it to start. */
            PRESSED,
            /** Something else started playing ([playingInstead]). */
            WRONG,
        }
    }
    private val _assist = kotlinx.coroutines.flow.MutableStateFlow<SearchAssist?>(null)
    val assist: kotlinx.coroutines.flow.StateFlow<SearchAssist?> = _assist

    private var typingJob: kotlinx.coroutines.Job? = null
    private var navJob: kotlinx.coroutines.Job? = null
    private var pickJob: kotlinx.coroutines.Job? = null

    private fun setStage(stage: SearchAssist.Stage) { _assist.value = _assist.value?.copy(stage = stage) }

    /** Tries to type into a focused text field; true when it did. */
    private suspend fun tryType(text: String) = runCatching { appleTv.withClient { it.typeText(text) } }.getOrDefault(false)

    /**
     * Shows the helper and watches for the service's search box: the moment one has focus on the
     * Apple TV (opened by "Search for me" or by hand), the title is typed into it.
     */
    private fun typeWhenSearchOpens(text: String, serviceName: String, serviceId: String) {
        typingJob?.cancel(); navJob?.cancel(); pickJob?.cancel()
        _assist.value = SearchAssist(text, serviceName, SearchAssist.Stage.WAITING, serviceId)
        typingJob = scope.launch {
            val end = System.currentTimeMillis() + 180_000
            delay(2500)
            while (System.currentTimeMillis() < end && _assist.value?.text == text) {
                if (tryType(text)) { navJob?.cancel(); typed(text); return@launch }
                delay(1200)
            }
        }
    }

    /**
     * Moves to the service's Search from its home screen with remote presses. Netflix's 2025 TV design
     * has Search at the left end of the top bar; older layouts have it at the top of a side menu.
     * Each route is checked by whether a search box actually got focus.
     */
    fun assistGoToSearch() {
        val a = _assist.value ?: return
        navJob?.cancel(); pickJob?.cancel()
        setStage(SearchAssist.Stage.NAVIGATING)
        navJob = scope.launch {
            suspend fun keys(vararg b: AtvButton) = b.forEach { appleTv.withClient { c -> c.press(it) }; delay(280) }
            suspend fun landed(): Boolean {
                repeat(4) { if (tryType(a.text)) return true; delay(600) }
                return false
            }
            // Netflix's top bar (2025 TV design) runs: profile picture, Search, Home, Shows, ...
            // Up to the bar, all the way left onto the profile picture, one step right onto Search.
            // No Back/Menu presses here: on Netflix those leave the app.
            val routes: List<suspend () -> Unit> = listOf(
                {
                    keys(*Array(6) { AtvButton.UP }); keys(*Array(7) { AtvButton.LEFT }); keys(AtvButton.RIGHT, AtvButton.SELECT)
                    // Select opens the Search page with focus still on the bar; one step down
                    // reaches Netflix's letter row, which is where its text field takes typing.
                    delay(1200); keys(AtvButton.DOWN)
                },
            )
            for (route in routes) {
                if (tryType(a.text)) { typingJob?.cancel(); typed(a.text); return@launch }
                runCatching { route() }
                if (landed()) { typingJob?.cancel(); typed(a.text); return@launch }
            }
            if (_assist.value?.stage == SearchAssist.Stage.NAVIGATING) setStage(SearchAssist.Stage.NOT_FOUND)
        }
    }

    /** The title is in the search box: Netflix on the Apple TV goes on to open the top result. */
    private fun typed(text: String) {
        setStage(SearchAssist.Stage.TYPED)
        if (_assist.value?.picksTop == true) openTopResult(text)
    }

    /**
     * Opens the top search result's page with remote presses (Apple TV, Netflix). The Apple TV
     * can't show us the screen, so each step is checked the one way it can be: the keyboard loses
     * focus when Down reaches the results. Then Select on the result Down landed on. If it doesn't, nothing is selected and you pick the
     * result yourself. Nothing plays here: the page's Play is yours to press.
     */
    private fun openTopResult(text: String) {
        pickJob?.cancel()
        pickJob = scope.launch {
            fun still() = _assist.value?.text == text
            suspend fun key(b: AtvButton, wait: Long) { appleTv.withClient { it.press(b) }; delay(wait) }
            suspend fun inBox() = runCatching { appleTv.withClient { it.textFieldFocused() } }.getOrDefault(true)
            setStage(SearchAssist.Stage.OPENING)
            delay(2500) // Netflix fills in the results as the title goes in
            var out = false
            for (attempt in 0 until 2) {
                if (!still()) return@launch
                // A second try waits longer: the results may still have been loading.
                if (attempt > 0) delay(1500)
                runCatching { key(AtvButton.DOWN, 800) }
                out = !inBox()
                if (out) break
            }
            if (!still()) return@launch
            if (!out) { setStage(SearchAssist.Stage.TYPED); return@launch }
            // Down lands on the top result. No Left presses: Netflix's search page has a category
            // list (Holidays, Comedies…) to the left of the results, and Left moves into it (Ryan, Dec 15).
            if (!still()) return@launch
            runCatching { key(AtvButton.SELECT, 0) }.onFailure { setStage(SearchAssist.Stage.TYPED); return@launch }
            setStage(SearchAssist.Stage.RESULT)
        }
    }

    /** The card's Press Play on the opened result's page. Launches watches for it to start. */
    fun assistPlayResult() {
        val a = _assist.value ?: return
        if (a.stage != SearchAssist.Stage.RESULT) return
        pickJob?.cancel()
        setStage(SearchAssist.Stage.PRESSED)
        press(AtvButton.SELECT, fromLaunch = true)
        pickJob = scope.launch {
            delay(12_000)
            // Nothing started (or it couldn't be seen): back to offering Play.
            if (_assist.value?.text == a.text && _assist.value?.stage == SearchAssist.Stage.PRESSED) setStage(SearchAssist.Stage.RESULT)
        }
    }

    /** Wrong title: Back once, to the results (or out of the player), and you pick it. */
    fun assistBackToResults() {
        val a = _assist.value ?: return
        pickJob?.cancel()
        press(AtvButton.MENU, fromLaunch = true)
        _assist.value = a.copy(stage = SearchAssist.Stage.TYPED, playingInstead = null)
    }

    /**
     * Something started after the search helper opened a result: true when it's [wanted] or Now
     * Playing names nothing to compare (then the helper closes as usual). False when it's another
     * title: the helper stays, saying what's playing, with Back to results.
     */
    internal suspend fun checkSearchPick(wanted: String): Boolean {
        val a = _assist.value ?: return true
        if (!a.picksTop || a.stage !in setOf(SearchAssist.Stage.RESULT, SearchAssist.Stage.PRESSED, SearchAssist.Stage.OPENING)) return true
        // Metadata can arrive a moment after the play state.
        var np = airplay.nowPlaying.value
        val end = System.currentTimeMillis() + 3000
        while (np?.title.isNullOrBlank() && np?.series.isNullOrBlank() && System.currentTimeMillis() < end) { delay(400); np = airplay.nowPlaying.value }
        if (np == null || np.bundleId?.startsWith("com.netflix") == false) return true
        val ok = SearchPick.matches(wanted, np.title, np.series, np.subtitle) ?: return true
        if (ok) return true
        pickJob?.cancel()
        _assist.value = _assist.value?.copy(stage = SearchAssist.Stage.WRONG, playingInstead = np.series ?: np.title)
        return false
    }

    /** Roku: types the title into the search box you've opened on the TV. */
    fun assistTypeNow() {
        val a = _assist.value ?: return
        typingJob?.cancel()
        typingJob = scope.launch {
            setStage(SearchAssist.Stage.NAVIGATING)
            val r = runCatching { (smart ?: throw IOException("Nothing here to type into")).typeText(a.text) }
            if (r.isSuccess) setStage(SearchAssist.Stage.TYPED) else { setStage(SearchAssist.Stage.WAITING); report(r.exceptionOrNull()!!) }
        }
    }

    // ------------------------------------------------------------------ Roku

    /** Turns the room's smart TV on if it's off and waits for it, so an app opens on a lit screen. */
    private suspend fun ensureSmartOn() {
        val st = smart ?: return
        settleAfterOff(_activeTvId.value)
        // Beside a stick, the Vizio or LG comes on first (the stick then switches it over HDMI-CEC).
        tvPanel?.let { p -> if (p.refreshPower() != true) runCatching { p.powerOn() } }
        // A Roku player says PowerOn even in standby, so one the app turned off (or saw asleep)
        // is woken first. Launching straight onto it left Netflix on its loading spinner (Dec 20).
        val rokuPlayerOff = st === roku && roku.isPlayer && roku.isOn.value == false
        if (st.refreshPower() == true && !(rokuPlayerOff && roku.isOn.value == false)) return
        say("Turning on ${activeName}…", progress = true)
        st.powerOn()
        if (!st.waitUntilOn(25_000)) throw IOException(
            if (st === roku && roku.isPlayer) "The Roku in ${activeName} didn't wake up. Check that it's plugged into the wall (not the TV's USB port) and on Wi-Fi."
            else if (st === roku) "${activeName} didn't turn on. Check that Fast TV start is on (TV Settings > System > Power)."
            else if (st === fireTv) "The Fire TV in ${activeName} didn't wake up. Check that it's plugged in and on Wi-Fi."
            else "${activeName} didn't turn on. Check that network standby is on in the TV's power settings.",
        )
        // The home screen takes a moment before it opens apps; a Roku player waking its TV over
        // HDMI-CEC takes longer, and an app opened before then can hang on its loading screen.
        delay(if (st === roku && roku.isPlayer) 4000 else 1500)
    }

    /**
     * Plays a title on the Google TV: the title's link, which the TV hands to the app
     * (Netflix, Disney+, Prime Video and the Apple TV app go straight to the title). Only links
     * the app is known to claim are sent, since any other link opens the TV's web browser; Prime
     * titles use the Prime app's gti link. Without one, the app opens and the search helper
     * types the title. Hulu titles go to Disney+, as everywhere.
     */
    private suspend fun watchOnGoogleTv(picked: WatchOption, title: String?, id: Long, ep: Pair<Int, Int>? = null, showId: String? = null) {
        val looked = if (picked.url.isNotBlank()) null else runCatching { resolve(picked) }
        val option = huluInDisney(looked?.getOrNull() ?: picked, showId)
        ensureSmartOn()
        val serviceId = if (option.viaHulu) "disney" else option.serviceId
        val serviceName = if (option.viaHulu) "Disney+" else option.serviceName
        // Only a link the service's TV app is known to take; anything else would open the TV's web browser.
        val direct = if (option.viaHulu || option.url.isBlank()) null else GoogleTvLinks.tvLink(serviceId, option.url)
        val episodeLink = if (serviceId == "prime" && ep != null && option.url.isNotBlank()) runCatching { primeEpisodeLink(option.url, ep) }.getOrNull() else null
        val fromPage = if (direct == null && episodeLink == null && serviceId == "prime" && option.url.isNotBlank()) primeAppLink(option.url) else null
        val url = episodeLink ?: direct ?: fromPage
        val target = Launches.Target(appId = serviceName)
        if (url != null) {
            val t0 = System.currentTimeMillis()
            googleTv.openLink(url)
            if ((serviceId in GoogleTvLinks.titleLinksWork && fromPage == null) || title == null) {
                launches.sent(id, Launches.Landing.TITLE, target, again = { googleTv.openLink(url) }, sentAtMs = t0)
            } else {
                launches.sent(id, Launches.Landing.TITLE, target, search = { startRokuSearch(title, serviceName, serviceId) }, sentAtMs = t0)
            }
            return
        }
        val appLink = GoogleTvLinks.appLinks[serviceId] ?: throw IOException("$serviceName can't be opened on ${activeName} yet")
        googleTv.openLink(appLink)
        if (title != null) { startRokuSearch(title, serviceName, serviceId); launches.sent(id, Launches.Landing.SEARCH, target) }
        else { _messages.tryEmit("Opened $serviceName, but couldn't go straight to the title."); launches.sent(id, Launches.Landing.APP, target) }
    }

    private val primeIds by lazy { app.getSharedPreferences("prime_gti", android.content.Context.MODE_PRIVATE) }
    private val primeHttp by lazy {
        okhttp3.OkHttpClient.Builder()
            .callTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /**
     * The Prime Video app's own link for a Prime title whose link has only its Amazon id (ASIN):
     * the title's web page names its Prime id. Saved per ASIN. Null if it can't be found, and
     * then the app opens and the search helper types the title, never the TV's web browser.
     */
    private suspend fun primeAppLink(url: String): String? {
        val asin = PrimeLinks.asin(url) ?: return null
        primeIds.getString(asin, null)?.let { return PrimeLinks.appLink(it) }
        val gti = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            PrimeLinks.pagesFor(asin).firstNotNullOfOrNull { page ->
                runCatching {
                    val req = okhttp3.Request.Builder().url(page)
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36")
                        .header("Accept-Language", "en-US,en;q=0.9")
                        .build()
                    primeHttp.newCall(req).execute().use { r ->
                        if (r.isSuccessful) PrimeLinks.gtiFromPage(r.body?.string().orEmpty()) else null
                    }
                }.getOrNull()
            }
        } ?: return null
        primeIds.edit().putString(asin, gti).apply()
        return PrimeLinks.appLink(gti)
    }

    /** A Prime title's web page (by its Prime id or ASIN), or null. */
    private suspend fun primePage(id: String): String? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        PrimeLinks.pagesFor(id).firstNotNullOfOrNull { page ->
            runCatching {
                val req = okhttp3.Request.Builder().url(page)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .build()
                primeHttp.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
            }.getOrNull()
        }
    }

    /**
     * The Prime app link for one episode. Amazon's episode links (and the show's id) open the
     * show's page, where Play resumes wherever you left off; the episode's own id opens that
     * episode. It's read from the show's web page (or its season's), once, then remembered.
     */
    private suspend fun primeEpisodeLink(url: String, ep: Pair<Int, Int>): String? {
        val (season, number) = ep
        val base = PrimeLinks.gti(url) ?: PrimeLinks.asin(url) ?: return null
        val key = "ep:$base:$season:$number"
        primeIds.getString(key, null)?.let { return PrimeLinks.appLink(it) }
        val html = primePage(base) ?: return null
        val gti = PrimeLinks.episodeGti(html, season, number)
            ?: PrimeLinks.seasonGti(html, season)?.let { sid -> primePage(sid)?.let { PrimeLinks.episodeGti(it, season, number) } }
            ?: return null
        if (gti == PrimeLinks.gti(url)) return null
        primeIds.edit().putString(key, gti).apply()
        return PrimeLinks.appLink(gti)
    }

    /**
     * Plays a title on the Fire TV: the title's link handed to its app (Netflix, Disney+ and the
     * Apple TV app go straight to the title). Otherwise the app opens and the search helper types
     * the title. Hulu titles go to Disney+, as everywhere.
     */
    private suspend fun watchOnFireTv(picked: WatchOption, title: String?, id: Long, ep: Pair<Int, Int>? = null, showId: String? = null) {
        val looked = if (picked.url.isNotBlank()) null else runCatching { resolve(picked) }
        val option = huluInDisney(looked?.getOrNull() ?: picked, showId)
        ensureSmartOn()
        val serviceId = if (option.viaHulu) "disney" else option.serviceId
        val serviceName = if (option.viaHulu) "Disney+" else option.serviceName
        val pkg = fireTv.packageFor(serviceId) ?: throw IOException("$serviceName isn't installed on ${activeName}'s Fire TV")
        // Prime Video takes only its own gti link (an Amazon web link does nothing); other apps take their web links.
        val url = when {
            // A Hulu title with no Disney+ page found ([huluInDisney]): its Hulu link offered to Disney+
            // (which says no at once if it doesn't take it, and then search runs).
            option.viaHulu -> option.url.ifBlank { null }
            option.url.isBlank() -> null
            // One episode: its own Prime id, so Prime opens that episode, not the show's resume point.
            serviceId == "prime" -> (if (ep != null) runCatching { primeEpisodeLink(option.url, ep) }.getOrNull() else null)
                ?: PrimeLinks.gti(option.url)?.let(PrimeLinks::appLink) ?: primeAppLink(option.url)
            else -> GoogleTvLinks.forTv(serviceId, option.url)
        }
        fireTv.noteLink("play ${title ?: ""}${ep?.let { " S${it.first} E${it.second}" } ?: ""}: link ${picked.url.ifBlank { "(none)" }} -> ${url ?: "(app + search)"}")
        val target = Launches.Target(appId = pkg)
        if (url != null) {
            // Was the app already on screen? Started cold, some apps (Disney+) drop the link.
            runCatching { fireTv.refresh() }
            val cold = fireTv.frontPackageName != pkg
            val t0 = System.currentTimeMillis()
            if (runCatching { fireTv.openLink(url, pkg) }.getOrDefault(false)) {
                if (serviceId in FireTv.titleLinksWork || title == null) {
                    launches.sent(id, Launches.Landing.TITLE, target, again = { fireTv.openLink(url, pkg) }, sentAtMs = t0, coldStart = cold)
                } else {
                    launches.sent(id, Launches.Landing.TITLE, target, search = { startRokuSearch(title, serviceName, serviceId) }, sentAtMs = t0)
                }
                return
            }
        }
        fireTv.launchService(serviceId)
        if (title != null) { startRokuSearch(title, serviceName, serviceId); launches.sent(id, Launches.Landing.SEARCH, target) }
        else { _messages.tryEmit("Opened $serviceName, but couldn't go straight to the title."); launches.sent(id, Launches.Landing.APP, target) }
    }

    private val disneyLinks by lazy { app.getSharedPreferences("disney_links", android.content.Context.MODE_PRIVATE) }

    /**
     * Every device, before it plays: a Hulu title becomes the Disney+ title it is, with its own
     * Disney+ page ([DisneyLinks]), so it opens the way any Disney+ title does there. An episode opens
     * its show's page. Unchanged when no Disney+ page is found (then each device's fallback runs), and
     * for everything that isn't a Hulu title.
     */
    private suspend fun huluInDisney(option: WatchOption, showId: String?): WatchOption {
        if (!option.viaHulu) return option
        val link = option.url.takeIf(DisneyLinks::isDisney) ?: DisneyLinks.fromHulu(option.url)
            ?: showId?.let { id -> runCatching { disneyPage(id) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull() }
        return if (link == null) option else DisneyLinks.asDisney(option, link)
    }

    /**
     * The link for one episode ([ep]) before any device plays it. An episode the catalog has no link
     * for yet (Futurama's newest season) comes with none, and without the title's id to look one up:
     * it opens the title's own page in the app. A Hulu episode's link becomes its Disney+ one.
     * Anything else is as it was.
     */
    internal suspend fun readyToPlay(option: WatchOption, titleId: String?, ep: Pair<Int, Int>?): WatchOption {
        if (ep == null || option.serviceId == "youtubetv") return option
        if (option.url.isNotBlank()) {
            return if (option.viaHulu) DisneyLinks.episodeFromHulu(option.url)?.let { DisneyLinks.asDisney(option, it) } ?: option else option
        }
        val id = titleId?.takeIf { TvMazeIds.of(it) == null } ?: return option
        val found = try {
            // The page, never the title's video link: that one starts some other episode.
            resolve(option.copy(showId = id)).let { it.copy(url = it.page ?: it.url) }
        } catch (e: IOException) { null }
        if (found != null) return huluInDisney(found, id)
        return if (option.serviceId == "disney") huluInDisney(option.copy(viaHulu = true), id).takeIf { it.url.isNotBlank() } ?: option else option
    }

    @kotlinx.serialization.Serializable
    private data class HuluList(val at: Long, val episodes: List<app.tvremote.core.search.HuluEpisode>)
    private val huluJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val huluHttp by lazy { okhttp3.OkHttpClient.Builder().callTimeout(5, java.util.concurrent.TimeUnit.SECONDS).build() }

    /**
     * A Hulu show's episodes from its own page ([HuluPage]; free, no quota), kept on the phone for a
     * day, or half an hour when a new episode's link is wanted ([soon]). Background checks only use
     * what's kept. The last good list stands when the page can't be read.
     */
    internal suspend fun huluEpisodes(seriesId: String, soon: Boolean = false): List<app.tvremote.core.search.HuluEpisode> {
        val later = inBackground()
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val f = java.io.File(java.io.File(app.filesDir, "hulu").apply { mkdirs() }, "$seriesId.json")
            val kept = runCatching { huluJson.decodeFromString<HuluList>(f.readText()) }.getOrNull()
            val now = System.currentTimeMillis()
            if (later || (kept != null && now - kept.at < if (soon) 30 * 60_000L else 24 * 3600_000L)) return@withContext kept?.episodes.orEmpty()
            val got = runCatching {
                val req = okhttp3.Request.Builder().url(HuluPage.url(seriesId)).header("Accept-Language", "en-US").build()
                huluHttp.newCall(req).execute().use { r -> if (r.isSuccessful) HuluPage.parse(r.body!!.string(), seriesId) else emptyList() }
            }.getOrDefault(emptyList())
            if (got.isEmpty()) return@withContext kept?.episodes.orEmpty()
            runCatching { f.writeText(huluJson.encodeToString(HuluList.serializer(), HuluList(now, got))) }
            got
        }
    }

    private suspend fun disneyPage(showId: String): String? {
        // Some titles are only found by their IMDb id.
        suspend fun ask(get: suspend (String) -> app.tvremote.core.search.Show) =
            try { get(showId) } catch (e: IOException) { get(tmdbImdb(showId) ?: throw e) }
        runCatching { ask { seriesDetails(it) } }.getOrNull()?.let { DisneyLinks.titleLink(it.streamingOptions) }?.let { return it }
        disneyLinks.getString(showId, null)?.let { return it }
        val now = System.currentTimeMillis()
        // Not on Disney+ anywhere last time: asked again after a week (each ask counts toward the monthly quota).
        if (now - disneyLinks.getLong("none:$showId", 0L) < 7L * 24 * 3600_000) return null
        val link = DisneyLinks.titleLink(ask { searchClient().everywhere(it) }.streamingOptions)
        disneyLinks.edit().apply { if (link != null) putString(showId, link) else putLong("none:$showId", now) }.apply()
        return link
    }

    /** The saved title of this name, when only one fits: for a play that came without the title's id. */
    private fun savedIdFor(title: String?, series: Boolean?): String? =
        library.items.value.filter { it.title.equals(title, ignoreCase = true) && (series == null || it.isSeries == series) }.singleOrNull()?.id

    /**
     * Plays a title on the Roku TV: the app's own deep link where the title id is known,
     * otherwise the app opens and the title is typed into its search. Hulu titles go to
     * Disney+, same as on the Apple TV.
     */
    private suspend fun watchOnRoku(picked: WatchOption, title: String?, series: Boolean?, episode: Boolean, id: Long, showId: String? = null) {
        val looked = if (picked.url.isNotBlank()) null else runCatching { resolve(picked) }
        val option = huluInDisney(looked?.getOrNull() ?: picked, showId)
        ensureSmartOn()
        val serviceId = if (option.viaHulu) "disney" else option.serviceId
        val service = (if (option.viaHulu) null else option.service) ?: Services.byApiId(serviceId)
        val serviceName = if (option.viaHulu) "Disney+" else option.serviceName
        val installed = runCatching { roku.apps() }.getOrDefault(emptyMap())
        val appId = service?.let { RokuLinks.resolveApp(it, installed) }
            ?: RokuLinks.channelIds[serviceId]
            ?: throw IOException("$serviceName isn't installed on ${activeName}")
        val isSeries = series ?: option.showId?.let { cachedDetails(it)?.isSeries }
        // A Hulu title's Disney+ page is the show's or movie's, also when an episode was picked.
        val fromHulu = !option.viaHulu && (picked.viaHulu || looked?.getOrNull()?.viaHulu == true)
        val link = when {
            option.viaHulu || option.url.isBlank() -> null
            fromHulu -> RokuLinks.fromUrl(serviceId, option.url, isSeries ?: showId?.startsWith("movie/")?.not())
            else -> RokuLinks.fromUrl(serviceId, option.url, isSeries, episode)
        }

        if (link != null) {
            val launched = link.appId.takeIf { it in installed || installed.isEmpty() } ?: appId
            val t0 = System.currentTimeMillis()
            roku.launch(launched, link.contentId, link.mediaType)
            val target = Launches.Target(appId = launched)
            if (link.confirmed || title == null) {
                // Apps can drop a link while starting up (profile picker); sending it again goes straight there.
                launches.sent(id, Launches.Landing.TITLE, target, again = { roku.launch(launched, link.contentId, link.mediaType) }, sentAtMs = t0)
            } else {
                launches.sent(id, Launches.Landing.TITLE, target, search = { startRokuSearch(title, serviceName, serviceId) }, sentAtMs = t0)
            }
            return
        }

        roku.launch(appId)
        val target = Launches.Target(appId = appId)
        if (title != null) { startRokuSearch(title, serviceName, serviceId); launches.sent(id, Launches.Landing.SEARCH, target) }
        else { _messages.tryEmit("Opened $serviceName, but couldn't go straight to the title."); launches.sent(id, Launches.Landing.APP, target) }
    }

    // ------------------------------------------------------------ after Play

    /** Who learns "this app lands on its title page": the kind of player and its room. */
    internal fun launchDeviceKey(): String = when {
        isRoku -> "roku:${_activeTvId.value}"
        isFireTv -> "firetv:${_activeTvId.value}"
        isGoogleTv -> "gtv:${_activeTvId.value}"
        else -> "atv:${_activeTvId.value}"
    }

    /** True where the player reports playback (Apple TV, Roku, Fire TV); the Google TV doesn't. */
    internal fun launchCanSeePlaying(): Boolean = when {
        isRoku || isFireTv -> true
        isGoogleTv -> false
        else -> dp.atvCredentials != null
    }

    private fun sameApp(a: String, b: String): Boolean {
        val x = a.lowercase().filter { it.isLetterOrDigit() }
        val y = b.lowercase().filter { it.isLetterOrDigit() }
        return x.isNotEmpty() && y.isNotEmpty() && (x.contains(y) || y.contains(x))
    }

    /**
     * After a launch: is the app on screen, and has something started playing since [since]?
     * Null where the device can't tell. A different app in front counts as unknown (apps hand
     * off to helper screens), except the home screen, which means the app didn't open.
     */
    internal suspend fun launchProbe(target: Launches.Target, since: Long): Launches.Probe {
        if (isRoku) {
            val active = roku.activeApp()
            val opened = when {
                active == null -> null
                active.id.isBlank() || active.name.equals("Roku", ignoreCase = true) -> false
                target.appId != null && active.id == target.appId -> true
                else -> null
            }
            val p = roku.player()
            val playing = when {
                p == null -> null
                opened == false -> false
                else -> p.playing
            }
            return Launches.Probe(opened, playing)
        }
        if (isFireTv) {
            if (fireTv.status.value != LinkStatus.CONNECTED) return Launches.Probe(null, null)
            runCatching { fireTv.refresh() }
            val front = fireTv.frontPackageName
            val opened = when {
                front == null -> null
                front.startsWith("com.amazon.tv.launcher") -> false
                target.appId != null && front == target.appId -> true
                else -> null
            }
            val playing = if (opened == false) false else (kotlinx.coroutines.withTimeoutOrNull(4500) { fireTv.playing() }?.playing ?: false)
            return Launches.Probe(opened, playing)
        }
        if (isGoogleTv) {
            val app = googleTv.app.value
            val opened = when {
                app == null -> null
                app == "Home" -> false
                target.appId != null && sameApp(app, target.appId) -> true
                else -> null
            }
            return Launches.Probe(opened, null)
        }
        // Apple TV: its media flags say playing; only a change since the link went counts, so a
        // show that was already playing isn't mistaken for the new one.
        val flags = appleTv.mediaFlags.value ?: return Launches.Probe(null, null)
        val a = airplay.nowPlaying.value
        val flagPlaying = flags and 0x2L != 0L
        val fresh = flagsChangedAt > since || (a != null && a.playing && maxOf(a.stateAtMs, a.elapsedAtMs) > since)
        val playing = when {
            flagPlaying && fresh -> true
            flagPlaying -> null
            else -> false
        }
        return Launches.Probe(null, playing)
    }

    private fun startRokuSearch(title: String, serviceName: String, serviceId: String) {
        typingJob?.cancel(); navJob?.cancel(); pickJob?.cancel()
        _assist.value = SearchAssist(title, serviceName, SearchAssist.Stage.WAITING, serviceId, typeOnTap = true)
    }

    fun assistDismiss() { typingJob?.cancel(); navJob?.cancel(); pickJob?.cancel(); _assist.value = null }

    /**
     * Gets everything ready to watch on the Apple TV: wakes it, and if the TV is off turns it
     * on and switches it to the Apple TV's input. Works the same whether things start on or off.
     */
    private suspend fun ensureWatching() {
        val tvWasOff = when {
            tvIsSmart -> runCatching { smart?.refreshPower() }.getOrNull() != true
            dp.tvIp != null -> runCatching { tv.refreshPower() }.getOrNull() != true
            else -> false
        }
        // Turn the TV on first, then the Apple TV: when everything is off, the Apple TV in deep sleep
        // often doesn't answer on the network until the TV wakes it over HDMI, and it must announce
        // itself to a TV that's already up or the soundbar gets no sound (see wakeAppleTvAfterTv).
        if (tvWasOff) {
            say("Turning on the TV and Apple TV…", progress = true)
            runCatching { tvOnAndTo(dp.appleTvInput, throwIfOff = false) }
            wakeAppleTvAfterTv()
            scope.launch { wakeSoundbarOverHdmi() }
            delay(1500) // give the Apple TV a moment to finish waking before opening the app
        } else wakeAppleTvPatiently()
    }

    /**
     * Wakes the Apple TV once the TV is already on and on its input, then wakes it once more.
     *
     * Order matters for sound. A waking Apple TV tells the TV over HDMI-CEC "I'm the source
     * now", and that is what makes the TV send its sound on to the soundbar (eARC). If the Apple
     * TV says it while the TV is still booting, the TV misses it: the picture shows and the
     * soundbar's volume moves, but no sound comes out until a Siri remote press makes the Apple
     * TV say it again. Waking it after the TV is up, plus a second wake a moment later, does that.
     */
    private suspend fun wakeAppleTvAfterTv() {
        wakeAppleTvPatiently()
        delay(2000)
        runCatching { appleTv.withClient { it.wake() } }
    }

    /** Keeps trying to reach and wake the Apple TV for up to [timeoutMs], since it can take a while to come up from sleep. */
    private suspend fun wakeAppleTvPatiently(timeoutMs: Long = 40_000) {
        val end = System.currentTimeMillis() + timeoutMs
        var last: Throwable? = null
        while (System.currentTimeMillis() < end) {
            val r = runCatching { appleTv.withClient { it.wake() } }
            if (r.isSuccess) { appleTvSays(true); return }
            last = r.exceptionOrNull()
            if (last is NotSetUpException) throw last
            delay(2000)
        }
        throw IOException("The Apple TV didn't come on. Check that it's plugged in and on the network.", last)
    }

    private fun searchClient(): StreamingSearch =
        StreamingSearch(prefs.searchApiKey ?: throw IOException("Add a search API key in Settings to search across services."))

    // ------------------------------------------------------------------ free catalog (TMDB)

    /**
     * TMDB is free with no monthly cap, so it does search, trending and where-to-watch. The
     * Streaming Availability API (monthly quota) is only asked for the link that opens a title
     * in its app, and every answer is kept on the phone.
     */
    private val liveTmdb: Tmdb? by lazy {
        BuildConfig.TMDB_TOKEN.takeIf { it.isNotBlank() }?.let { Tmdb(it) }
    }
    /** Tests only: answers in TMDB's place. */
    @Volatile internal var pretendTmdb: Tmdb? = null
    private val tmdb: Tmdb? get() = pretendTmdb ?: liveTmdb
    val hasFreeSearch: Boolean get() = tmdb != null

    private val providerCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<WatchOption>>>()

    /**
     * The one answer to "can I watch this, and if not, when and where?" used by Soon, search
     * results, title pages and My Shows, so they can't disagree. Free (TMDB only).
     *  - [Streaming]: watchable now on at least one app the remote can open (links are fetched on play).
     *  - [Coming]: not watchable anywhere yet, with a known release date (and app, when TMDB names it),
     *    or only the date it opens in theaters ([Coming.theaters]).
     *  - [Unavailable]: neither (only on apps the remote can't open, or not out with no date).
     */
    sealed interface Availability {
        data class Streaming(val options: List<WatchOption>) : Availability
        /** [tvChannel]/[tvDate]: it airs sooner on one of your YouTube TV channels (a movie's TV premiere). */
        data class Coming(
            val date: java.time.LocalDate, val option: WatchOption?,
            val tvChannel: String? = null, val tvDate: java.time.LocalDate? = null,
            /** Out now only to rent or buy; [option] is one of your apps it streams on from [date]. */
            val paidNow: List<WatchOption> = emptyList(),
            /** A movie coming out to rent or buy (after theaters), not to any app. */
            val paidOnly: Boolean = false,
            /** [date] is the day it opens in theaters. No date to watch it at home is known yet. */
            val theaters: Boolean = false,
        ) : Availability
        data object Unavailable : Availability
    }
    private val availabilityCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Availability>>()
    /** A saved answer that changes at a known moment (a movie out tonight) is only good until then. */
    private val availabilityUntil = java.util.concurrent.ConcurrentHashMap<String, java.time.Instant>()

    /** When a movie's TV premiere on [date] counts as aired: TMDB has no time, so 9 PM local. */
    private fun tvPremiereAt(date: java.time.LocalDate) = AirTimes.tvAt(date, null, null, false)

    /** The title record if it's already loaded (no network), so a page can draw it at once. */
    fun knownTitleInfo(showId: String): app.tvremote.core.search.Show? = titleCache[showId]?.let(::posterNow)

    /** The shared availability answer if one was worked out in the last few hours (no network). */
    fun knownAvailability(showId: String): Availability? =
        availabilityCache[showId]?.takeIf {
            System.currentTimeMillis() - it.first < 6 * 3600_000L && availabilityUntil[showId]?.let { u -> java.time.Instant.now().isBefore(u) } != false
        }?.second

    companion object {
        /** [NowPlaying.device] for music on a Sonos. */
        const val MUSIC_DEVICE = "Sonos"
        /** Posters on Discover's holiday shelf. */
        const val HOLIDAY_SHELF = 8
        /** Holiday titles looked up one by one, at a time. */
        private const val HOLIDAY_BATCH = 12

        /** Days after a movie comes out to rent or buy in which TMDB has surely listed where. */
        private const val STORES_LISTED_IN = 7L

        /** The apps that also sell movies. */
        private val STORES = listOf("apple", "prime")

        /** How long a title's cast and description are kept (on the phone too): two weeks. */
        const val TitleKeepMs = 14L * 24 * 3_600_000L

        /**
         * Paying is a way to watch it: out to rent or buy with none of your apps, out to rent or
         * buy while it's on its way to one of yours, or coming only to rent or buy. The $ stamp.
         */
        fun isPaid(a: Availability): Boolean = when (a) {
            is Availability.Streaming -> a.options.isNotEmpty() && a.options.none { it.included }
            is Availability.Coming -> a.paidOnly || a.paidNow.isNotEmpty()
            Availability.Unavailable -> false
        }

        /**
         * A movie you can't watch at home yet, so it may be in theaters now: with no date, or with one
         * for home (to rent, or on an app). Not one that's still to open there.
         */
        fun maybeInTheaters(a: Availability): Boolean = when (a) {
            is Availability.Streaming -> false
            is Availability.Coming -> !a.theaters && a.paidNow.isEmpty()
            Availability.Unavailable -> true
        }

        /** [isPaid], as what you'd do: rent it now, buy it now, or wait for it to come out to rent. */
        fun payWay(a: Availability): PayWay = when (a) {
            is Availability.Streaming -> PayWay.of(a.options)
            is Availability.Coming -> if (a.paidNow.isNotEmpty()) PayWay.of(a.paidNow) else if (a.paidOnly) PayWay.LATER else PayWay.NONE
            Availability.Unavailable -> PayWay.NONE
        }
    }

    /** A movie's running time in minutes (0 when TMDB has none), or null if TMDB couldn't be reached. */
    suspend fun movieRuntime(id: String): Int? {
        val t = tmdb ?: return null
        if (!id.startsWith("movie/")) return null
        return tmdbCall { t.runtimeMinutes(id) ?: 0 }
    }

    /**
     * The day a movie opened in theaters, while it's only in theaters (none if it isn't), or null
     * if TMDB couldn't be reached.
     */
    suspend fun inTheatersSince(id: String): List<java.time.LocalDate>? {
        val t = tmdb ?: return null
        val num = id.takeIf { it.startsWith("movie/") }?.substringAfter('/')?.toIntOrNull() ?: return null
        return tmdbCall { listOfNotNull(t.inTheatersSince(num)) }
    }

    /** Drops the saved availability answer for a title, so the next ask is fresh. */
    fun forgetAvailability(id: String?) { if (id == null) availabilityCache.clear() else availabilityCache.remove(id) }

    /** [showId] is TMDB's ("movie/1", "tv/2"); other ids are matched through [imdbId]. Null if TMDB couldn't be reached. */
    suspend fun availability(showId: String, imdbId: String? = null): Availability? {
        val t = tmdb ?: return null
        availabilityCache[showId]?.takeIf {
            System.currentTimeMillis() - it.first < 6 * 3600_000L && availabilityUntil[showId]?.let { u -> java.time.Instant.now().isBefore(u) } != false
        }?.let { return it.second }
        availabilityUntil.remove(showId)
        val tmdbId = if (showId.startsWith("movie/") || showId.startsWith("tv/")) showId
            else (imdbId ?: showId.takeIf { it.startsWith("tt") })?.let { tmdbCall { t.findByImdb(it) ?: "" } }?.ifBlank { null } ?: return null
        val type = tmdbId.substringBefore('/')
        val num = tmdbId.substringAfter('/').toIntOrNull() ?: return null
        val a: Availability = run {
            val opts = tmdbOptions(tmdbId)
            if (opts.isNotEmpty()) {
                // Only to rent or buy today, but on its way to one of your apps (a theatrical movie
                // landing on Peacock): it's coming, on that day, and the paid ways show until then.
                if (type == "movie" && opts.none { it.included }) {
                    val home = tmdbCall { t.homeReleases(num) }
                    // The day itself: TMDB can take a day or two to list the app. Not one that's a store
                    // too: "Prime Video" may only be where it's sold.
                    val here = home?.recent?.let { r -> serviceFromNote(r.note, tmdbId)?.takeIf { it.included && it.serviceId !in STORES }?.let { arrived(showId, r.date, it, opts) } }
                    if (here != null) return@run here
                    val later = home?.later.orEmpty()
                        .firstNotNullOfOrNull { r -> serviceFromNote(r.note, tmdbId)?.takeIf { it.included }?.let { r.date to it } }
                    if (later != null) return@run Availability.Coming(later.first, later.second, paidNow = opts)
                }
                // A series just out on your app, with only the stores that sell it listed so far.
                if (type == "tv" && opts.all { it.kind == "rent" || it.kind == "buy" })
                    tmdbCall { listOfNotNull(t.justPremiered(num)) }?.firstOrNull()?.let { premiered(showId, it, opts) }?.let { return@run it }
                return@run Availability.Streaming(opts)
            }
            // A series' premiere, as with a movie's release below: where-to-watch can lag a day or
            // two behind it, and the service whose own show it is has it (The Twin, Netflix, Jan 1).
            if (type == "tv") (tmdbCall { listOfNotNull(t.justPremiered(num)) } ?: return null).firstOrNull()
                ?.let { premiered(showId, it) }?.let { return@run it }
            // Nothing the remote can open. Coming only if it's watchable nowhere at all and has a date.
            val rel = tmdbCall { listOfNotNull(t.upcoming(TmdbItem(id = num, mediaType = type))) } ?: return null
            val r = rel.firstOrNull()
            // No date at home yet, but one in theaters.
            val opening = if (r == null && type == "movie") (tmdbCall { listOfNotNull(t.opensInTheaters(num)) } ?: return null).firstOrNull() else null
            if (opening != null) Availability.Coming(opening, null, theaters = true)
            else if (r == null) {
                // Release day: TMDB's where-to-watch can lag a day or two behind a movie's release.
                // If it just came out on one of your apps, it's playable now (the link is found on
                // play, falling back to the Apple TV app or the app's search like any other title).
                val recent = if (type == "movie") tmdbCall { listOfNotNull(t.justReleased(num)) }?.firstOrNull() else null
                val opt = recent?.let { serviceFromNote(it.note, tmdbId) }
                when {
                    recent != null && opt?.included == true -> arrived(showId, recent.date, opt)
                    // Just out to rent or buy, and no store is listed yet: the two that sell nearly everything.
                    recent != null && recent.theatrical && !recent.date.isBefore(java.time.LocalDate.now().minusDays(STORES_LISTED_IN)) -> Availability.Streaming(stores(tmdbId))
                    else -> Availability.Unavailable
                }
            } else {
                // A series' date: the episode data's (what My Shows and its page show), when loaded.
                val episodeDate = if (type == "tv") library.cached(showId)?.episodes?.firstOrNull { !it.aired }?.airDate else null
                // Not in My List: the streaming day when the show streams before its TV broadcast.
                val date = episodeDate ?: if (type == "tv" && StreamingDates.worthChecking(r.networks))
                    runCatching { library.streamingDate(tmdbId, imdbId, r.date) }.getOrDefault(r.date) else r.date
                Availability.Coming(date, serviceFromNote(r.note, tmdbId), paidOnly = type == "movie" && r.theatrical)
            }
        }
        val final = when {
            type != "movie" || !prefs.hasYttv -> a
            // On TV at home beats a day in theaters.
            a is Availability.Coming && a.theaters -> withTvPremiere(t, num, showId, Availability.Unavailable).takeIf { it != Availability.Unavailable } ?: a
            a !is Availability.Streaming -> withTvPremiere(t, num, showId, a)
            // Streaming and recorded too: YouTube TV is one more way to watch it (you pick), but
            // only when it aired on one of your channels since you started recording it.
            library.byId(showId)?.recordsOnYttv == true && a.options.none { it.serviceId == "youtubetv" } &&
                recordedAiring(t, num, showId) -> Availability.Streaming(a.options + library.yttvOption())
            else -> a
        }
        availabilityCache[showId] = System.currentTimeMillis() to final
        return final
    }

    /**
     * A movie that premieres on TV, on one of your YouTube TV channels, before it streams: shown
     * with that channel and date. Once it has aired, a movie you record plays on YouTube TV.
     */
    private val tvPremieres = java.util.concurrent.ConcurrentHashMap<String, Pair<String, java.time.LocalDate>>()

    /** A movie's coming TV premiere on one of your channels that it isn't "coming" by (not recorded, not streaming). */
    fun tvPremiere(showId: String): Pair<String, java.time.LocalDate>? = tvPremieres[showId]

    /** The movie's TV premiere was on one of your channels, on or after the day you started recording it, and has aired. */
    private suspend fun recordedAiring(t: Tmdb, num: Int, showId: String): Boolean {
        val since = library.byId(showId)?.recordingSince ?: return false
        val tv = tmdbCall { listOfNotNull(t.tvPremiere(num)) }?.firstOrNull() ?: return false
        if (TvAirings.channelFor(listOfNotNull(tv.note), prefs.yttvChannels) == null) return false
        return !tv.date.isBefore(since) && !java.time.Instant.now().isBefore(tvPremiereAt(tv.date))
    }

    private suspend fun withTvPremiere(t: Tmdb, num: Int, showId: String, a: Availability): Availability {
        val tv = tmdbCall { listOfNotNull(t.tvPremiere(num)) }?.firstOrNull() ?: return a
        val channel = TvAirings.channelFor(listOfNotNull(tv.note), prefs.yttvChannels) ?: return a
        val coming = a as? Availability.Coming
        if (coming != null && !tv.date.isBefore(coming.date)) return a
        // Recorded only counts for an airing on or after the day you started recording it.
        val recorded = library.byId(showId)?.let { it.recordsOnYttv && !tv.date.isBefore(it.recordingSince) } == true
        val today = java.time.LocalDate.now()
        val premiereAt = tvPremiereAt(tv.date)
        if (recorded && !java.time.Instant.now().isBefore(premiereAt)) return Availability.Streaming(listOf(library.yttvOption()))
        if (recorded && !tv.date.isAfter(today)) availabilityUntil[showId] = premiereAt
        if (tv.date.isBefore(today)) return a
        // Only on TV and you don't record it: nothing you could watch then, so it isn't "coming".
        // The title page still shows the channel and date (with "I record this") from [tvPremiere].
        if (!recorded && coming == null) { tvPremieres[showId] = channel to tv.date; return a }
        tvPremieres.remove(showId)
        return Availability.Coming(
            if (recorded) tv.date else coming?.date ?: tv.date,
            if (recorded || coming == null) library.yttvOption() else coming.option,
            tvChannel = channel, tvDate = tv.date,
            paidNow = coming?.paidNow.orEmpty(), paidOnly = !recorded && coming?.paidOnly == true,
        )
    }

    /**
     * A title that came to one of your apps ([opt]) on [date], going by its release date alone: playable
     * from the app's usual drop time (midnight Eastern for most), and coming until then. [paid]: the
     * ways to rent or buy it, which stay.
     */
    private fun arrived(showId: String, date: java.time.LocalDate, opt: WatchOption, paid: List<WatchOption> = emptyList()): Availability {
        val dropsAt = AirTimes.serviceDefault(date, opt.serviceId)
        if (dropsAt == null || !java.time.Instant.now().isBefore(dropsAt)) return Availability.Streaming(listOf(opt) + paid)
        availabilityUntil[showId] = dropsAt
        return Availability.Coming(date, opt, paidNow = paid)
    }

    /**
     * A series just out on a service's own network: on that app when it's one of yours (the one Coming
     * soon named), else null. Shown on TV first (FX, then Hulu): there the day after. [paid] as in [arrived].
     */
    private fun premiered(showId: String, new: app.tvremote.core.search.FreshOriginal, paid: List<WatchOption> = emptyList()): Availability? =
        comingApps(new.networkIds, showId).firstOrNull()?.let {
            val day = if (TvAirings.streamsNextDay(new.networks, listOf(it.serviceId))) new.date.plusDays(1) else new.date
            arrived(showId, day, it, paid)
        }

    /** Where a movie that just came out to rent or buy is sold, until TMDB lists its stores. */
    private fun stores(showId: String): List<WatchOption> = STORES.map { sid ->
        WatchOption(
            serviceId = sid, serviceName = Services.byApiId(sid)?.displayName ?: sid, service = Services.byApiId(sid),
            url = "", kind = "rent", price = null, included = false, showId = showId,
        )
    }

    /** The app a release note names ("Netflix"), when it's one the remote opens. Hulu means Disney+. */
    private fun serviceFromNote(note: String?, showId: String): WatchOption? {
        val named = note?.let { Tmdb.serviceId(it) } ?: return null
        val sid = if (named == "hulu") "disney" else named
        return WatchOption(
            serviceId = sid, serviceName = Services.byApiId(sid)?.displayName ?: sid, service = Services.byApiId(sid),
            url = "", kind = "subscription", price = null,
            included = sid in prefs.myServices || (named == "hulu" && "hulu" in prefs.myServices), viaHulu = named == "hulu", showId = showId,
        )
    }
    // TMDB allows about 40 requests a second; 8 at once stays well under that while a page's
    // own requests don't queue long behind My List's background checks.
    // Two lanes: what's on screen (8 at a time) and background work (4 at a time), so a page you
    // open never queues behind My List re-checking every show ([BackgroundWork]).
    private val tmdbNow = kotlinx.coroutines.sync.Semaphore(8)
    private val tmdbLater = kotlinx.coroutines.sync.Semaphore(4)
    private suspend fun tmdbLane() = if (inBackground()) tmdbLater else tmdbNow

    /** Where a TMDB title streams, as options whose link is looked up when played. */
    private suspend fun tmdbOptions(showId: String): List<WatchOption> {
        val t = tmdb ?: return emptyList()
        providerCache[showId]?.takeIf { System.currentTimeMillis() - it.first < 6 * 3600_000L }?.let { return it.second }
        // TMDB allows bursts of about 40 a second; back off and retry instead of treating a
        // throttled answer as "not streaming anywhere".
        var raw: List<Pair<app.tvremote.core.search.TmdbProvider, String>>? = null
        for (attempt in 0 until 4) {
            raw = tmdbLane().withPermit { runCatching { t.providers(showId) }.getOrNull() }
            if (raw != null) break
            delay(400L * (attempt + 1))
        }
        val fetched = raw ?: return emptyList()
        val list = providerOptions(fetched, showId)
        providerCache[showId] = System.currentTimeMillis() to list
        return list
    }

    /** TMDB's providers as options (your apps in your order first), each with its link left to be looked up on play. */
    private fun providerOptions(fetched: List<Pair<app.tvremote.core.search.TmdbProvider, String>>, showId: String): List<WatchOption> {
        val apps = myApps
        val mine = apps.services
        val rank = mapOf("subscription" to 0, "free" to 0, "rent" to 3, "buy" to 4)
        return fetched
            .mapNotNull { (p, kind) ->
                // A channel inside Prime Video (MGM+): yours when you ticked it, and it plays in Prime Video.
                val channel = MyApps.primeChannelName(p.name)
                if (channel != null) {
                    if (kind != "subscription" || !apps.hasPrimeChannel(channel)) return@mapNotNull null
                    return@mapNotNull WatchOption(
                        serviceId = "prime", serviceName = Services.byApiId("prime")!!.displayName, service = Services.byApiId("prime"),
                        url = "", kind = "subscription", price = null, included = true, showId = showId, channel = channel,
                    )
                }
                val sid = Tmdb.serviceId(p.name) ?: return@mapNotNull null
                // Hulu titles are always opened in Disney+.
                val huluInDisney = sid == "hulu"
                val id = if (huluInDisney) "disney" else sid
                WatchOption(
                    serviceId = id, serviceName = Services.byApiId(id)?.displayName ?: p.name, service = Services.byApiId(id),
                    url = "", kind = kind, price = null,
                    included = kind == "free" || (kind == "subscription" && (id in mine || (huluInDisney && "hulu" in mine))),
                    viaHulu = huluInDisney, showId = showId,
                )
            }
            // The plain app before a channel inside it, then one of each.
            .sortedBy { if (it.channel != null) 1 else 0 }
            .distinctBy { it.serviceId to it.kind }
            // Prime Video and "Prime Video with Ads" are one app of yours: one Play.
            .let(::oneEachApp)
            .sortedWith(
                compareBy<WatchOption> { if (it.included) 0 else 1 }
                    // Your apps in your order; Hulu-in-Disney+ only after a title's own app.
                    .thenBy { if (it.viaHulu) 1 else 0 }
                    .thenBy { if (it.included) apps.rank(it.serviceId) else 0 }
                    .thenBy { rank[it.kind] ?: 9 },
            )
    }

    private val seasonAppsCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Map<Int, List<WatchOption>>>>()

    /**
     * Which of your apps has each season of a series, from TMDB's where-to-watch by season (free):
     * a show can stream on an app for only some seasons (From's first three on Netflix, its newest
     * only on MGM+). Every way TMDB lists for the season, yours (included) and paid (rent, buy, apps
     * you lack), so a season listed only to buy reads as "not on your apps" (SpongeBob's newest).
     * A season TMDB couldn't answer for is left out; one it lists nothing for maps to an empty list
     * (unknown, not "on none of your apps").
     */
    suspend fun seasonApps(showId: String, seasons: Collection<Int>): Map<Int, List<WatchOption>> {
        val t = tmdb ?: return emptyMap()
        val wanted = seasons.distinct().sorted().takeLast(40)
        seasonAppsCache[showId]?.takeIf { System.currentTimeMillis() - it.first < 6 * 3600_000L && it.second.keys.containsAll(wanted) }
            ?.let { return it.second }
        val got = coroutineScope {
            wanted.map { n ->
                async {
                    var raw: List<Pair<app.tvremote.core.search.TmdbProvider, String>>? = null
                    for (attempt in 0 until 3) {
                        raw = tmdbLane().withPermit { runCatching { t.seasonProviders(showId, n) }.getOrNull() }
                        if (raw != null) break
                        delay(400L * (attempt + 1))
                    }
                    raw?.let { n to providerOptions(it, showId) }
                }
            }.awaitAll().filterNotNull().toMap()
        }
        // Only kept when every season answered, so a throttled season is asked again next time.
        if (got.keys.containsAll(wanted)) seasonAppsCache[showId] = System.currentTimeMillis() to got
        return got
    }

    private val tmdbIdCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Which of your apps has a title, from TMDB (free): the best option, with its link left to be
     * looked up on play. Takes a TMDB id or an IMDb id.
     */
    suspend fun freeServiceOption(tmdbOrImdb: String?): WatchOption? {
        val t = tmdb ?: return null
        val key = tmdbOrImdb ?: return null
        val id = when {
            key.startsWith("tv/") || key.startsWith("movie/") -> key
            key.startsWith("tt") -> tmdbIdCache[key] ?: tmdbCall { t.findByImdb(key) }?.also { tmdbIdCache[key] = it }
            else -> null
        } ?: return null
        val opts = tmdbOptions(id)
        return opts.firstOrNull { it.included } ?: opts.firstOrNull()
    }

    private var logos: Map<String, String>? = null
    private val logoLock = kotlinx.coroutines.sync.Mutex()

    /** A service's app icon, from TMDB's logo for it (looked up once, then kept). */
    suspend fun serviceLogo(serviceId: String): String? = logoLock.withLock {
        logos?.let { return@withLock it[serviceId] }
        val t = tmdb ?: return@withLock null
        val got = tmdbCall { t.serviceLogos().takeIf { it.isNotEmpty() } } ?: return@withLock null
        logos = got
        got[serviceId]
    }

    /** TMDB's series id ("tv/1399") for a saved show's id, matched through its IMDb id when it isn't TMDB's. */
    suspend fun tmdbSeriesId(showId: String, imdbId: String?): String? {
        if (showId.startsWith("tv/")) return showId
        if (showId.startsWith("movie/")) return null
        val imdb = imdbId ?: showId.takeIf { it.startsWith("tt") } ?: cachedDetails(showId)?.imdbId ?: return null
        return tmdbIdForImdb(imdb)?.takeIf { it.startsWith("tv/") }
    }

    /** A series and all its episodes from TMDB ("tv/1399"), or null if TMDB can't be reached. */
    suspend fun tmdbSeries(id: String): app.tvremote.core.search.TmdbSeries? {
        val t = tmdb ?: return null
        val n = id.removePrefix("tv/").toIntOrNull() ?: return null
        // A show's whole episode list is several large calls. Its page, My List and the shared
        // availability answer all ask for it within moments of each other: one fetch serves them
        // all (kept a few minutes), and a second ask while it's loading waits for the first.
        seriesMem[id]?.takeIf { System.currentTimeMillis() - it.first < 10 * 60_000L }?.let { return it.second }
        // A page you're looking at doesn't wait on a background fetch of the same show: it fetches in its own lane.
        val lane = laneOfCaller()
        val bg = lane[BackgroundWork.Key] != null
        val job = synchronized(seriesLoading) {
            seriesLoading[id]?.takeIf { it.second.isActive && (bg || !it.first) }?.second ?: scope.async(lane) { tmdbCall { t.series(n) } }.also { d ->
                seriesLoading[id] = bg to d
                d.invokeOnCompletion { synchronized(seriesLoading) { if (seriesLoading[id]?.second === d) seriesLoading.remove(id) } }
            }
        }
        return job.await()?.also { seriesMem[id] = System.currentTimeMillis() to it }
    }
    private val seriesMem = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, app.tvremote.core.search.TmdbSeries>>()
    private val seriesLoading = HashMap<String, Pair<Boolean, kotlinx.coroutines.Deferred<app.tvremote.core.search.TmdbSeries?>>>()

    /** TMDB's series id for a title (and year), only when exactly one series has that title. */
    suspend fun tmdbSeriesIdByTitle(title: String, year: Int?): String? {
        val t = tmdb ?: return null
        return tmdbCall { t.seriesIdByTitle(title, year) ?: -1 }?.takeIf { it > 0 }?.let { "tv/$it" }
    }

    /** The IMDb id for a TMDB title ("tv/1399"). Null for other ids. */
    suspend fun tmdbImdb(showId: String): String? {
        val t = tmdb ?: return null
        if (!showId.startsWith("tv/") && !showId.startsWith("movie/")) return null
        return runCatching { t.imdbId(showId) }.getOrNull()
    }

    private var providerIdsFor: Pair<MyApps, Map<String, List<Int>>>? = null

    /** TMDB's provider ids for each of your services (Hulu counts when you watch it inside Disney+). */
    private suspend fun myProviderIds(t: Tmdb): Map<String, List<Int>> {
        val apps = myApps
        val mine = apps.services
        providerIdsFor?.takeIf { it.first == apps }?.let { return it.second }
        val all = coroutineScope { listOf("tv", "movie").map { async { runCatching { t.allProviders(it) }.getOrDefault(emptyList()) } }.awaitAll() }
            .flatten().distinctBy { it.id }
        val ids = all.mapNotNull { p ->
            // Your Prime Video channels (MGM+) are found with Prime Video.
            MyApps.primeChannelName(p.name)?.let { ch -> return@mapNotNull if (apps.hasPrimeChannel(ch)) "prime" to p.id else null }
            Tmdb.serviceId(p.name)?.let { it to p.id }
        }
            .filter { (sid, _) -> sid in mine || (sid == "hulu" && ("disney" in mine || "hulu" in mine)) }
            .groupBy({ it.first }, { it.second })
        if (ids.isNotEmpty()) providerIdsFor = apps to ids
        return ids
    }

    private suspend fun <T> tmdbCall(block: suspend () -> T): T? {
        for (attempt in 0 until 4) {
            tmdbLane().withPermit { runCatching { block() }.getOrNull() }?.let { return it }
            delay(400L * (attempt + 1))
        }
        return null
    }

    /** A browse list loaded page by page, so it can keep going as you scroll. */
    private class BrowseList(val at: Long) {
        val hits = mutableListOf<SearchHit>()
        val seen = mutableSetOf<String>()
        var batch = 0
        var done = false
    }
    private val browseLists = java.util.concurrent.ConcurrentHashMap<String, BrowseList>()
    private val browseLock = kotlinx.coroutines.sync.Mutex()

    /** Tests only: Coming soon has exactly these, without asking anybody. [toRentToo] are out to rent now as well. [trending] is what Discover, the page beside it, has. */
    internal fun pretendSoon(shows: List<SearchHit>, movies: List<SearchHit>, toRentToo: Set<String> = emptySet(), trending: List<SearchHit> = emptyList()) {
        if (trending.isNotEmpty()) browseLists[browseKey("trending", "all", null)] = BrowseList(System.currentTimeMillis()).apply { hits += trending; trending.forEach { seen += it.show.id }; done = true }
        for ((type, hits) in listOf("tv" to shows, "movie" to movies, "all" to (shows + movies).sortedBy { it.releaseDate }))
            browseLists[browseKey("soon", type, null)] = BrowseList(System.currentTimeMillis()).apply { this.hits += hits; hits.forEach { seen += it.show.id }; done = true }
        (shows + movies).forEach { h ->
            val rent = h.included.firstOrNull()?.copy(kind = "rent", included = false).takeIf { h.show.id in toRentToo }
            availabilityCache[h.show.id] = System.currentTimeMillis() to if (rent != null) Availability.Streaming(listOf(rent)) else Availability.Coming(java.time.LocalDate.parse(h.releaseDate!!), h.included.firstOrNull(), theaters = h.theaters)
        }
    }

    /**
     * Titles to browse on your apps. [mode] is "trending" (this week), "popular", "new" or
     * "soon"; [type] is "all", "tv" or "movie"; [genre] narrows it. With [more], loads the next
     * batch and returns the longer list. Only titles included with your apps; with [apps], only
     * those apps (service ids from your apps, empty = all of them); with [season], only what's for
     * that holiday (not on Coming soon).
     */
    suspend fun browse(mode: String, type: String, genre: app.tvremote.core.search.Genre?, more: Boolean = false, fresh: Boolean = false, apps: Set<String> = emptySet(), season: Holiday? = null): List<SearchHit> = browseLock.withLock {
        browseLocked(mode, type, genre, more, fresh, apps, season)
    }

    private suspend fun browseLocked(mode: String, type: String, genre: app.tvremote.core.search.Genre?, more: Boolean, fresh: Boolean, apps: Set<String>, season: Holiday? = null): List<SearchHit> {
        // Coming soon, All: exactly the Shows list plus the Movies list, by date. Paging both
        // together by popularity left out movies that the Movies filter shows.
        if (mode == "soon" && type == "all") {
            val (shows, movies) = coroutineScope {
                val tv = async { browseLocked(mode, "tv", genre, more, fresh, apps) }
                val mv = async { browseLocked(mode, "movie", genre, more, fresh, apps) }
                tv.await() to mv.await()
            }
            val all = (shows + movies).distinctBy { it.show.id }.sortedBy { it.releaseDate }
            val key = browseKey(mode, type, genre, apps)
            browseLists[key] = BrowseList(System.currentTimeMillis()).apply {
                hits += all; all.forEach { seen += it.show.id }
                done = browseHasMore(mode, "tv", genre, apps).not() && browseHasMore(mode, "movie", genre, apps).not()
            }
            if (all.isNotEmpty()) kotlinx.coroutines.withContext(Dispatchers.IO) { saveBrowse(key, all) }
            return all
        }
        val t = tmdb ?: throw IOException("Browsing needs the free TMDB key.")
        val key = browseKey(mode, type, genre, apps, season)
        // Swiped down: start the list over from TMDB.
        if (fresh) browseLists.remove(key)
        var list = browseLists[key]?.takeIf { System.currentTimeMillis() - it.at < 3 * 3600_000L }
        if (list == null) { list = BrowseList(System.currentTimeMillis()); browseLists[key] = list }
        if (list.hits.isNotEmpty() && !more) return postersNow(list.hits)
        // Keep loading batches until there's a screenful of new titles (or nothing left).
        val before = list.hits.size
        var tries = 0
        while (!list.done && list.hits.size - before < 18 && tries < 4) {
            val (raw, hits) = if (season != null) holidayBatch(t, season, mode, type, genre, list.batch, apps) else browseBatch(t, mode, type, genre, list.batch, apps)
            list.batch++
            tries++
            if (raw == 0 || list.batch >= 25) list.done = true
            hits.forEach { h -> if (list.seen.add(h.show.id)) { list.hits += h; if (list.hits.size <= before + 24) factsSoon(h.show) } }
        }
        if (before == 0 && list.hits.isNotEmpty()) list.hits.toList().let { first -> kotlinx.coroutines.withContext(Dispatchers.IO) { saveBrowse(key, first) } }
        return postersNow(list.hits)
    }

    // Discover and Coming soon as they last looked, kept on the phone, so the pages draw at once
    // (even right after the app starts) while a fresh list loads behind them.
    @kotlinx.serialization.Serializable
    private data class BrowseSnapHit(val show: app.tvremote.core.search.Show, val options: List<SnapOption> = emptyList(), val releaseDate: String? = null, val season: Int? = null, val pay: PayWay? = null, val theaters: Boolean = false, val episode: EpisodeAt? = null)
    private val browseJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val browseDir by lazy { java.io.File(app.cacheDir, "browse") }
    private fun browseKey(mode: String, type: String, genre: app.tvremote.core.search.Genre?, apps: Set<String> = emptySet(), season: Holiday? = null) =
        "$mode|$type|${genre?.label}|${prefs.myServices.sorted()}" + (if (apps.isEmpty()) "" else "|only${apps.sorted()}") + (if (season == null) "" else "|${season.id}")
    private fun browseFile(key: String) = java.io.File(browseDir, key.replace(Regex("[^A-Za-z0-9]"), "_") + ".json")

    /**
     * What the list for these filters showed last (this run, or saved from a recent one), with no
     * network; null when there's nothing. Coming soon leaves out anything whose date has passed.
     */
    fun knownBrowse(mode: String, type: String, genre: app.tvremote.core.search.Genre?, apps: Set<String> = emptySet(), season: Holiday? = null): List<SearchHit>? {
        val key = browseKey(mode, type, genre, apps, season)
        browseLists[key]?.takeIf { it.hits.isNotEmpty() }?.let { return postersNow(it.hits) }
        val f = browseFile(key)
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 3 * 24 * 3600_000L) return null
        val today = java.time.LocalDate.now().toString()
        return runCatching {
            browseJson.decodeFromString<List<BrowseSnapHit>>(f.readText())
                .filter { mode != "soon" || (it.releaseDate ?: "") >= today }
                .map { SearchHit(posterNow(it.show), it.options.map(SnapOption::toOption), it.releaseDate, it.season, it.pay, it.theaters, it.episode) }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun saveBrowse(key: String, hits: List<SearchHit>) {
        runCatching {
            browseDir.mkdirs()
            val tmp = java.io.File(browseDir, browseFile(key).name + ".tmp")
            tmp.writeText(browseJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(BrowseSnapHit.serializer()),
                hits.take(60).map { BrowseSnapHit(it.show.copy(seasons = null), it.options.map(SnapOption::of), it.releaseDate, it.season, it.pay, it.theaters, it.episode) }))
            tmp.renameTo(browseFile(key))
        }
    }

    /** Loads Discover's and Coming soon's first lists in the background, so they're ready when opened. */
    fun warmBrowse() {
        if (tmdb == null) return
        scope.launch(BackgroundWork) {
            // After My List's own start, which matters more.
            delay(2500)
            for (mode in listOf("trending", "soon")) {
                val hits = runCatching { browse(mode, "all", null) }.getOrNull().orEmpty()
                Prefetch.images(app, hits.take(18).map { it.show.poster })
            }
            // The holiday that's near, for its shelf on Discover.
            Holiday.near(java.time.LocalDate.now())?.let { h -> Prefetch.images(app, runCatching { browse("trending", "all", null, season = h) }.getOrNull().orEmpty().take(HOLIDAY_SHELF).map { it.show.poster }) }
        }
    }

    /** Whether the list for these filters has more to load. */
    fun browseHasMore(mode: String, type: String, genre: app.tvremote.core.search.Genre?, apps: Set<String> = emptySet(), season: Holiday? = null): Boolean =
        if (mode == "soon" && type == "all") browseHasMore(mode, "tv", genre, apps) || browseHasMore(mode, "movie", genre, apps)
        else browseLists[browseKey(mode, type, genre, apps, season)]?.done != true

    // When each series' latest season began and its next one premieres (see Tmdb.seasonDates), kept
    // for the session: Newest and Coming soon ask for the same shows again as you scroll.
    private val seasonDatesCache = java.util.concurrent.ConcurrentHashMap<Int, app.tvremote.core.search.SeasonDates>()
    // At most 3 at a time: a Coming soon batch can ask about dozens of shows, and those mustn't
    // crowd out the page you're on (or trip TMDB's rate limit).
    private val seasonLimit = kotlinx.coroutines.sync.Semaphore(3)
    private suspend fun seasonDates(t: Tmdb, tvId: Int): app.tvremote.core.search.SeasonDates? =
        seasonDatesCache[tvId] ?: seasonLimit.withPermit { seasonDatesCache[tvId] ?: tmdbCall { t.seasonDates(tvId) } }?.also { seasonDatesCache[tvId] = it }

    /** A series on [sid]'s own network, as one of your apps (Hulu opens in Disney+). */
    private fun networkOption(sid: String, showId: String): WatchOption {
        val id = if (sid == "hulu") "disney" else sid
        return WatchOption(
            serviceId = id, serviceName = Services.byApiId(id)?.displayName ?: id, service = Services.byApiId(id),
            url = "", kind = "subscription", price = null, included = true, viaHulu = sid == "hulu", showId = showId,
        )
    }

    /**
     * Your apps a series that isn't out yet is coming to, by its networks: the same answer Coming
     * soon gives, for My List and the title page.
     */
    fun comingApps(networkIds: List<Int>, showId: String): List<WatchOption> {
        val mine = prefs.myServices
        return Tmdb.servicesOn(networkIds).filter { it in mine || (it == "hulu" && "disney" in mine) }
            .map { networkOption(it, showId) }.distinctBy { it.serviceId }.sortedBy { myApps.rank(it.serviceId) }
    }

    /** Tests only: a holiday's titles on Discover, without asking anybody. */
    internal fun pretendHoliday(season: Holiday, hits: List<SearchHit>, mode: String = "trending", type: String = "all") {
        browseLists[browseKey(mode, type, null, season = season)] = BrowseList(System.currentTimeMillis()).apply { this.hits += hits; hits.forEach { seen += it.show.id }; done = true }
    }

    // Holiday titles looked up one by one, kept for the session.
    private val holidayItems = java.util.concurrent.ConcurrentHashMap<String, app.tvremote.core.search.TmdbItem>()
    private suspend fun holidayItem(t: Tmdb, id: String): app.tvremote.core.search.TmdbItem? = holidayItems[id] ?: tmdbCall { t.details(id) }?.let { d ->
        // Details name the genres where lists number them.
        d.copy(mediaType = id.substringBefore('/'), genreIds = d.genreIds.ifEmpty { d.genres.map { it.id } }).also { holidayItems[id] = it }
    }

    /** A saved series' episode for a holiday, from the episode list the phone already has: one named for it, or else the first about it. */
    private fun savedHolidayEpisode(id: String, title: String, h: Holiday): EpisodeAt? {
        val eps = library.cached(id)?.episodes.orEmpty().filter { it.aired && it.season > 0 && h.says(it.title, it.summary, it.tvDate ?: it.airDate, title) }
        return (eps.firstOrNull { h.named(it.title) } ?: eps.firstOrNull())?.let { EpisodeAt(it.season, it.number) }
    }

    /**
     * One batch of a holiday's titles on your apps: movies TMDB has tagged with it, well-known ones it
     * hasn't, shows made for it, and shows with an episode for it (yours first), each with that episode.
     */
    private suspend fun holidayBatch(t: Tmdb, h: Holiday, mode: String, type: String, genre: app.tvremote.core.search.Genre?, batch: Int, apps: Set<String>): Pair<Int, List<SearchHit>> = coroutineScope {
        fun wanted(sid: String) = apps.isEmpty() || sid in apps || (sid == "hulu" && ("disney" in apps || "hulu" in apps))
        fun wanted(o: WatchOption) = o.included && (wanted(o.serviceId) || (o.viaHulu && wanted("hulu")))
        val sort = if (mode == "popular") "known" else mode
        // Tagged on TMDB, asked for each of your apps, so each says which has it.
        val byService = myProviderIds(t).filterKeys { wanted(it) }
        suspend fun tagged(ty: String): Pair<Int, List<SearchHit>> {
            val g = genre?.let { if (ty == "tv") it.tv else it.movie }
            if (genre != null && g.isNullOrEmpty()) return 0 to emptyList()
            val found = byService.map { (sid, ids) -> async { sid to tmdbCall { t.discover(ty, ids, g.orEmpty(), sort, batch + 1, h.tags) }.orEmpty() } }.awaitAll()
            val merged = LinkedHashMap<Int, Pair<app.tvremote.core.search.TmdbItem, MutableList<WatchOption>>>()
            for ((sid, items) in found) for (item in items) if (item.posterPath != null && HolidayTitles.fits(h, item)) {
                val opt = networkOption(sid, "$ty/${item.id}")
                merged.getOrPut(item.id) { item to mutableListOf() }.second.let { l -> if (l.none { it.serviceId == opt.serviceId }) l += opt }
            }
            merged.values.forEach { (item, _) -> holidayItems.putIfAbsent("$ty/${item.id}", item) }
            return found.sumOf { it.second.size } to merged.values.map { (item, opts) -> SearchHit(posterSeen(item.toShow()), opts.sortedBy { myApps.rank(it.serviceId) }) }
        }
        // Known by their id: whether they're on your apps is asked first, as most aren't.
        suspend fun known(id: String, episode: EpisodeAt? = null): SearchHit? {
            val opts = tmdbOptions(id)
            if (opts.none { wanted(it) }) return null
            val item = holidayItem(t, id)?.takeIf { it.posterPath != null } ?: return null
            if (genre != null && !genre.matches(item, item.mediaType ?: "tv")) return null
            return SearchHit(posterSeen(item.toShow()), opts, episode = episode)
        }
        val movieIds = if (type == "tv") emptyList() else HolidayTitles.untagged(h).drop(batch * HOLIDAY_BATCH).take(HOLIDAY_BATCH)
        val showIds = if (type == "movie") emptyList() else kotlinx.coroutines.withContext(Dispatchers.Default) {
            val listed = HolidayTitles.shows.mapNotNull { k -> k.episodes[h]?.let { "tv/${k.id}" to it } }
            val there = listed.map { it.first }.toSet()
            val mine = library.items.value.filter { it.isSeries && it.id.startsWith("tv/") }
            val own = mine.filter { it.id !in there }.mapNotNull { s -> savedHolidayEpisode(s.id, s.title, h)?.let { s.id to it } }
            val saved = mine.map { it.id }.toSet()
            (own + listed.sortedBy { it.first !in saved }).drop(batch * HOLIDAY_BATCH).take(HOLIDAY_BATCH)
        }
        val movies = async { if (type == "tv") 0 to emptyList() else tagged("movie") }
        val made = async { if (type == "movie") 0 to emptyList() else tagged("tv") }
        val moreMovies = movieIds.map { async { known("movie/$it") } }
        val episodes = showIds.map { (id, at) -> async { known(id, at) } }
        fun item(hit: SearchHit) = holidayItems[hit.show.id]
        fun date(hit: SearchHit) = item(hit)?.let { it.releaseDate ?: it.firstAirDate }.orEmpty()
        val film = (movies.await().second + moreMovies.awaitAll().filterNotNull()).sortedByDescending { item(it)?.let { i -> if (mode == "popular") i.voteCount.toDouble() else i.popularity } ?: 0.0 }
        val tv = episodes.awaitAll().filterNotNull() + made.await().second
        val raw = movies.await().first + made.await().first + movieIds.size + showIds.size
        raw to when {
            mode == "new" -> (film + tv).sortedByDescending(::date)
            // A show after every two movies, for as long as there are both.
            else -> buildList { film.chunked(2).forEachIndexed { i, two -> addAll(two); tv.getOrNull(i)?.let { add(it) } }; addAll(tv.drop((film.size + 1) / 2)) }
        }
    }

    /** One batch: how many titles TMDB returned (0 = the end), and those on your apps. */
    private suspend fun browseBatch(t: Tmdb, mode: String, type: String, genre: app.tvremote.core.search.Genre?, batch: Int, apps: Set<String> = emptySet()): Pair<Int, List<SearchHit>> {
        val types = if (type == "all") listOf("tv", "movie") else listOf(type)
        val mine = prefs.myServices
        // The Apps filter: only these of your apps (Hulu titles come with Disney+).
        fun wanted(sid: String) = apps.isEmpty() || sid in apps || (sid == "hulu" && ("disney" in apps || "hulu" in apps))
        fun wanted(o: WatchOption) = o.included && (wanted(o.serviceId) || (o.viaHulu && wanted("hulu")))
        if (mode == "trending") {
            val pages = (batch * 3 + 1)..(batch * 3 + 3)
            val raw = coroutineScope { pages.map { p -> async { tmdbCall { t.trending(type, p) }.orEmpty() } }.awaitAll() }.flatten()
            val items = raw.filter { genre == null || genre.matches(it, it.mediaType ?: "tv") }
                .distinctBy { "${it.mediaType}/${it.id}" }.filter { it.posterPath != null }
            val hits = coroutineScope {
                items.map { item ->
                    async {
                        val show = posterSeen(item.toShow())
                        val opts = tmdbOptions(show.id)
                        if (opts.any { wanted(it) }) SearchHit(show, opts) else null
                    }
                }.awaitAll().filterNotNull()
            }
            return raw.size to hits
        }
        // Popular, New and Soon: one query per service, so each result already says which app has it.
        val byService = myProviderIds(t).filterKeys { wanted(it) }
        val soon = mode == "soon"
        val services = if (soon) (byService.keys + mine.filter { it in Tmdb.networkIds && wanted(it) }).distinct() else byService.keys.toList()
        val page = batch + 1
        val found = coroutineScope {
            services.flatMap { sid ->
                types.flatMap { ty ->
                    val g = genre?.let { if (ty == "tv") it.tv else it.movie }
                    when {
                        genre != null && g.isNullOrEmpty() -> emptyList()
                        // Soon: series premieres on each service's own network (movies are below).
                        soon && (ty == "movie" || Tmdb.networkIds[sid].isNullOrEmpty()) -> emptyList()
                        soon -> listOf(async { sid to tmdbCall { t.discoverSoon(ty, Tmdb.networkIds[sid].orEmpty(), emptyList(), g.orEmpty(), page) }.orEmpty() })
                        else -> listOf(async { sid to tmdbCall { t.discover(ty, byService[sid].orEmpty(), g.orEmpty(), mode, page) }.orEmpty() })
                    }
                }
            }.awaitAll()
        }
        // Soon, movies: their coming digital release (streaming or on demand) in the US.
        val soonMovies = if (soon && "movie" in types && !(genre != null && genre.movie.isEmpty())) {
            tmdbCall { t.discoverDigitalSoon(genre?.movie.orEmpty(), page) }.orEmpty()
        } else emptyList()
        // And the ones opening in theaters (not one of your apps, so not when only some are picked).
        val theaterMovies = if (soon && "movie" in types && apps.isEmpty() && !(genre != null && genre.movie.isEmpty())) {
            tmdbCall { t.discoverTheatersSoon(genre?.movie.orEmpty(), page) }.orEmpty()
        } else emptyList()
        val movieHits = coroutineScope {
            (soonMovies + theaterMovies).distinctBy { it.id }.filter { it.posterPath != null }.map { item ->
                async {
                    val show = posterSeen(item.toShow())
                    // Same check as series: anything watchable anywhere is out, not soon. If TMDB
                    // can't answer, leave it out rather than risk listing something already out.
                    val coming = availability(show.id) as? Availability.Coming ?: return@async null
                    val opts = listOfNotNull(coming.option?.takeIf { it.included })
                    // Only some apps chosen: a movie headed elsewhere (or to rent) isn't one of theirs.
                    if (apps.isNotEmpty() && opts.none { wanted(it) }) return@async null
                    SearchHit(show, opts, coming.date.toString(), pay = payWay(coming), theaters = coming.theaters)
                }
            }.awaitAll().filterNotNull()
        }
        val raw = found.sumOf { it.second.size } + soonMovies.size + theaterMovies.size
        val merged = LinkedHashMap<String, Pair<app.tvremote.core.search.TmdbItem, MutableList<WatchOption>>>()
        for ((sid, items) in found) for (item in items) {
            if (item.posterPath == null) continue
            val show = posterSeen(item.toShow())
            val opt = networkOption(sid, show.id)
            val entry = merged.getOrPut(show.id) { item to mutableListOf() }
            if (entry.second.none { it.serviceId == opt.serviceId }) entry.second += opt
        }
        if (soon) {
            val today = java.time.LocalDate.now().toString()
            // New seasons of running shows on your apps' own networks: their first episode's date.
            val seasonFinds = if ("tv" in types) coroutineScope {
                services.filter { !Tmdb.networkIds[it].isNullOrEmpty() }.map { sid ->
                    val g = genre?.tv
                    async {
                        if (genre != null && g.isNullOrEmpty()) return@async emptyList<Pair<String, app.tvremote.core.search.TmdbItem>>()
                        tmdbCall { t.discoverSeasonsSoon(Tmdb.networkIds[sid].orEmpty(), g.orEmpty(), page) }.orEmpty().map { sid to it }
                    }
                }.awaitAll().flatten()
            } else emptyList()
            val seasonHits = coroutineScope {
                seasonFinds.filter { (_, item) -> item.posterPath != null && Tmdb.forComingSoon(item) }
                    .groupBy { it.second.id }.values
                    // The best-known 30 per batch; scrolling on loads the next ones.
                    .sortedByDescending { it.first().second.popularity }.take(30)
                    .map { same ->
                        async {
                            val item = same.first().second
                            val d = seasonDates(t, item.id) ?: return@async null
                            val season = d.nextSeason?.takeIf { it >= 2 } ?: return@async null
                            val date = d.nextDate ?: return@async null
                            val opts = same.map { (sid, _) -> networkOption(sid, "tv/${item.id}") }.distinctBy { it.serviceId }.sortedBy { myApps.rank(it.serviceId) }
                            SearchHit(posterSeen(item.toShow()), opts, date, season)
                        }
                    }.awaitAll().filterNotNull()
            }
            val hits = coroutineScope {
                merged.values.filter { (item, _) -> (item.firstAirDate ?: "") >= today && Tmdb.forComingSoon(item) }.map { (item, opts) ->
                    async {
                        // Anything watchable anywhere, or with an episode out, isn't "soon",
                        // whatever its listed premiere date says. Unknown also stays out.
                        val coming = availability("tv/${item.id}") as? Availability.Coming ?: return@async null
                        SearchHit(posterSeen(item.toShow()), opts.sortedBy { myApps.rank(it.serviceId) }, coming.date.toString())
                    }
                }.awaitAll().filterNotNull()
            }
            return (raw + seasonFinds.size) to (hits + seasonHits + movieHits.filter { !Tmdb.notComingSoonMaterial(it.show.title) }).sortedBy { it.releaseDate }
        }
        // Newest: a show counts from when its latest season began, not only its premiere.
        val seasonStart: Map<Int, String> = if (mode == "new") coroutineScope {
            merged.values.filter { (item, _) -> item.isSeries() }.map { (item, _) ->
                async { seasonDates(t, item.id)?.latestStart?.let { item.id to it } }
            }.awaitAll().filterNotNull().toMap()
        } else emptyMap()
        val hits = merged.values
            .sortedByDescending { (item, _) -> if (mode == "new") (seasonStart[item.id]?.takeIf { item.isSeries() } ?: item.firstAirDate ?: item.releaseDate ?: "") else "%012.3f".format(item.popularity) }
            .map { (item, opts) -> SearchHit(posterSeen(item.toShow()), opts.sortedBy { myApps.rank(it.serviceId) }) }
        return raw to hits
    }

    // ------------------------------------------------------------- where-to-watch links (paid)

    private val linksDir by lazy { java.io.File(app.filesDir, "links").apply { mkdirs() } }
    private val linksMem = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, app.tvremote.core.search.Show>>()
    private fun linksFile(id: String) = java.io.File(linksDir, id.replace(Regex("[^A-Za-z0-9]"), "_") + ".json")

    /** Keeps a title's saved links when its id changes (they're paid for; never fetch them twice). */
    fun moveSavedLinks(oldId: String, newId: String) {
        runCatching {
            val from = linksFile(oldId); val to = linksFile(newId)
            if (from.exists() && !to.exists()) from.copyTo(to)
            linksMem[oldId]?.let { linksMem.putIfAbsent(newId, it) }
        }
    }

    /** TMDB's id for an IMDb id ("tt0149460" to "tv/615"), or null. */
    suspend fun tmdbIdForImdb(imdbId: String): String? {
        val t = tmdb ?: return null
        return tmdbCall { t.findByImdb(imdbId) ?: "" }?.ifBlank { null }
    }

    /** Saved where-to-watch details for a title, any age, without asking the API. */
    fun cachedDetails(showId: String): app.tvremote.core.search.Show? {
        linksMem[showId]?.let { return it.second }
        val f = linksFile(showId)
        if (!f.exists()) return null
        return runCatching { searchClient().parseShow(f.readText()) }.getOrNull()?.also { linksMem[showId] = f.lastModified() to it }
    }

    /**
     * A title's seasons, episodes and links. Saved on the phone and reused for [maxAgeMs]
     * (a month by default: links rarely change); asks the API only when there's nothing newer.
     * If the API can't answer (no quota left), an older saved copy is used.
     */
    suspend fun seriesDetails(showId: String, maxAgeMs: Long = 30L * 24 * 3600_000): app.tvremote.core.search.Show {
        val now = System.currentTimeMillis()
        linksMem[showId]?.takeIf { now - it.first < maxAgeMs }?.let { return it.second }
        val f = linksFile(showId)
        if (f.exists() && now - f.lastModified() < maxAgeMs) cachedDetails(showId)?.let { return it }
        return try {
            val body = searchClient().detailsJson(showId)
            val show = searchClient().parseShow(body)
            runCatching { f.writeText(body) }
            linksMem[showId] = now to show
            show
        } catch (e: IOException) {
            cachedDetails(showId) ?: throw e
        }
    }

    /**
     * Rent, buy and add-on prices for options from TMDB's where-to-watch list, which has none.
     * Looked up in Streaming Availability (the same saved title details Play uses for links), and
     * only when a paid list is actually on screen. Options it has no price for stay as they were.
     */
    suspend fun withPrices(options: List<WatchOption>): List<WatchOption> {
        val need = options.filter { !it.included && it.price == null && it.url.isBlank() && it.showId != null }
        if (need.isEmpty() || prefs.searchApiKey.isNullOrBlank()) return options
        val id = need.first().showId!!
        val details = try {
            seriesDetails(id, maxAgeMs = 7L * 24 * 3600_000)
        } catch (e: IOException) {
            val imdb = runCatching { tmdbImdb(id) }.getOrNull() ?: return options
            runCatching { seriesDetails(imdb, maxAgeMs = 7L * 24 * 3600_000) }.getOrNull() ?: return options
        }
        val sa = watchOptions(details.streamingOptions).filter { it.price != null }
        return options.map { o ->
            if (o !in need) o
            else sa.firstOrNull { it.serviceId == o.serviceId && it.kind == o.kind }?.let { o.copy(price = it.price) } ?: o
        }
    }

    /** Fills in the link of an option that came from TMDB's where-to-watch list. */
    private suspend fun resolve(option: WatchOption): WatchOption {
        if (option.url.isNotBlank()) return option
        val id = option.showId ?: throw IOException("Couldn't find a link for this title.")
        val details = try {
            seriesDetails(id)
        } catch (e: IOException) {
            // Some titles are only found by their IMDb id.
            val imdb = tmdbImdb(id) ?: throw e
            seriesDetails(imdb)
        }
        val opts = watchOptions(details.streamingOptions)
        return opts.firstOrNull { it.serviceId == option.serviceId && it.kind == option.kind }
            ?: opts.firstOrNull { it.serviceId == option.serviceId }
            ?: throw IOException("Couldn't find this title's link on ${option.serviceName}.")
    }

    // -------------------------------------------------------------------------- search

    private val searchCache = object : LinkedHashMap<String, Pair<Long, List<SearchHit>>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<SearchHit>>>) = size > 40
    }

    private val peopleCache = HashMap<String, List<app.tvremote.core.search.Person>>()
    private val peopleFirstCache = HashMap<String, Boolean>()

    /** Whether the actors for this query are a better answer than its titles (they go on top). */
    fun searchPeopleFirst(query: String): Boolean = synchronized(searchCache) { peopleFirstCache[query.lowercase()] == true }

    /** Actors whose name matches the last search for this query (empty without TMDB). */
    fun searchPeople(query: String): List<app.tvremote.core.search.Person> =
        synchronized(searchCache) { if (searchCache.containsKey(query.lowercase())) peopleCache[query.lowercase()].orEmpty() else emptyList() }

    private val filmographyCache = java.util.concurrent.ConcurrentHashMap<Int, Pair<Long, app.tvremote.core.search.Filmography>>()
    private val castCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<app.tvremote.core.search.Person>>>()

    /** An actor's filmography seen in the last day, so their page draws at once. */
    fun knownFilmography(personId: Int) = filmographyCache[personId]?.takeIf { System.currentTimeMillis() - it.first < 24 * 3_600_000L }?.second?.let(::postersNow)

    /** An actor's shows and movies from TMDB (kept a day). Null when TMDB can't be reached. */
    suspend fun filmography(personId: Int): app.tvremote.core.search.Filmography? {
        knownFilmography(personId)?.let { return it }
        val t = tmdb ?: return null
        return tmdbCall { t.filmography(personId) }?.also { filmographyCache[personId] = System.currentTimeMillis() to it }?.let(::postersNow)
    }

    private val runYearsCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** A series' years as "2017–2022" (ended) or "2023–" (running), from TMDB, kept for the session. */
    fun knownRunYears(showId: String): String? = runYearsCache[showId]

    suspend fun runYears(showId: String): String? {
        runYearsCache[showId]?.let { return it }
        if (!showId.startsWith("tv/")) return null
        val t = tmdb ?: return null
        return tmdbCall { t.details(showId) }?.runYears()?.also { runYearsCache[showId] = it }
    }

    /** A title's main cast seen in the last day, so the row draws at once. */
    fun knownCast(showId: String) = castCache[showId]?.takeIf { System.currentTimeMillis() - it.first < TitleKeepMs }?.second

    /** A title's main cast from TMDB (kept a day). Empty for titles TMDB doesn't own. */
    suspend fun cast(showId: String): List<app.tvremote.core.search.Person> {
        if (!(showId.startsWith("tv/") || showId.startsWith("movie/"))) return emptyList()
        knownCast(showId)?.let { return it }
        val t = tmdb ?: return emptyList()
        return tmdbCall { t.cast(showId) }?.also { castCache[showId] = System.currentTimeMillis() to it; saveTitlesSoon() }.orEmpty()
    }

    /** A title's sharp, word-free wide pictures from TMDB, best rated first. null: couldn't ask. */
    suspend fun widePictures(showId: String): List<String>? {
        if (!showId.startsWith("tv/") && !showId.startsWith("movie/")) return emptyList()
        val t = tmdb ?: return emptyList()
        return tmdbCall { t.widePictures(showId) }
    }

    /** A recent result for this query, if there is one (kept 30 minutes). */
    fun cachedSearch(query: String): List<SearchHit>? = synchronized(searchCache) {
        searchCache[query.lowercase()]?.takeIf { System.currentTimeMillis() - it.first < 30 * 60_000L }?.second
    }

    /**
     * Searches TMDB (free), which also lists shows and movies that aren't out yet, so they can be
     * saved to My List. Without a TMDB key it falls back to one paid title search.
     */
    suspend fun search(query: String): List<SearchHit> {
        cachedSearch(query)?.let { return it }
        val hits = coroutineScope {
            val t = tmdb
            val api = async {
                runCatching {
                    if (t != null) {
                        // The same search call lists matching actors too (shown above the titles).
                        val saved = library.items.value.map { it.id }.toSet()
                        val found = t.searchAll(query, saved)
                        synchronized(searchCache) {
                            if (peopleCache.size > 60) { peopleCache.clear(); peopleFirstCache.clear() }
                            peopleCache[query.lowercase()] = found.people
                            peopleFirstCache[query.lowercase()] = found.peopleFirst
                        }
                        val hits = found.titles.take(12)
                            .map { item -> async { posterSeen(item.toShow()).let { s -> SearchHit(s, tmdbOptions(s.id)) } } }.awaitAll()
                        // Near-equal answers: one you can play on your apps moves up a place, never more
                        // (the best match stays first).
                        hits.withIndex().sortedBy { (i, h) -> if (i == 0) -1.0 else i + if (h.included.isEmpty()) 1.1 else 0.0 }.map { it.value }
                    } else searchClient().searchTitle(query, myApps)
                }
            }
            api.await().getOrThrow()
        }
        synchronized(searchCache) { searchCache[query.lowercase()] = System.currentTimeMillis() to hits }
        return hits
    }

    // ------------------------------------------------------------------------- posters
    // TMDB changes a title's main poster often before it's out, and its lists, search and title
    // record can each give a different one. So a title has one poster, looked at again once a day,
    // and every screen shows that one: whatever TMDB sends in between is set aside.
    private val posters = PosterBook(java.io.File(app.cacheDir, "posters.json"), scope)

    /** [show] as TMDB just sent it, with the poster every screen shows (this one, if none was seen today). */
    internal fun posterSeen(show: app.tvremote.core.search.Show): app.tvremote.core.search.Show {
        val path = PosterBook.path(show) ?: return posterNow(show)
        if (posters.seen(show.id, path)) library.updatePoster(show.id, show.poster)
        return posterNow(show)
    }

    /** [show] from a saved list or record, with the poster every screen shows. */
    internal fun posterNow(show: app.tvremote.core.search.Show): app.tvremote.core.search.Show = posters.apply(show)

    private fun postersNow(hits: List<SearchHit>): List<SearchHit> = hits.map { h -> posterNow(h.show).let { if (it === h.show) h else h.copy(show = it) } }

    private fun postersNow(f: app.tvremote.core.search.Filmography) = f.copy(credits = f.credits.map { c ->
        val path = posters.path("${c.item.mediaType}/${c.item.id}")
        if (path == null || path == c.item.posterPath) c else c.copy(item = c.item.copy(posterPath = path))
    })

    /** Whether a saved title's poster is due its daily look, or [shown] isn't the one other screens show. */
    fun posterDue(showId: String, shown: String?): Boolean =
        PosterBook.owns(showId) && (posters.due(showId) || posters.url(showId) != shown)

    /** The title's poster, asking TMDB again when it wasn't looked at today. The last one known when it can't be reached. */
    suspend fun posterToday(showId: String): String? {
        if (PosterBook.owns(showId) && posters.due(showId)) freshTitleInfo(showId)
        return posters.url(showId) ?: titleInfo(showId)?.poster
    }

    // What cards say beyond the list: how many seasons are out, and whether the poster has a name on it.
    private val facts = CardFacts(java.io.File(app.cacheDir, "card-facts.json"), scope)
    private val factsLoading = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<CardFacts.Entry?>>()

    /** What's known about this title's card, even if it's old; null when it was never looked at. */
    fun knownFacts(showId: String): CardFacts.Entry? = facts[showId]

    /** The same, asked again when it's more than a few days old. The last answer when TMDB can't be reached. */
    suspend fun cardFacts(showId: String): CardFacts.Entry? {
        val t = tmdb ?: return facts[showId]
        if (!PosterBook.owns(showId) || !facts.due(showId)) return facts[showId]
        val job = factsLoading.computeIfAbsent(showId) {
            // Started below: finishing (and leaving the map) while it's still being added isn't allowed.
            scope.async(BackgroundWork, kotlinx.coroutines.CoroutineStart.LAZY) { tmdbCall { t.titleFacts(showId) }?.let { facts.put(showId, it) } }
                .also { d -> d.invokeOnCompletion { factsLoading.remove(showId) } }
        }
        job.start()
        return job.await() ?: facts[showId]
    }

    /** Asks ahead for a title about to be listed, so its card is usually right the first time you see it. */
    private fun factsSoon(show: app.tvremote.core.search.Show) {
        if (PosterBook.owns(show.id) && facts.due(show.id)) scope.launch(BackgroundWork) { cardFacts(show.id) }
    }

    private val posterCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val posterLimit = kotlinx.coroutines.sync.Semaphore(3)

    private val titleCache = java.util.concurrent.ConcurrentHashMap<String, app.tvremote.core.search.Show>()

    /**
     * The one record of a title's name, year, poster and overview, from TMDB, for every screen.
     * Null for ids TMDB doesn't own or when it can't be reached (callers keep what they have).
     */
    suspend fun titleInfo(showId: String): app.tvremote.core.search.Show? {
        if (!(showId.startsWith("tv/") || showId.startsWith("movie/"))) return null
        titleCache[showId]?.let { return posterNow(it) }
        return freshTitleInfo(showId)
    }

    /** Whether a show is animated (TMDB's genre); null when that can't be found out now. */
    suspend fun isCartoon(showId: String, imdbId: String?): Boolean? {
        cartoons[showId]?.let { return it }
        val t = tmdb ?: return null
        val id = runCatching { tmdbSeriesId(showId, imdbId) }.getOrNull() ?: return null
        return tmdbCall { t.details(id) }?.isCartoon?.also { cartoons[showId] = it }
    }
    internal val cartoons = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private suspend fun freshTitleInfo(showId: String): app.tvremote.core.search.Show? {
        val t = tmdb ?: return null
        val item = tmdbCall { t.details(showId) } ?: return null
        return posterSeen(item.toShow()).also { titleCache[showId] = it; titleAt[showId] = System.currentTimeMillis(); saveTitlesSoon() }
    }

    // Cast and title records kept on the phone (two weeks), so a title you've opened before draws
    // its description and Cast row at once, even right after the app starts. Cache only: the
    // phone may clear it, and then they're asked for again.
    @kotlinx.serialization.Serializable
    private data class CastSnap(val id: Int, val name: String, val photo: String? = null, val character: String = "")
    @kotlinx.serialization.Serializable
    private data class TitleSnap(val info: app.tvremote.core.search.Show? = null, val infoAt: Long = 0, val cast: List<CastSnap>? = null, val castAt: Long = 0, val v: Int = 0, val pick: WidePick? = null)
    /** The wide picture chosen for a title's page ([pick]), and what it was chosen for: that poster, and TMDB's first wide picture. */
    @kotlinx.serialization.Serializable
    private data class WidePick(val poster: String, val wide: String, val pick: String)
    private val widePicks = java.util.concurrent.ConcurrentHashMap<String, WidePick>()

    /** The page's wide picture, if it was already chosen for this [poster] and [wide]. */
    fun knownWide(showId: String, poster: String?, wide: String?): String? =
        widePicks[showId]?.takeIf { it.poster == poster?.substringAfterLast('/') && it.wide == wide }?.pick

    fun keepWide(showId: String, poster: String, wide: String, pick: String) {
        widePicks[showId] = WidePick(poster.substringAfterLast('/'), wide, pick)
        saveTitlesSoon()
    }
    /** Goes up when a title's record or cast is read another way (2: wide pictures, and SNL's cast), so old ones are asked for again. */
    private val titleSnapV = 2
    private val titleAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val titlesFile by lazy { java.io.File(app.cacheDir, "titles.json") }
    private val titlesSaving = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun loadTitles() {
        val f = titlesFile
        if (!f.exists()) return
        val now = System.currentTimeMillis()
        val got = runCatching {
            browseJson.decodeFromString(kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), TitleSnap.serializer()), f.readText())
        }.getOrNull() ?: return
        for ((id, s) in got) {
            if (s.v != titleSnapV) continue
            if (s.info != null && now - s.infoAt < TitleKeepMs) { titleCache.putIfAbsent(id, s.info); titleAt.putIfAbsent(id, s.infoAt); s.pick?.let { widePicks.putIfAbsent(id, it) } }
            if (s.cast != null && now - s.castAt < TitleKeepMs) castCache.putIfAbsent(id, s.castAt to s.cast.map { CastPerson(it.id, it.name, it.photo, it.character) })
        }
    }

    /** Written a moment after the last new answer, so opening several titles is one write. */
    private fun saveTitlesSoon() {
        if (!titlesSaving.compareAndSet(false, true)) return
        scope.launch {
            delay(2000)
            titlesSaving.set(false)
            runCatching {
                val now = System.currentTimeMillis()
                val ids = (titleCache.keys + castCache.keys).toSet()
                val all = ids.mapNotNull { id ->
                    val info = titleCache[id]?.takeIf { now - (titleAt[id] ?: now) < TitleKeepMs }
                    val c = castCache[id]?.takeIf { now - it.first < TitleKeepMs }
                    if (info == null && c == null) null
                    else id to TitleSnap(info?.copy(seasons = null, streamingOptions = emptyMap()), titleAt[id] ?: now,
                        c?.second?.map { CastSnap(it.id, it.name, it.photo, it.character) }, c?.first ?: 0, titleSnapV, widePicks[id])
                }.sortedByDescending { maxOf(it.second.infoAt, it.second.castAt) }.take(600).toMap()
                val tmp = java.io.File(app.cacheDir, "titles.json.tmp")
                tmp.writeText(browseJson.encodeToString(kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), TitleSnap.serializer()), all))
                tmp.renameTo(titlesFile)
            }
        }
    }

    private val warmedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val warmLimit = kotlinx.coroutines.sync.Semaphore(2)

    /**
     * Fetches what a title's page waits on, ahead of a tap on its poster: description, its big picture, cast and
     * the first few headshots, a movie's where to watch, a show's episode list from TMDB (unless
     * My List already has it). TMDB only (free, never the paid catalog), in the background lane,
     * two titles at a time, each at most once in ten minutes.
     */
    fun warmTitle(id: String, isSeries: Boolean) {
        if (tmdb == null || !(id.startsWith("tv/") || id.startsWith("movie/"))) return
        val now = System.currentTimeMillis()
        val last = warmedAt[id]
        if (last != null && now - last < 10 * 60_000L) return
        warmedAt[id] = now
        if (warmedAt.size > 500) warmedAt.entries.removeIf { now - it.value > 10 * 60_000L }
        scope.launch(BackgroundWork) {
            warmLimit.withPermit {
                kotlinx.coroutines.coroutineScope {
                    launch { runCatching { titleInfo(id)?.let { bigPictureFor(app, this@DeviceHub, id, it.poster, it.wide) } } }
                    launch { runCatching { cast(id) }.getOrNull()?.let { c -> Prefetch.images(app, c.take(6).map { it.photo }) } }
                    if (!isSeries) launch { runCatching { availability(id) } }
                    else if (library.cached(id) == null) launch { runCatching { tmdbSeries(id) } }
                }
            }
        }
    }

    init {
        // Read on a background thread as the app starts, well before a title is tapped.
        scope.launch { runCatching { loadTitles() }; runCatching { posters.warm() } }
    }

    suspend fun posterFor(show: app.tvremote.core.search.Show): String? {
        // Titles with a TMDB id use TMDB's poster everywhere, so a show looks the same on every screen.
        if (show.id.startsWith("tv/") || show.id.startsWith("movie/")) return posterNow(show).poster ?: titleInfo(show.id)?.poster
        // Other catalogs' posters for some titles are missing or belong to another title: TMDB's,
        // matched by IMDb id, is reliable. Titles TMDB can't place keep the poster they have.
        val imdb = show.imdbId ?: return show.poster
        posterCache[imdb]?.let { return it.ifBlank { null } ?: show.poster }
        val url = posterLimit.withPermit { tmdbIdForImdb(imdb)?.let { titleInfo(it)?.poster } }
        posterCache[imdb] = url.orEmpty()
        return url ?: show.poster
    }

    /** Sorts saved options for your apps. No network, so it never needs the search key. */
    fun watchOptions(byCountry: Map<String, List<app.tvremote.core.search.StreamingOption>>) =
        StreamingSearch(prefs.searchApiKey.orEmpty()).options(byCountry, myApps)

    /** Your apps, your order for them, and the channels you get inside Prime Video. */
    val myApps: MyApps
        get() = MyApps(prefs.myServices, prefs.appOrder, prefs.primeChannels)

    /**
     * Your apps, their order or your Prime channels changed: every answer about where titles play
     * is worked out again (title pages, My List, Discover, alerts).
     */
    fun myAppsChanged() {
        providerCache.clear(); seasonAppsCache.clear()
        providerIdsFor = null
        browseLists.clear()
        library.reloadAll()
    }

    private var primeChannelList: List<PrimeChannel>? = null

    /** The channels sold inside Prime Video, most watched first, with their logos (looked up once). */
    suspend fun primeChannels(): List<PrimeChannel> {
        primeChannelList?.let { return it }
        val t = tmdb ?: return emptyList()
        return tmdbCall { t.primeChannels().takeIf { it.isNotEmpty() } }?.also { list ->
            primeChannelList = list
            list.forEach { c -> c.logo?.let { prefs.setIconUrl(channelIconKey(c.name), it) } }
        }.orEmpty()
    }

    /** The key a channel's logo is kept under, beside the apps' logos. */
    fun channelIconKey(channel: String) = "channel_" + MyApps.channelKey(channel)
}

/** A show paused this long, with nothing new from it, is treated as left over (see playingNow). */
internal const val STALE_PAUSE_MS = 20 * 60_000L

/** How long AirPlay gets to confirm a resume Companion reported before its paused item is set aside. */
private const val OTHER_APP_GRACE_MS = 3_000L

/** How long a device has to say it turned on or off before the app sends it again, and then before it gives up. */
private const val FIRST_POWER_MS = 10_000L
private const val SECOND_POWER_MS = 15_000L
/** After "off", how long a TV gets to finish before "on": over the network, over HDMI-CEC, and at most. */
private const val SETTLE_MS = 2_500L
private const val CEC_SETTLE_MS = 6_000L
private const val SETTLE_CAP_MS = 12_000L
/** How long after waking a stick it's woken again (after a quick off and on), or you're asked about the TV. */
private const val STICK_AGAIN_MS = 4_500L

/** What Look again found, and whether something is still missing. */
internal fun lookWords(seen: List<Pair<String, Boolean>>): Pair<String, Boolean> {
    fun list(l: List<String>) = when (l.size) { 1 -> "the ${l[0]}"; else -> "the " + l.dropLast(1).joinToString(", ") + " and " + l.last() }
    val here = seen.filter { it.second }.map { it.first }
    val gone = seen.filterNot { it.second }.map { it.first }
    return when {
        seen.isEmpty() -> "Nothing is set up in this room yet." to false
        gone.isEmpty() -> "Found ${list(here)}." to false
        here.isEmpty() -> "Searched the Wi-Fi. No answer from ${list(gone)}." to true
        else -> "Found ${list(here)}. No answer from ${list(gone)}." to true
    }
}
