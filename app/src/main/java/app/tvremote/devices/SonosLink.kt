package app.tvremote.devices

import app.tvremote.core.sonos.SonosClient
import app.tvremote.data.DevicePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * Sonos volume. Every call is a self-contained HTTP request, so there is no connection to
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
        _volume.value = ((_volume.value ?: 20) + delta).coerceIn(0, 100)
        sendLock.withLock {
            val newLevel = call { it.changeVolume(delta) }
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
}
