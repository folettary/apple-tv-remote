package app.tvremote.devices

import app.tvremote.core.lg.LgClient
import app.tvremote.core.lg.LgNotPairedException
import app.tvremote.core.lg.LgPower
import app.tvremote.core.samsung.WakeOnLan
import app.tvremote.data.DevicePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** An LG TV found on the network: its IP and, when it said, its name and model. */
data class FoundLg(val ip: String, val name: String?, val model: String?)

/**
 * The active room's LG webOS TV, beside a Roku or Fire TV stick: it takes the room's power and
 * volume straight over the network, and says whether the TV is on, including when it's turned
 * off with its own remote (the TV pushes its power state over the open connection). The stick
 * stays the room's player: the remote, apps and Play still go to it.
 *
 * One connection is kept while the room is active, so volume presses don't each pay for a new
 * handshake; it's opened again on the next command if the TV drops it.
 */
class LgLink(private val dpNow: () -> DevicePrefs, private val discovery: Discovery, private val scope: CoroutineScope) : TvPanel {
    private val _isOn = MutableStateFlow<Boolean?>(null)
    override val isOn: StateFlow<Boolean?> = _isOn

    private val _status = MutableStateFlow(LinkStatus.OFFLINE)
    override val status: StateFlow<LinkStatus> = _status

    private val _volume = MutableStateFlow<RoomVolume?>(null)
    override val volume: StateFlow<RoomVolume?> = _volume

    override val brand = "LG"
    override val wakeHelp = "The LG isn't answering, so it's fully off. To let the app turn it on, turn on Turn on via Wi-Fi " +
        "(Settings > General > Devices > External Devices, or Connection > Mobile TV On on older TVs) and Quick Start+ (Settings > General > Additional Settings)."

    private val lock = Mutex()
    private var client: LgClient? = null
    /** Bumped on every room change, so a dropped connection from the old room changes nothing. */
    private var generation = 0

    private val name: String get() = dpNow().lgName ?: "The LG TV"

    override fun reset() {
        generation++
        client?.close(); client = null
        _isOn.value = null; _volume.value = null
        _status.value = if (dpNow().lgKey == null) LinkStatus.NOT_SET_UP else LinkStatus.OFFLINE
    }

    private fun onPower(dp: DevicePrefs, p: LgPower) { if (dpNow() !== dp) return; _isOn.value = p.isOn; dp.tvSaidOff = !p.isOn }

    /** The open connection to this room's LG, opening one (and listening for power changes) if needed. */
    private suspend fun conn(dp: DevicePrefs = dpNow()): LgClient = lock.withLock {
        val host = dp.lgHost ?: throw NotSetUpException("The LG TV")
        val key = dp.lgKey ?: throw NotSetUpException("The LG TV")
        client?.takeIf { it.isOpen && it.ip == host }?.let { return@withLock it }
        client?.close()
        val gen = generation
        val c = LgClient(host)
        c.connect(key)
        client = c
        _status.value = LinkStatus.CONNECTED
        runCatching { c.watchPower { onPower(dp, it) } }
        // On its own: a TV that never answers this mustn't hold up the press that's waiting.
        scope.launch { runCatching { c.watchVolume { v -> if (gen == generation) _volume.value = v?.let { RoomVolume(it.level, it.muted, it.max) } } } }
        // Learn its MAC addresses once, so the app can wake it from off.
        if (dp.lgMacs.isEmpty()) runCatching { c.macAddresses() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { dp.lgMacs = it }
        scope.launch {
            val why = c.closed.await()
            // Dropped by the TV (not closed by the app): it may have turned off. Look again.
            if (why != null && gen == generation) {
                lock.withLock { if (client === c) client = null }
                delay(1500)
                if (gen == generation) refreshPower()
            }
        }
        c
    }

    /** Runs [block] on the TV; if it can't be reached, looks for it at a new address once. */
    private suspend fun <T> call(block: suspend (LgClient) -> T): T {
        val dp = dpNow()
        try {
            return block(conn(dp))
        } catch (e: NotSetUpException) {
            throw e
        } catch (e: LgNotPairedException) {
            _status.value = LinkStatus.CONNECTED
            throw e
        } catch (e: IOException) {
            lock.withLock { client?.close(); client = null }
            relocate(dp)
            return try {
                block(conn(dp))
            } catch (e2: LgNotPairedException) {
                throw e2
            } catch (e2: IOException) {
                _status.value = LinkStatus.OFFLINE
                throw IOException("Couldn't reach $name. If it's fully off, the app can't reach it: on the TV, turn on Quick Start+ (Settings > General > Additional Settings).", e2)
            }
        }
    }

    /** Finds the TV again by model after a router hands it a new address (only when that's unambiguous). */
    private suspend fun relocate(dp: DevicePrefs) {
        val old = dp.lgHost ?: return
        val model = dp.lgModel ?: return
        val match = runCatching { discovery.lgTvs() }.getOrDefault(emptyList()).filter { it.model == model }.singleOrNull() ?: return
        if (match.ip != old) dp.lgHost = match.ip
    }

    /**
     * On: a TV that's on with only its screen off lights it; one that's off is woken with a
     * magic packet (needs Turn on via Wi-Fi on the TV). Stick-side HDMI-CEC also turns it on.
     */
    override suspend fun powerOn() {
        val dp = dpNow()
        dp.lgKey ?: throw NotSetUpException("The LG TV")
        // The magic packet goes first: asking a TV that's fully off would only wait for a timeout.
        val macs = dp.lgMacs
        macs.forEach { WakeOnLan.send(it, dp.lgHost) }
        val power = withTimeoutOrNull(3_000) { runCatching { conn(dp).powerState() }.getOrNull() }
        when {
            power?.screenOff == true -> call { it.turnOnScreen() }
            power?.isOn == true -> _isOn.value = true
            macs.isEmpty() -> throw IOException("The app doesn't know $name's network address yet, so it can't wake it. Turn the TV on once with its remote while the app is open.")
        }
    }

    override suspend fun powerOff() {
        call { it.turnOff() }
        dpNow().tvSaidOff = true
    }

    override suspend fun volumeStep(up: Boolean) = call { it.volumeStep(up) }
    override suspend fun mute() = call { it.muteToggle() }
    override suspend fun setVolume(level: Int): Boolean { call { it.setVolume(level) }; return true }

    override suspend fun refreshPower(): Boolean? {
        val dp = dpNow()
        if (dp.lgKey == null) return null
        // No search for a new address here: this runs every 15 s, and a TV that's fully off is simply off.
        val on = try {
            conn(dp).powerState().isOn
        } catch (e: LgNotPairedException) {
            _status.value = LinkStatus.CONNECTED
            null
        } catch (e: IOException) {
            lock.withLock { client?.close(); client = null }
            _status.value = LinkStatus.OFFLINE
            null
        }
        if (on != null) { _status.value = LinkStatus.CONNECTED; dp.tvSaidOff = !on }
        // Unreachable reads as off: without Quick Start+, the TV leaves the network when off.
        _isOn.value = on ?: false
        return on
    }

    override suspend fun look(): Boolean {
        if (refreshPower() != null) return true
        relocate(dpNow())
        return refreshPower() != null
    }

    // ------------------------------------------------------------- setup

    /** LG TVs on this Wi-Fi (on, or in Quick Start+). */
    suspend fun find(): List<FoundLg> = runCatching { discovery.lgTvs() }.getOrDefault(emptyList())

    /** The one at an address typed in Settings: anything with the LG ports open. */
    suspend fun at(ip: String): FoundLg? = withContext(Dispatchers.IO) {
        val open = listOf(LgClient.WSS_PORT, LgClient.WS_PORT).any { port ->
            runCatching { app.tvremote.core.net.HomeSockets.socket().use { it.connect(InetSocketAddress(ip, port), 1500) }; true }.getOrDefault(false)
        }
        if (open) FoundLg(ip, null, null) else null
    }

    /**
     * Asks [tv] to allow this phone ([onPrompt] once the question is on the TV) and, when Allow
     * is pressed, saves it as the active room's LG.
     */
    suspend fun pair(tv: FoundLg, onPrompt: () -> Unit) {
        val c = LgClient(tv.ip)
        try {
            val key = c.connect(null, allowPrompt = true, onPrompt = onPrompt)
            val model = tv.model ?: runCatching { c.modelName() }.getOrNull()
            val macs = runCatching { c.macAddresses() }.getOrDefault(emptyList())
            val dp = dpNow()
            lock.withLock { client?.close(); client = null }
            dp.lgHost = tv.ip
            dp.lgKey = key
            dp.lgName = tv.name ?: model?.let { "LG $it" } ?: "LG TV"
            dp.lgModel = model
            if (macs.isNotEmpty()) dp.lgMacs = macs
            _status.value = LinkStatus.CONNECTED
            _isOn.value = null
        } finally {
            c.close()
        }
    }
}
