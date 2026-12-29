package app.tvremote.devices

import app.tvremote.core.vizio.VizioClient
import app.tvremote.core.vizio.VizioInfo
import app.tvremote.core.vizio.VizioNotPairedException
import app.tvremote.core.vizio.VizioPairing
import app.tvremote.data.DevicePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.IOException

/** A Vizio TV found on the network: "ip:port" and what it says about itself. */
data class FoundVizio(val host: String, val info: VizioInfo) {
    val ip: String get() = host.substringBefore(':')
}

/**
 * The active room's Vizio TV, beside a Roku or Fire TV stick: it takes the room's power and
 * volume straight over the network, since the stick can only pass those on over HDMI-CEC (and
 * a Roku stick not at all). Plain HTTPS per command, like Roku, so nothing to keep alive. The
 * stick stays the room's player: the remote, apps and Play still go to it.
 */
class VizioLink(private val dpNow: () -> DevicePrefs, private val discovery: Discovery, private val deviceId: () -> String) : TvPanel {
    private val _isOn = MutableStateFlow<Boolean?>(null)
    /** Whether the Vizio's screen is on; null until it has answered. */
    override val isOn: StateFlow<Boolean?> = _isOn

    private val _status = MutableStateFlow(LinkStatus.OFFLINE)
    override val status: StateFlow<LinkStatus> = _status

    private val _volume = MutableStateFlow<RoomVolume?>(null)
    override val volume: StateFlow<RoomVolume?> = _volume

    override val brand = "Vizio"
    override val wakeHelp = "The Vizio isn't answering, so it's fully off. To let the app turn it on, set the TV to Quick Start: Settings > System > Power Mode."

    /** The room changed: forget what the last room's TV said. */
    override fun reset() { _isOn.value = null; _volume.value = null; _status.value = if (dpNow().vizioToken == null) LinkStatus.NOT_SET_UP else LinkStatus.OFFLINE }

    private val name: String get() = dpNow().vizioName ?: "The Vizio TV"

    private fun client(dp: DevicePrefs = dpNow()): VizioClient {
        val host = dp.vizioHost ?: throw NotSetUpException("The Vizio TV")
        val token = dp.vizioToken ?: throw NotSetUpException("The Vizio TV")
        return VizioClient(host, token)
    }

    /** Runs [block] against the TV; if it can't be reached, looks for it at a new address once. */
    private suspend fun <T> call(block: suspend (VizioClient) -> T): T {
        val dp = dpNow()
        try {
            return block(client(dp)).also { _status.value = LinkStatus.CONNECTED }
        } catch (e: NotSetUpException) {
            throw e
        } catch (e: VizioNotPairedException) {
            _status.value = LinkStatus.CONNECTED
            throw e
        } catch (e: IOException) {
            val moved = relocate(dp)
            if (moved == null) {
                _status.value = LinkStatus.OFFLINE
                throw IOException("Couldn't reach $name. If it's fully off, turn on Quick Start on the TV (Settings > System > Power Mode) so the app can wake it.", e)
            }
            return block(VizioClient(moved, dp.vizioToken)).also { _status.value = LinkStatus.CONNECTED }
        }
    }

    /** Finds the TV again by model after a router hands it a new address (only when that's unambiguous). */
    private suspend fun relocate(dp: DevicePrefs): String? {
        val old = dp.vizioHost ?: return null
        val model = dp.vizioModel ?: return null
        val match = runCatching { find() }.getOrDefault(emptyList()).filter { it.info.model == model }.singleOrNull() ?: return null
        if (match.host == old) return null
        dp.vizioHost = match.host
        return match.host
    }

    override suspend fun powerOn() {
        call { it.powerOn() }
    }

    override suspend fun powerOff() {
        call { it.powerOff() }
        dpNow().tvSaidOff = true
    }

    override suspend fun volumeStep(up: Boolean) = call { it.volumeStep(up) }
    override suspend fun mute() = call { it.muteToggle() }

    override suspend fun refreshVolume() {
        val dp = dpNow()
        if (dp.vizioToken == null) return
        val c = client(dp)
        val level = runCatching { c.volume() }.getOrNull() ?: return
        val muted = runCatching { c.isMuted() }.getOrNull() ?: false
        // The room may have changed while the TV answered.
        if (dpNow() === dp) _volume.value = RoomVolume(level, muted)
    }

    /** Asks the TV whether its screen is on. Null when it can't be reached (a TV without Quick Start drops off the network when off). */
    override suspend fun refreshPower(): Boolean? {
        val dp = dpNow()
        if (dp.vizioToken == null) return null
        // No search for a new address here: this runs every 15 s, and a TV in Eco mode is simply off.
        val on = runCatching { client(dp).isOn() }.getOrNull()
        // The room changed while it answered: that room's TV isn't this one.
        if (dpNow() !== dp) return on
        _status.value = if (on == null) LinkStatus.OFFLINE else LinkStatus.CONNECTED
        // Unreachable reads as off: with Quick Start off, the TV leaves the network in standby.
        _isOn.value = on ?: false
        if (on != null) dp.tvSaidOff = !on
        if (on == true) refreshVolume()
        return on
    }

    /** Waits for the screen to come on after [powerOn]. */
    suspend fun waitUntilOn(timeoutMs: Long = 12_000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (refreshPower() == true) return true
            delay(800)
        }
        return false
    }

    override suspend fun look(): Boolean {
        if (refreshPower() != null) return true
        relocate(dpNow())
        return refreshPower() != null
    }

    // ------------------------------------------------------------- setup

    /** Vizio TVs on this Wi-Fi: anything answering SmartCast's deviceinfo on 7345 or 9000. */
    suspend fun find(): List<FoundVizio> = coroutineScope {
        VizioClient.PORTS.map { port ->
            async {
                runCatching { discovery.scanPort(port) }.getOrDefault(emptyList()).map { ip ->
                    async(Dispatchers.IO) { runCatching { FoundVizio("$ip:$port", VizioClient("$ip:$port").deviceInfo()) }.getOrNull() }
                }.awaitAll().filterNotNull()
            }
        }.awaitAll().flatten().distinctBy { it.ip }
    }

    /** The one at an address typed in Settings, trying both ports. */
    suspend fun at(ip: String): FoundVizio? = withContext(Dispatchers.IO) {
        VizioClient.PORTS.firstNotNullOfOrNull { port -> runCatching { FoundVizio("$ip:$port", VizioClient("$ip:$port").deviceInfo()) }.getOrNull() }
    }

    /** Puts a PIN on [tv]'s screen. */
    suspend fun startPairing(tv: FoundVizio): VizioPairing = VizioClient(tv.host).startPairing(deviceId(), PAIR_NAME)

    /** Sends the PIN and, if it's right, saves [tv] as the active room's Vizio. */
    suspend fun finishPairing(tv: FoundVizio, pairing: VizioPairing, pin: String) {
        val token = VizioClient(tv.host).finishPairing(deviceId(), pairing, pin)
        val dp = dpNow()
        dp.vizioHost = tv.host
        dp.vizioToken = token
        dp.vizioName = tv.info.name ?: tv.info.model?.let { "Vizio $it" } ?: "Vizio TV"
        dp.vizioModel = tv.info.model
        _status.value = LinkStatus.CONNECTED
        _isOn.value = null
    }

    suspend fun cancelPairing(tv: FoundVizio) = VizioClient(tv.host).cancelPairing(deviceId(), PAIR_NAME)

    companion object {
        /** How the phone shows up in the TV's list of paired devices. */
        const val PAIR_NAME = "TV Remote"
    }
}
