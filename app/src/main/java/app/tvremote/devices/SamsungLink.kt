package app.tvremote.devices

import app.tvremote.core.samsung.SamsungIpControl
import app.tvremote.core.samsung.SamsungRemote
import app.tvremote.core.samsung.SamsungRpcException
import app.tvremote.core.samsung.SamsungTvInfoApi
import app.tvremote.core.samsung.WakeOnLan
import app.tvremote.data.DevicePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * The Samsung TV. Uses two local interfaces and falls back between them:
 *  - IP Control (JSON-RPC, port 1516): power on from standby, direct input switching.
 *  - The remote-control WebSocket (port 8002): any remote key, works on every Tizen TV.
 * Wake-on-LAN is the last resort for power-on.
 */
class SamsungLink(private val prefs: DevicePrefs, private val discovery: Discovery, private val scope: CoroutineScope) {
    private val _status = MutableStateFlow(if (prefs.tvIp == null) LinkStatus.NOT_SET_UP else LinkStatus.OFFLINE)
    val status: StateFlow<LinkStatus> = _status

    private val _isOn = MutableStateFlow<Boolean?>(null)
    val isOn: StateFlow<Boolean?> = _isOn
    private val _answers = MutableStateFlow<Boolean?>(null)
    /** Whether the TV answered its last check: off but answering is standby (power wakes it at once). */
    val answers: StateFlow<Boolean?> = _answers
    /** The app can turn it on from fully off: IP Control, or Wake-on-LAN with its address known. */
    val canWake: Boolean get() = prefs.tvIpControlToken != null || prefs.tvMac != null

    private val mutex = Mutex()
    private var remote: SamsungRemote? = null

    private val ip: String get() = prefs.tvIp ?: throw NotSetUpException("The TV")

    private fun ipControl(): SamsungIpControl? = prefs.tvIpControlToken?.let { SamsungIpControl(ip, accessToken = it) }

    // ------------------------------------------------------------ connection

    private suspend fun ensureRemote(timeoutMs: Long = 6000): SamsungRemote = mutex.withLock {
        remote?.takeIf { it.isOpen }?.let { return it }
        _status.value = LinkStatus.CONNECTING
        val r = SamsungRemote(ip, "TV Remote", prefs.tvWsToken) { token -> prefs.tvWsToken = token }
        try {
            r.connect(timeoutMs)
        } catch (e: IOException) {
            _status.value = LinkStatus.OFFLINE
            throw e
        }
        remote = r
        lastUsed = System.currentTimeMillis()
        _status.value = LinkStatus.CONNECTED
        scope.launch {
            r.closed.await()
            if (remote === r) {
                remote = null
                _status.value = LinkStatus.OFFLINE
            }
        }
        r
    }

    /** Sends a remote key, reconnecting and retrying once if the socket had died. */
    suspend fun key(key: String) {
        val r = ensureRemote()
        lastUsed = System.currentTimeMillis()
        try {
            r.sendKey(key)
        } catch (e: IOException) {
            r.close()
            ensureRemote().sendKey(key)
        }
    }

    @Volatile private var lastUsed = 0L

    /**
     * Opens the TV connection in the background. A socket left idle while the phone slept
     * may be dead without knowing it, so an old one is replaced with a fresh one.
     */
    fun warmUp() {
        if (prefs.tvIp == null) return
        scope.launch {
            if (remote != null && System.currentTimeMillis() - lastUsed > 60_000) disconnect()
            runCatching { ensureRemote() }
        }
    }

    fun disconnect() {
        remote?.close()
        remote = null
    }

    fun reset() {
        disconnect()
        _status.value = if (prefs.tvIp == null) LinkStatus.NOT_SET_UP else LinkStatus.OFFLINE
    }

    // ---------------------------------------------------------------- pairing

    /** First WebSocket connection; the TV asks to allow this phone. */
    suspend fun pairRemote() {
        disconnect()
        ensureRemote(timeoutMs = 45_000)
    }

    /** IP Control pairing; the TV shows a prompt. Fails if "IP Remote" is off on the TV. */
    suspend fun pairIpControl(): Boolean {
        val token = SamsungIpControl(ip).pair()
        prefs.tvIpControlToken = token
        return true
    }

    // ------------------------------------------------------------------ power

    suspend fun refreshPower(): Boolean? {
        val info = SamsungTvInfoApi.fetch(ip)
        val viaIpc = if (info == null) ipControl()?.isPoweredOn() else null
        val on = when {
            info == null -> viaIpc ?: false
            else -> info.isOn
        }
        _answers.value = info != null || viaIpc != null
        if (info?.wifiMac != null && prefs.tvMac == null) prefs.tvMac = info.wifiMac
        _isOn.value = on
        if (_answers.value == true) prefs.tvSaidOff = !on
        return on
    }

    /**
     * Asks the TV and, when it doesn't answer at its last address, looks for it on the Wi-Fi by
     * its MAC address (nothing else about it is sure to be the same TV). True when it answers.
     */
    suspend fun look(): Boolean {
        if (prefs.tvIp == null) return false
        refreshPower()
        if (_answers.value == true) return true
        val mac = prefs.tvMac ?: return false
        val found = runCatching { discovery.samsungTvs() }.getOrDefault(emptyList()).firstOrNull { it.mac.equals(mac, ignoreCase = true) } ?: return false
        if (found.ip != prefs.tvIp) { prefs.tvIp = found.ip; disconnect() }
        refreshPower()
        return _answers.value == true
    }

    suspend fun powerOn() {
        val ipc = ipControl()
        val viaIpc = ipc != null && runCatching { ipc.powerOn() }.isSuccess
        if (!viaIpc) {
            val mac = prefs.tvMac
            // A TV in network standby still answers the WebSocket: KEY_POWER wakes it.
            val viaKey = SamsungTvInfoApi.fetch(ip)?.let { info ->
                if (!info.isOn) runCatching { key("KEY_POWER") }.isSuccess else true
            } ?: false
            if (!viaKey) {
                if (mac == null) throw IOException("TV is off and its network address (MAC) isn't known yet. Turn it on once with the TV remote while the app is open.")
                WakeOnLan.send(mac, ip)
            }
        }
        // Whether it's on is the TV's to say (refreshPower), not ours for having asked.
    }

    suspend fun powerOff() {
        val ipc = ipControl()
        if (ipc == null || !runCatching { ipc.powerOff() }.isSuccess) {
            val on = SamsungTvInfoApi.fetch(ip)?.isOn ?: true
            if (on) key("KEY_POWER")
        }
        prefs.tvSaidOff = true
    }

    /** Waits until the TV answers on the network after power-on (up to [timeoutMs]). */
    suspend fun waitUntilAwake(timeoutMs: Long = 20_000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val info = SamsungTvInfoApi.fetch(ip)
            if (info != null && info.isOn) { _answers.value = true; _isOn.value = true; prefs.tvSaidOff = false; return true }
            delay(700)
        }
        return false
    }

    // ----------------------------------------------------------------- inputs

    /**
     * Switches to an input such as "HDMI1". Tries IP Control first (direct, verifiable), then
     * the KEY_HDMIx remote key. Remembers which one works on this TV.
     */
    /**
     * Switches to [input] ("HDMI2"). Samsung has two ways to ask for an input and which one a
     * given TV honors varies; on some models one of them fails with "could not find HDMI 2".
     * So each attempt is checked against the input the TV reports, and the next way is tried
     * if it didn't take. The way that worked is remembered for next time.
     */
    suspend fun setInput(input: String) {
        val ipc = ipControl()
        val order = when {
            ipc == null -> listOf("ws")
            prefs.inputMethod == "ws" -> listOf("ws", "ipc")
            else -> listOf("ipc", "ws")
        }
        for (method in order) {
            val sent = try {
                if (method == "ipc") ipc!!.setInput(input) else key("KEY_$input")
                true
            } catch (e: SamsungRpcException) {
                false
            } catch (e: IOException) {
                false
            }
            if (!sent) continue
            val landed = verifyInput(input)
            if (landed != false) { // true, or the TV can't tell us: trust it
                prefs.inputMethod = method
                return
            }
        }
        // Last resort: step through the HDMI inputs one at a time until the TV reports the right one.
        if (ipc != null) repeat(4) {
            runCatching { key("KEY_HDMI") }
            if (verifyInput(input, tries = 2) == true) return
        }
        throw IOException("The TV wouldn't switch to ${prefs.inputLabel(input)}. Is the device on that input plugged in and on?")
    }

    /** True if the TV now reports [input], false if it reports another one, null if it can't say. */
    private suspend fun verifyInput(input: String, tries: Int = 4): Boolean? {
        val want = input.lowercase().filter { it.isLetterOrDigit() }
        repeat(tries) {
            kotlinx.coroutines.delay(700)
            val now = currentInput()?.lowercase()?.filter { it.isLetterOrDigit() } ?: return null
            if (!now.startsWith("hdmi") && now != "tv") return null // reported by device name; can't compare
            if (now == want) return true
        }
        return false
    }

    suspend fun currentInput(): String? = ipControl()?.currentInput()

    /** Opens the TV's own input picker. */
    suspend fun sourceMenu() = key("KEY_SOURCE")
}
