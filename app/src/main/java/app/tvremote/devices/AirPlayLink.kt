package app.tvremote.devices

import app.tvremote.core.atv.AirPlayAuthException
import app.tvremote.core.atv.AirPlayMrp
import app.tvremote.core.atv.AtvNowPlaying
import app.tvremote.core.atv.HapCredentials
import app.tvremote.data.DevicePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

enum class AirPlayStatus { NOT_SET_UP, CONNECTING, CONNECTED, NEEDS_PAIRING, OFFLINE }

/**
 * The Apple TV's AirPlay remote-control session, kept open while the app is in use or the
 * notification remote is running. It carries what's playing (title, app, artwork, position)
 * and seeking. It tries the existing Apple TV pairing first; if the Apple TV wants a separate
 * AirPlay pairing, [status] says NEEDS_PAIRING until that's done once in Settings.
 */
class AirPlayLink(
    private val prefs: DevicePrefs,
    private val scope: CoroutineScope,
    private val wanted: () -> Boolean,
) {
    private val _status = MutableStateFlow(AirPlayStatus.NOT_SET_UP)
    val status: StateFlow<AirPlayStatus> = _status
    private val _nowPlaying = MutableStateFlow<AtvNowPlaying?>(null)
    val nowPlaying: StateFlow<AtvNowPlaying?> = _nowPlaying

    @Volatile private var mrp: AirPlayMrp? = null
    private var job: Job? = null

    /** Starts (or keeps) the session; safe to call often. */
    @Volatile private var retryNow = false

    fun ensure() {
        // Never cut a backoff short: each attempt opens three connections on the Apple TV, and
        // hammering it with sessions is exactly what makes it stop answering.
        if (job?.isActive == true) return
        peeking?.close()
        if (prefs.atvCredentials == null || prefs.atvHost == null) { _status.value = AirPlayStatus.NOT_SET_UP; return }
        if (_status.value == AirPlayStatus.NEEDS_PAIRING && prefs.airplayCredentials == null) return
        job = scope.launch { run() }
    }

    @Volatile private var peeking: AirPlayMrp? = null

    /**
     * What's playing, from one short session that closes again: for a room you're not in. Null when
     * nothing is, or the Apple TV doesn't answer in time. It never retries, pairs or changes a
     * pairing, and it makes way when the room's own session starts ([ensure]).
     */
    suspend fun peek(timeoutMs: Long = 4500): AtvNowPlaying? {
        if (job?.isActive == true) return _nowPlaying.value
        val host = prefs.atvHost ?: return null
        val creds = prefs.airplayCredentials ?: prefs.atvCredentials ?: return null
        val m = AirPlayMrp(host, AIRPLAY_PORT, prefs.identity, scope)
        peeking = m
        return try {
            withTimeoutOrNull(timeoutMs) {
                m.connect(HapCredentials.parse(creds))
                delay(300)
                runCatching { m.refresh() }
                val first = m.nowPlaying.filterNotNull().first { it.title != null || it.app != null }
                // The picture often comes in a second message.
                if (first.artwork != null || first.artworkUrl != null) first
                else withTimeoutOrNull(900) { m.nowPlaying.filterNotNull().first { it.artwork != null || it.artworkUrl != null } } ?: m.nowPlaying.value ?: first
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            m.close()
            if (peeking === m) peeking = null
        }
    }

    private suspend fun run() {
        var backoff = 2000L
        while (wanted()) {
            val host = prefs.atvHost ?: break
            val own = prefs.airplayCredentials
            val credsText = own ?: prefs.atvCredentials ?: break
            _status.value = AirPlayStatus.CONNECTING
            val m = AirPlayMrp(host, AIRPLAY_PORT, prefs.identity, scope)
            try {
                m.connect(HapCredentials.parse(credsText))
                mrp = m
                _status.value = AirPlayStatus.CONNECTED
                val upAt = System.currentTimeMillis()
                connectedAt = upAt
                // Ask for the current item right away instead of waiting for the Apple TV to push one.
                scope.launch { delay(500); runCatching { m.refresh() } }
                val relay = scope.launch { m.nowPlaying.collect { _nowPlaying.value = it } }
                m.closed.await()
                relay.cancel()
                // Only a session that lasted resets the wait: one the Apple TV keeps dropping
                // right away must not be reopened every 2 s, which makes it stop answering.
                if (System.currentTimeMillis() - upAt > 30_000L) backoff = 2000L
            } catch (e: AirPlayAuthException) {
                m.close()
                if (own == null) {
                    // The Apple TV wants its own AirPlay pairing: wait for it (Settings > Living Room).
                    _status.value = AirPlayStatus.NEEDS_PAIRING
                    break
                }
                _status.value = AirPlayStatus.NEEDS_PAIRING
                prefs.airplayCredentials = null
                break
            } catch (e: Exception) {
                m.close()
                lastFailure = "${java.text.SimpleDateFormat("h:mm:ss a", java.util.Locale.US).format(java.util.Date())}: ${e.message ?: e::class.simpleName}"
                _status.value = AirPlayStatus.OFFLINE
            } finally {
                lastSession = m.debug
                if (mrp === m) mrp = null
                _nowPlaying.value = null
            }
            // Wait out the backoff, but go again at once if something needs the session now.
            retryNow = false
            val until = System.currentTimeMillis() + backoff
            while (System.currentTimeMillis() < until && !retryNow) delay(250)
            backoff = (backoff * 2).coerceIn(10_000L, 120_000L)
        }
        if (_status.value == AirPlayStatus.CONNECTED || _status.value == AirPlayStatus.CONNECTING) _status.value = AirPlayStatus.OFFLINE
    }

    /** What the Apple TV last reported, raw, for the details view in Settings. */
    @Volatile private var lastFailure: String? = null
    @Volatile private var lastSession: String? = null
    val debug: String get() = buildString {
        append("Using ${if (prefs.airplayCredentials != null) "Now Playing pairing" else "remote pairing"}\n")
        mrp?.let { append(it.debug); return@buildString }
        append("Not connected (${_status.value.name.lowercase()})\n")
        lastFailure?.let { append("Last failure $it\n") }
        lastSession?.let { append("Last session: $it") }
    }

    /** Jumps to [seconds] in what's playing on the Apple TV. */
    suspend fun seek(seconds: Double) {
        val m = mrp ?: throw IOException("Now Playing isn't connected to the Apple TV yet")
        m.seek(seconds)
    }

    @Volatile private var connectedAt = 0L
    @Volatile private var staleRestartAt = 0L

    /**
     * Reopens the session when it has sent nothing since [since]. The Apple TV gives a session
     * a full snapshot when it opens, then often goes quiet: it sends "disconnected"
     * (SET_CONNECTION_STATE 3) and no updates after that, so a new app (Disney+) never shows up.
     * A fresh session is the reliable way to learn what's on now. It happens at most once every
     * 2 minutes, and never to a session younger than a minute, because reopening sessions in a
     * loop (build 270) is what makes the Apple TV stop answering.
     */
    fun restartIfQuietSince(since: Long) {
        val m = mrp ?: return
        val now = System.currentTimeMillis()
        if (m.lastMessageAt >= since || now - connectedAt < 60_000L || now - staleRestartAt < 120_000L) return
        staleRestartAt = now
        restart()
    }

    /** Asks the Apple TV for what's playing again; quietly does nothing when not connected. */
    suspend fun refresh() { runCatching { mrp?.refresh() } }

    /** One-time AirPlay pairing: the Apple TV shows a code. */
    suspend fun startPairing(): AirPlayMrp.Pairing {
        val host = prefs.atvHost ?: throw NotSetUpException("Apple TV")
        return AirPlayMrp(host, AIRPLAY_PORT, prefs.identity, scope).startPairing()
    }

    fun paired(creds: HapCredentials) {
        prefs.airplayCredentials = creds.serialize()
        restart()
    }

    /** Closes the session (leaving the room); [ensure] opens it again. */
    fun stop() {
        job?.cancel(); job = null
        mrp?.close(); mrp = null
        _nowPlaying.value = null
        if (_status.value == AirPlayStatus.CONNECTED || _status.value == AirPlayStatus.CONNECTING) _status.value = AirPlayStatus.OFFLINE
    }

    fun restart() {
        job?.cancel()
        mrp?.close()
        mrp = null
        _status.value = AirPlayStatus.CONNECTING
        job = null
        ensure()
    }

    companion object { const val AIRPLAY_PORT = 7000 }
}
