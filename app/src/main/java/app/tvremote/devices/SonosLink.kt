package app.tvremote.devices

import app.tvremote.core.sonos.SonosClient
import app.tvremote.core.sonos.SonosMusic
import app.tvremote.core.sonos.SonosMusicReader
import app.tvremote.data.DevicePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * Sonos volume, and the music it plays on its own. Every call is a self-contained HTTP request, so there is no connection to
 * lose. Button presses are applied to a local value immediately and sent in order, so quick
 * repeated taps never get dropped or reordered.
 */
class SonosLink(
    private val prefs: DevicePrefs,
    private val discovery: Discovery,
    private val scope: CoroutineScope,
) {
    private val _volume = MutableStateFlow<Int?>(null)
    val volume: StateFlow<Int?> = _volume
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted
    private val _status = MutableStateFlow(if (prefs.sonosIp == null) LinkStatus.NOT_SET_UP else LinkStatus.OFFLINE)
    val status: StateFlow<LinkStatus> = _status

    private val sendLock = Mutex()
    private var pendingSet: Job? = null

    private fun client(): SonosClient = SonosClient(prefs.sonosIp ?: throw NotSetUpException("The Sonos"))

    private suspend fun <T> call(block: suspend (SonosClient) -> T): T {
        return try {
            block(client()).also { _status.value = LinkStatus.CONNECTED }
        } catch (e: IOException) {
            if (e is NotSetUpException) throw e
            // The speaker may have a new address; look for it once and retry.
            val again = discovery.sonos().firstOrNull { it.room == prefs.sonosName }
            if (again != null && again.ip != prefs.sonosIp) {
                prefs.sonosIp = again.ip
                return block(client()).also { _status.value = LinkStatus.CONNECTED }
            }
            _status.value = LinkStatus.OFFLINE
            throw e
        }
    }

    suspend fun refresh() {
        if (prefs.sonosIp == null) return
        runCatching {
            _volume.value = call { it.volume() }
            _muted.value = call { it.isMuted() }
        }
    }

    /** When a volume change last came from you in the app (buttons or slider). */
    @Volatile var userChangedAt = 0L
        private set

    suspend fun change(steps: Int) {
        userChangedAt = System.currentTimeMillis()
        val delta = steps * prefs.volumeStep
        // Shown at once, when there's a level to go from; never a guess.
        _volume.update { v -> v?.let { (it + delta).coerceIn(0, 100) } }
        sendLock.withLock {
            val newLevel = try { call { it.changeVolume(delta) } } catch (e: IOException) {
                _volume.update { v -> v?.let { (it - delta).coerceIn(0, 100) } }
                throw e
            }
            _volume.value = newLevel
        }
        // Like a real remote, turning it up unmutes. Ask the Sonos itself: the cached flag can be
        // stale when something else (the TV, the Sonos app) muted it.
        if (delta > 0) {
            val muted = runCatching { call { it.isMuted() } }.getOrDefault(_muted.value)
            _muted.value = muted
            if (muted) setMuted(false)
        }
    }

    /** The Sonos's level right now, asked of the speaker itself; null when it can't be reached. */
    suspend fun levelNow(): Int? = runCatching { call { it.volume() } }.getOrNull()?.also { _volume.value = it }

    /** Whether the Sonos is muted right now, asked of the speaker; null when it can't be reached. */
    suspend fun mutedNow(): Boolean? = runCatching { call { it.isMuted() } }.getOrNull()?.also { _muted.value = it }

    /** Sets an exact level and waits for it (unlike [set], which is for the slider). */
    suspend fun setNow(level: Int) {
        _volume.value = level
        sendLock.withLock { call { it.setVolume(level) } }
    }

    /** For the slider: shows the new value immediately and sends only the latest one. */
    fun set(level: Int) {
        userChangedAt = System.currentTimeMillis()
        _volume.value = level
        pendingSet?.cancel()
        pendingSet = scope.launch {
            delay(60)
            sendLock.withLock { runCatching { call { it.setVolume(level) } } }
        }
    }

    /** Shows [level] while it's being reached another way (volume presses over HDMI). */
    fun show(level: Int) {
        userChangedAt = System.currentTimeMillis()
        _volume.value = level
    }

    suspend fun setMuted(mute: Boolean) {
        _muted.value = mute
        call { it.setMuted(mute) }
    }

    suspend fun toggleMute() = setMuted(!_muted.value)

    fun reset() {
        _status.value = if (prefs.sonosIp == null) LinkStatus.NOT_SET_UP else LinkStatus.OFFLINE
        scope.launch { refresh() }
    }

    // ---------------------------------------------------------------- music

    private val _music = MutableStateFlow<SonosMusic?>(null)
    /**
     * The music on it (Spotify, AirPlay, radio), kept up by [lookForMusic]. Null while it's silent or
     * playing the TV. Paused music stays for [PAUSED_STAYS_MS]; one that was already paused when
     * first seen could be from last week, so it doesn't count.
     */
    val music: StateFlow<SonosMusic?> = _music

    private var reader: Pair<String, SonosMusicReader>? = null
    private val lookLock = Mutex()
    private var playedAt = 0L
    private var heardAt = 0L
    /** What a button just asked for, shown until the speaker says so itself. */
    @Volatile private var asked: Pair<Boolean, Long>? = null
    @Volatile private var pretending = false
    /** Which way the last skip went, so the next record comes in from that side. */
    @Volatile var skippedBack = false
        private set

    /** Tests put music here themselves. */
    internal fun pretendMusic(m: SonosMusic?) { pretending = true; _music.value = m }

    private fun reader(): SonosMusicReader? {
        val ip = prefs.sonosIp ?: return null
        return reader?.takeIf { it.first == ip }?.second ?: SonosMusicReader(ip).also { reader = ip to it }
    }

    /** Asks the speaker what it's playing. False when it couldn't be reached (never searches for it: volume does). */
    suspend fun lookForMusic(): Boolean = lookLock.withLock {
        if (pretending) return true
        val r = reader() ?: run { _music.value = null; return true }
        val now = System.currentTimeMillis()
        // Away for a while: what it played then is old news.
        if (now - heardAt > LOST_MS) _music.value = null
        val m = try { r.read() } catch (e: IOException) { return false }
        heardAt = System.currentTimeMillis()
        // The TV has the speaker, or it's silent: whatever was paused is over.
        if (m == null) { playedAt = 0L; asked = null; _music.value = null; return true }
        if (!m.paused) playedAt = heardAt
        val a = asked?.takeIf { heardAt - it.second < 4000 }
        if (a == null || a.first == m.paused) asked = null
        val shown = if (a != null) m.copy(paused = a.first) else m
        val old = _music.value
        _music.value = when {
            shown.paused && heardAt - playedAt > PAUSED_STAYS_MS -> null
            // Its clock counts whole seconds: while ours agrees, keep ours, so the time never stutters.
            old != null && old.copy(positionMs = null, atMs = 0) == shown.copy(positionMs = null, atMs = 0) &&
                kotlin.math.abs((old.positionNow(shown.atMs) ?: 0) - (shown.positionMs ?: 0)) < 1800 -> old
            else -> shown
        }
        return true
    }

    /** Pauses or plays the music. */
    suspend fun toggleMusic() {
        val m = _music.value ?: return
        val pause = !m.paused
        val now = System.currentTimeMillis()
        asked = pause to now
        _music.value = m.copy(paused = pause, positionMs = m.positionNow(now), atMs = now)
        tell { if (pause) it.pause(stop = !m.canPause) else it.play() }
    }

    suspend fun skipMusic(forward: Boolean) {
        val m = _music.value ?: return
        if (if (forward) !m.canNext else !m.canPrevious) return
        skippedBack = !forward
        tell { if (forward) it.next() else it.previous() }
        // The new song shows as soon as the speaker has it.
        scope.launch {
            for (wait in longArrayOf(250, 400, 700, 1200)) {
                delay(wait); lookForMusic()
                if (!m.sameSong(_music.value)) break
            }
            delay(1500); skippedBack = false
        }
    }

    private suspend fun tell(block: suspend (SonosMusicReader) -> Unit) {
        if (pretending) return
        try { reader()?.let { block(it) } } catch (e: IOException) { asked = null; scope.launch { lookForMusic() }; throw e }
    }

    private companion object {
        const val PAUSED_STAYS_MS = 10 * 60_000L
        /** Not heard from for this long (its answers stopped, or the app was away): nothing to show. */
        const val LOST_MS = 45_000L
    }
}
