package app.tvremote.devices

import app.tvremote.core.atv.AtvButton
import app.tvremote.core.googletv.GoogleTvLinks
import app.tvremote.core.googletv.GoogleTvNotPairedException
import app.tvremote.core.googletv.GoogleTvRemote
import app.tvremote.core.googletv.GtvKey
import app.tvremote.data.Prefs
import app.tvremote.data.TvEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * The room's Google TV. One connection stays open while the room is in use (the TV pings it
 * every few seconds and reports power, the app in front and the volume). If it drops, it comes
 * back on its own, and a command that hits a dead connection is sent again on a fresh one.
 */
class GoogleTvLink(
    private val prefs: Prefs,
    private val discovery: Discovery,
    private val scope: CoroutineScope,
    /** Whether to keep the connection open (the app or the notification is in use). */
    private val wanted: () -> Boolean,
) : SmartTv {
    override val kindName = "Google TV"
    override val homeLabel = "Google TV"

    private val _isOn = MutableStateFlow<Boolean?>(null)
    override val isOn: StateFlow<Boolean?> = _isOn

    private val _status = MutableStateFlow(LinkStatus.NOT_SET_UP)
    override val status: StateFlow<LinkStatus> = _status

    /** The app in front, by name when it's one we know ("Netflix"), else its package. */
    private val _app = MutableStateFlow<String?>(null)
    val app: StateFlow<String?> = _app
    override val frontApp: StateFlow<String?> get() = _app
    /** The TV no longer knows this phone: it has to be paired again in Settings. */
    @Volatile private var notPaired = false
    override val needsYou: String? get() = if (notPaired) "Needs pairing" else null

    /** The volume, when the TV reports it. */
    private val _volume = MutableStateFlow<RoomVolume?>(null)
    val volume: StateFlow<RoomVolume?> = _volume

    /** Last connection problem, for Settings. */
    @Volatile var lastError: String? = null; private set

    @Volatile private var remote: GoogleTvRemote? = null
    private val lock = Mutex()
    private var retry: Job? = null
    private var backoffMs = 3000L

    @Volatile override var entry: TvEntry? = null
        set(v) {
            val changed = field?.id != v?.id || field?.ip != v?.ip
            field = v
            if (changed) {
                remote?.close(); remote = null
                _isOn.value = null; _app.value = null; _volume.value = null
            }
            if (v == null) _status.value = LinkStatus.NOT_SET_UP
            else if (changed) _status.value = LinkStatus.OFFLINE
        }

    /** Opens the connection if it isn't open (called when the app or notification shows). */
    fun ensure() {
        if (entry == null || remote?.alive == true) return
        scope.launch { runCatching { connection() } }
    }

    fun disconnect() {
        retry?.cancel()
        remote?.close(); remote = null
        if (entry != null) _status.value = LinkStatus.OFFLINE
    }

    private suspend fun connection(): GoogleTvRemote {
        while (true) connectOnce()?.let { return it }
    }

    /** The open connection, or a new one. Null when the room changed meanwhile. */
    private suspend fun connectOnce(): GoogleTvRemote? = lock.withLock {
        remote?.takeIf { it.alive }?.let { return it }
        val e = entry ?: throw NotSetUpException("The Google TV")
        _status.value = LinkStatus.CONNECTING
        val r = try {
            open(e.ip)
        } catch (nf: GoogleTvNotPairedException) {
            notPaired = true
            fail(nf.message); throw nf
        } catch (io: IOException) {
            // The router may have given the TV a new address: find it by name and try there.
            val moved = relocate()
            if (moved == null) {
                // A Google TV that's fully off (no network standby) can't be reached at all.
                _isOn.value = false
                fail(io.message)
                throw IOException("Couldn't reach ${e.name}. Is it plugged in and on Wi-Fi?", io)
            }
            try { open(moved) } catch (io2: IOException) { _isOn.value = false; fail(io2.message); throw io2 }
        }
        // You went to another room while this one's TV was answering: its presses mustn't go here.
        if (entry?.id != e.id) { r.close(); return@withLock null }
        remote = r
        backoffMs = 3000L
        lastError = null
        notPaired = false
        _status.value = LinkStatus.CONNECTED
        publish(r)
        r
    }

    private suspend fun open(ip: String): GoogleTvRemote = withContext(Dispatchers.IO) {
        val r = GoogleTvRemote(ip, prefs.googleTvIdentity)
        r.onChange = { onChange(r) }
        r.connect()
        r
    }

    private fun fail(why: String?) {
        lastError = why
        _status.value = LinkStatus.OFFLINE
    }

    private fun onChange(r: GoogleTvRemote) {
        if (r !== remote) return
        if (!r.alive) {
            remote = null
            fail(r.lastError)
            // Come back on our own while someone is using the app; never hammer the TV.
            if (wanted() && entry != null && retry?.isActive != true) retry = scope.launch {
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
                runCatching { connection() }
            }
            return
        }
        publish(r)
    }

    private fun publish(r: GoogleTvRemote) {
        r.isOn?.let { on -> _isOn.value = on; entry?.let { prefs.devices(it.id).tvSaidOff = !on } }
        _app.value = r.currentApp?.let { GoogleTvLinks.packages[it] ?: it }
        val level = r.volumeLevel
        val max = r.volumeMax
        _volume.value = if (level != null && max != null && max > 0) RoomVolume(level, r.muted == true, max) else null
    }

    /** Finds the TV again by its name after a router hands it a new address. */
    private suspend fun relocate(): String? {
        val e = entry ?: return null
        val name = e.serial ?: return null
        val found = runCatching { discovery.googleTvs(2500) }.getOrDefault(emptyList())
        val match = found.firstOrNull { it.serviceName == name } ?: return null
        if (match.host == e.ip) return null
        prefs.updateTv(e.id) { it.copy(ip = match.host) }
        entry = e.copy(ip = match.host)
        return match.host
    }

    /** Runs [block] on the connection; if that connection turns out dead, once more on a fresh one. */
    private suspend fun <T> send(block: (GoogleTvRemote) -> T): T {
        val r = connection()
        return try {
            withContext(Dispatchers.IO) { block(r) }
        } catch (e: IOException) {
            r.close()
            val fresh = connection()
            withContext(Dispatchers.IO) { block(fresh) }
        }
    }

    suspend fun key(code: Int, direction: Int = GtvKey.SHORT) = send { it.key(code, direction) }
    suspend fun openLink(url: String) = send { it.openLink(url) }

    /** True when a text box on the TV has had focus in the last [withinMs]. */
    fun textFieldOpen(withinMs: Long = 120_000): Boolean =
        remote?.textFieldAt?.let { it > 0 && System.currentTimeMillis() - it < withinMs } == true

    // ------------------------------------------------------------------ SmartTv

    override suspend fun press(button: AtvButton) = key(keyFor(button))

    override suspend fun longPress(button: AtvButton) {
        val code = if (button == AtvButton.HOME) GtvKey.SETTINGS else keyFor(button)
        if (button == AtvButton.HOME) { key(code); return }
        key(code, GtvKey.START_LONG)
        delay(900)
        key(code, GtvKey.END_LONG)
    }

    override suspend fun tvKey(samsungKey: String) { keyForSamsung(samsungKey)?.let { key(it) } }
    override suspend fun volumeStep(up: Boolean) = key(if (up) GtvKey.VOLUME_UP else GtvKey.VOLUME_DOWN)
    override suspend fun mute() = key(GtvKey.VOLUME_MUTE)

    override suspend fun goTo(input: String) {
        if (input == ROKU_HOME) { key(GtvKey.HOME); return }
        val n = input.removePrefix("Input").removePrefix("HDMI").toIntOrNull() ?: return
        key(GtvKey.TV_INPUT_HDMI_1 + (n - 1).coerceIn(0, 3))
    }

    override suspend fun powerOn() {
        val e = entry ?: throw NotSetUpException("The Google TV")
        try { connection() } catch (io: IOException) {
            if (io is GoogleTvNotPairedException) throw io
            throw IOException("${e.name} is fully off, so the app can't wake it. On the TV, turn on network standby " +
                "(often in Settings > System > Power, called something like \"Wake on Wi-Fi\" or \"Network standby\").", io)
        }
        // The power key toggles, so press it only when the TV says it's off.
        if (_isOn.value != true) key(GtvKey.POWER)
        // It says itself when the screen is on.
    }

    override suspend fun powerOff() {
        if (refreshPower() != false) key(GtvKey.POWER)
        entry?.let { prefs.devices(it.id).tvSaidOff = true }
    }

    /**
     * The TV says whether it's on when it changes and when a connection opens. If the change got
     * lost, the old answer would stand (and the power key, which toggles, would undo what worked):
     * so ask on a fresh connection.
     */
    override suspend fun askPower(): Boolean? {
        if (entry == null) return null
        lock.withLock { val old = remote; remote = null; old?.close() }
        return refreshPower()
    }

    /** Opening the connection searches by itself when the TV isn't at its last address. */
    override suspend fun look(thorough: Boolean): Boolean { refreshPower(); return _status.value == LinkStatus.CONNECTED }

    override suspend fun refreshPower(): Boolean? {
        if (entry == null) return null
        return runCatching { connection(); _isOn.value }.getOrElse { _isOn.value }
    }

    override suspend fun waitUntilOn(timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        var fresh = System.currentTimeMillis() + 6000
        while (System.currentTimeMillis() < end) {
            val late = System.currentTimeMillis() > fresh
            if (late) fresh = System.currentTimeMillis() + 6000
            if ((if (late) askPower() else refreshPower()) == true) return true
            delay(700)
        }
        return false
    }

    override suspend fun typeText(text: String) = send { it.type(text) }
    override suspend fun playPause() = key(GtvKey.MEDIA_PLAY_PAUSE)
    override suspend fun skip(forward: Boolean) = key(if (forward) GtvKey.MEDIA_SKIP_FORWARD else GtvKey.MEDIA_SKIP_BACKWARD)
    override suspend fun refreshState() { refreshPower() }

    companion object {
        /** The Google TV key that does what [button] does on the Siri remote. */
        fun keyFor(button: AtvButton): Int = when (button) {
            AtvButton.UP -> GtvKey.DPAD_UP
            AtvButton.DOWN -> GtvKey.DPAD_DOWN
            AtvButton.LEFT -> GtvKey.DPAD_LEFT
            AtvButton.RIGHT -> GtvKey.DPAD_RIGHT
            AtvButton.SELECT -> GtvKey.DPAD_CENTER
            AtvButton.MENU -> GtvKey.BACK
            AtvButton.HOME, AtvButton.SCREENSAVER -> GtvKey.HOME
            AtvButton.PLAY_PAUSE -> GtvKey.MEDIA_PLAY_PAUSE
            AtvButton.VOLUME_UP -> GtvKey.VOLUME_UP
            AtvButton.VOLUME_DOWN -> GtvKey.VOLUME_DOWN
            AtvButton.CHANNEL_UP -> GtvKey.CHANNEL_UP
            AtvButton.CHANNEL_DOWN -> GtvKey.CHANNEL_DOWN
            AtvButton.SIRI -> GtvKey.SEARCH
            AtvButton.SLEEP -> GtvKey.SLEEP
            AtvButton.WAKE -> GtvKey.WAKEUP
            AtvButton.GUIDE -> GtvKey.GUIDE
            AtvButton.PAGE_UP -> GtvKey.MEDIA_REWIND
            AtvButton.PAGE_DOWN -> GtvKey.MEDIA_FAST_FORWARD
        }

        /** Samsung remote key names (used by the TV remote page) to Google TV keys. */
        fun keyForSamsung(key: String): Int? = when (key) {
            "KEY_UP" -> GtvKey.DPAD_UP; "KEY_DOWN" -> GtvKey.DPAD_DOWN
            "KEY_LEFT" -> GtvKey.DPAD_LEFT; "KEY_RIGHT" -> GtvKey.DPAD_RIGHT
            "KEY_ENTER" -> GtvKey.DPAD_CENTER; "KEY_RETURN" -> GtvKey.BACK
            "KEY_EXIT", "KEY_HOME" -> GtvKey.HOME; "KEY_MENU" -> GtvKey.SETTINGS
            "KEY_PLAY", "KEY_PAUSE" -> GtvKey.MEDIA_PLAY_PAUSE
            "KEY_REWIND" -> GtvKey.MEDIA_REWIND; "KEY_FF" -> GtvKey.MEDIA_FAST_FORWARD
            "KEY_CHUP" -> GtvKey.CHANNEL_UP; "KEY_CHDOWN" -> GtvKey.CHANNEL_DOWN
            "KEY_VOLUP" -> GtvKey.VOLUME_UP; "KEY_VOLDOWN" -> GtvKey.VOLUME_DOWN; "KEY_MUTE" -> GtvKey.VOLUME_MUTE
            "KEY_POWER" -> GtvKey.POWER; "KEY_SOURCE" -> GtvKey.TV_INPUT
            else -> key.removePrefix("KEY_HDMI").toIntOrNull()?.takeIf { key.startsWith("KEY_HDMI") }
                ?.let { GtvKey.TV_INPUT_HDMI_1 + (it - 1).coerceIn(0, 3) }
        }
    }
}
