package app.tvremote.devices

import app.tvremote.core.atv.AtvButton
import app.tvremote.core.roku.RokuApp
import app.tvremote.core.roku.RokuClient
import app.tvremote.core.roku.RokuControlOffException
import app.tvremote.core.roku.RokuInfo
import app.tvremote.core.samsung.WakeOnLan
import app.tvremote.data.Prefs
import app.tvremote.data.TvEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException

/** The Roku's own home screen, listed with the inputs. */
const val ROKU_HOME = "Home"

/** A Roku found on the network. */
data class FoundRoku(val ip: String, val info: RokuInfo)

/**
 * The Roku TV the remote is pointed at. Roku control is plain HTTP, so there's no connection
 * to keep alive: each press is one request. If the TV's address changes, it's found again by
 * its serial number.
 */
class RokuLink(private val prefs: Prefs, private val discovery: Discovery, private val scope: CoroutineScope) : SmartTv {
    override val kindName: String get() = if (isPlayer) "Roku" else "Roku TV"
    override val homeLabel = "Roku"

    private val _isOn = MutableStateFlow<Boolean?>(null)
    override val isOn: StateFlow<Boolean?> = _isOn
    private val _frontApp = MutableStateFlow<String?>(null)
    /** The channel (or input) in front; null on the Roku home screen. */
    override val frontApp: StateFlow<String?> = _frontApp
    /** True once the Roku has said what's in front (so null means its home screen, not "unknown"). */
    @Volatile var frontKnown = false; private set

    private val _status = MutableStateFlow(LinkStatus.NOT_SET_UP)
    override val status: StateFlow<LinkStatus> = _status

    /** False when the TV answers but won't take key presses ("Control by mobile apps" is limited). */
    private val _controlAllowed = MutableStateFlow(true)
    val controlAllowed: StateFlow<Boolean> = _controlAllowed

    /** The TV this link drives; set by the hub when the active TV changes. */
    @Volatile override var entry: TvEntry? = null
        set(v) {
            if (field?.id != v?.id) { saidAsleep = false; offFront = UNSET; _isOn.value = null; _controlAllowed.value = true; apps = emptyMap(); playingSeenAt = 0L; _frontApp.value = null; frontKnown = false }
            // Learning its MAC address or a new name isn't losing it: only another Roku or address is.
            val moved = field?.id != v?.id || field?.ip != v?.ip || field?.serial != v?.serial
            field = v
            if (v == null) _status.value = LinkStatus.NOT_SET_UP else if (moved) _status.value = LinkStatus.OFFLINE
        }

    /**
     * A Roku streaming player plugged into another TV (not a Roku TV). It reaches that TV's power
     * and volume only through HDMI-CEC, and can't switch the TV's inputs.
     */
    val isPlayer: Boolean get() = entry?.isTv == false

    private fun volumeOff() = IOException(
        "Volume on ${entry?.name ?: "this TV"}: use the TV's own remote. The TV didn't take volume from the Roku in the setup test " +
            "(Settings > the room > Test power & volume to try again).",
    )

    private fun client(): RokuClient = RokuClient((entry ?: throw NotSetUpException("The Roku TV")).ip)

    /** Runs [block] against the TV; if it can't be reached, looks for it at a new address once. */
    private suspend fun <T> call(block: suspend (RokuClient) -> T): T {
        try {
            return block(client()).also { _status.value = LinkStatus.CONNECTED; _controlAllowed.value = true }
        } catch (e: NotSetUpException) {
            throw e
        } catch (e: RokuControlOffException) {
            _status.value = LinkStatus.CONNECTED
            _controlAllowed.value = false
            throw e
        } catch (e: IOException) {
            val moved = relocate()
            if (moved == null) {
                _status.value = LinkStatus.OFFLINE
                throw IOException("Couldn't reach ${entry?.name ?: "the Roku TV"}. Is it plugged in and on Wi-Fi?", e)
            }
            return block(RokuClient(moved)).also { _status.value = LinkStatus.CONNECTED }
        }
    }

    /** Finds the TV again by serial number after a router hands it a new address. */
    private suspend fun relocate(thorough: Boolean = false): String? {
        val e = entry ?: return null
        val serial = e.serial ?: return null
        suspend fun among(all: suspend () -> List<FoundRoku>) = runCatching { all() }.getOrDefault(emptyList()).firstOrNull { it.info.serial == serial }
        val match = among { discovery.rokus(timeoutMs = 2000) }
            // Some routers don't pass the search on to the Roku: then every address is asked.
            ?: (if (thorough) among { discovery.rokusByAddress() } else null) ?: return null
        // You went to another room while it searched: that room's Roku isn't this one.
        if (match.ip == e.ip || entry?.id != e.id) return null
        prefs.updateTv(e.id) { it.copy(ip = match.ip) }
        entry = e.copy(ip = match.ip)
        return match.ip
    }

    // ------------------------------------------------------------------ keys

    @Volatile override var usedAt = 0L; private set

    suspend fun key(name: String) { usedAt = System.currentTimeMillis(); call { it.key(name) } }
    suspend fun longPress(name: String) = call { it.longPress(name) }
    override suspend fun typeText(text: String) = call { it.typeText(text) }

    override suspend fun press(button: AtvButton) = key(keyFor(button))
    override suspend fun tvKey(samsungKey: String) { keyForSamsung(samsungKey)?.let { key(it) } }
    override suspend fun volumeStep(up: Boolean) {
        if (entry?.cecVolume == false) throw volumeOff()
        key(if (up) "VolumeUp" else "VolumeDown")
    }
    override suspend fun mute() {
        if (entry?.cecVolume == false) throw volumeOff()
        key("VolumeMute")
    }
    override suspend fun goTo(input: String) = key(if (input == ROKU_HOME) "Home" else input)
    override suspend fun playPause() = key("Play")
    override suspend fun skip(forward: Boolean) = key(if (forward) "Fwd" else "InstantReplay")
    override suspend fun refreshState() { refresh() }

    override suspend fun longPress(button: AtvButton): Unit = when (button) {
        // Long-press Home on the Siri remote opens Control Center; the nearest Roku thing is Options.
        AtvButton.HOME -> key("Info")
        else -> longPress(keyFor(button))
    }

    // ----------------------------------------------------------------- power

    suspend fun refresh(): RokuInfo? {
        val asked = entry ?: return null
        // One lost answer on the Wi-Fi isn't a Roku that's gone: ask twice.
        var refused = false
        suspend fun ask() = runCatching { client().deviceInfo() }.onFailure { if (it is RokuControlOffException) refused = true }.getOrNull()
        val info = ask() ?: if (refused) null else { delay(600); ask() }
        if (entry?.id != asked.id) return null
        if (refused) {
            // It's right there: its "Control by mobile apps" setting turns the app away, even for questions.
            _status.value = LinkStatus.CONNECTED; _controlAllowed.value = false; refusedAll = true
            return null
        }
        if (refusedAll && info != null) { refusedAll = false; _controlAllowed.value = true }
        if (info == null) {
            // A Roku TV in deep standby drops off the network, which also means "off".
            _isOn.value = false
            _status.value = LinkStatus.OFFLINE
            return null
        }
        _status.value = LinkStatus.CONNECTED
        // A Roku player always says it's on, even with the TV off (it can't see the TV). Its
        // state comes only from what we saw: our own on/off, or something playing.
        if (info.isTv) { _isOn.value = info.isOn; prefs.devices(asked.id).tvSaidOff = !info.isOn }
        // A player that says it's asleep (anything but PowerOn, e.g. DisplayOff or Headless when
        // the TV went off) is off, whatever played a moment ago.
        else if (info.powerMode != null && !info.isOn) { _isOn.value = false; playingSeenAt = 0L; saidAsleep = true }
        // Asleep before and PowerOn now: it was woken (its own remote, the TV's, or a launch).
        else if (info.isOn && saidAsleep) { _isOn.value = true; saidAsleep = false }
        else if (System.currentTimeMillis() - playingSeenAt < PLAYER_ON_MS) _isOn.value = true
        // What's in front, for the status chip ("On · Netflix", "Home screen"). Only while it's on.
        if (!info.isTv || info.isOn) runCatching { client().activeApp() }
            // The Roku home screen is itself an app ("Roku Dynamic Menu", id 562859): that's "Home screen".
            .onSuccess { a ->
                val now = a?.takeUnless { isHomeScreen(it) }?.name?.takeIf { it.isNotBlank() }
                // Another app in front since the app turned the player off: someone woke it. (Its home
                // screen proves nothing: left alone, a Roku goes back there by itself after a few minutes.)
                if (!info.isTv && _isOn.value == false && offFront != UNSET && now != null && now != offFront) _isOn.value = true
                _frontApp.value = now; frontKnown = true
            }
        else { _frontApp.value = null; frontKnown = false }
        val e = entry
        if (e != null && ((info.mac != null && e.mac != info.mac) || e.isTv != info.isTv || (e.serial == null && info.serial != null))) {
            prefs.updateTv(e.id) { it.copy(mac = info.mac ?: it.mac, isTv = info.isTv, serial = it.serial ?: info.serial) }
            // Its serial number is how it's found again at a new address.
            entry = e.copy(mac = info.mac ?: e.mac, isTv = info.isTv, serial = e.serial ?: info.serial)
        }
        return info
    }

    /** It turned away even the question of what it is. */
    @Volatile private var refusedAll = false

    /** This player last said it was asleep, so a PowerOn after that means it woke up. */
    @Volatile private var saidAsleep = false

    override val cantSeeTv: Boolean get() = isPlayer

    /** Whether it's on. A player always says so itself, so for one it's what we know: null when nothing is. */
    override suspend fun refreshPower(): Boolean? = refresh()?.let { if (it.isTv) it.isOn else _isOn.value } ?: _isOn.value

    override suspend fun look(thorough: Boolean): Boolean {
        // Turning the app away counts: it's found, and the pad says which setting to change.
        fun here() = status.value == LinkStatus.CONNECTED
        refresh()
        if (here()) return true
        relocate(thorough)
        refresh()
        return here()
    }

    /**
     * Turns the TV on: PowerOn over the network (works while the TV is in standby with Fast TV
     * start on), with Wake-on-LAN for a TV whose Wi-Fi is asleep.
     */
    override suspend fun powerOn() {
        val e = entry ?: throw NotSetUpException("The Roku TV")
        if (isPlayer) {
            // A Roku player ignores PowerOn. Like a press on its own remote, Home wakes it, and
            // 1-Touch Play then turns the TV on and switches it to the Roku over HDMI-CEC. It took
            // the press, so the Roku is awake; whether the TV followed, it can't say (see cantSeeTv).
            call { it.key("Home") }
            saidAsleep = false
            _isOn.value = true
            return
        }
        var sent = runCatching { client().key("PowerOn") }
        // Not at its last address: it may just have moved.
        if (sent.isFailure && sent.exceptionOrNull() !is RokuControlOffException && relocate() != null) sent = runCatching { client().key("PowerOn") }
        sent.exceptionOrNull()?.let { if (it is RokuControlOffException) { _controlAllowed.value = false; throw it } }
        if (sent.isFailure) {
            val mac = e.mac ?: throw IOException("${e.name} is fully off. Turn on Fast TV start on the TV (Settings > System > Power) so the app can wake it.")
            WakeOnLan.send(mac, e.ip)
            // Once the network side wakes up, ask again so the screen comes on.
            val end = System.currentTimeMillis() + 15_000
            var up = false
            while (!up && System.currentTimeMillis() < end) {
                delay(1200)
                up = runCatching { client().key("PowerOn") }.isSuccess
            }
            if (!up) throw IOException("${e.name} isn't answering, so it may be fully off. Turn it on with its own remote, then turn on Fast TV start (Settings > System > Power) so the app can wake it.")
        }
        // Whether it's on is the TV's to say (refresh), not ours for having asked.
    }

    override suspend fun powerOff() {
        call { it.key("PowerOff") }
        // A Roku TV says so itself in a moment. A player never does: our own "off" is all there is.
        if (isPlayer) _isOn.value = false else entry?.let { prefs.devices(it.id).tvSaidOff = true }
        // Turned off on purpose: what played before mustn't count as "on" at the next check (a
        // player still says PowerOn, and "played in the last 30 minutes" would turn it back on,
        // leaving the status on "On · YouTube" while the pad and the TV are off).
        playingSeenAt = 0L
        offFront = if (frontKnown) _frontApp.value else UNSET
    }

    /** What was in front when the app turned this player off ([UNSET]: not known). */
    @Volatile private var offFront: String? = UNSET

    override suspend fun waitUntilOn(timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (refresh()?.isOn == true) return true
            delay(800)
        }
        return false
    }

    // ------------------------------------------------------------------ apps

    /** Installed apps, id to name (cached until the TV changes or [refresh] is asked for). */
    @Volatile private var apps: Map<String, String> = emptyMap()

    suspend fun apps(refresh: Boolean = false): Map<String, String> {
        if (!refresh && apps.isNotEmpty()) return apps
        return call { c -> c.apps() }.filter { it.type == "appl" }.associate { it.id to it.name }.also { apps = it }
    }

    suspend fun launch(appId: String, contentId: String? = null, mediaType: String? = null) {
        usedAt = System.currentTimeMillis()
        call { it.launch(appId, contentId, mediaType) }
        // Opening an app wakes a player (and the TV with it over HDMI-CEC): it's on now.
        if (isPlayer) _isOn.value = true
    }

    suspend fun player(): app.tvremote.core.roku.RokuPlayer? = runCatching { client().mediaPlayer() }.getOrNull()
        ?.also { if (it.playing) { playingSeenAt = System.currentTimeMillis(); if (isPlayer) _isOn.value = true } }

    /** When this Roku was last seen playing something. A player's pause long after that is likely the TV turned off. */
    @Volatile var playingSeenAt = 0L
        private set


    suspend fun activeApp(): RokuApp? = runCatching { call { it.activeApp() } }.getOrNull()

    suspend fun icon(appId: String): ByteArray? = runCatching { client().icon(appId) }.getOrNull()

    /** App icons for Now Playing, fetched once per app (an empty array: the Roku had none). */
    private val icons = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    /** [appId]'s icon if it's been fetched; otherwise starts fetching it and returns null. */
    fun iconNow(appId: String): ByteArray? {
        icons[appId]?.let { return it.takeIf { b -> b.isNotEmpty() } }
        icons[appId] = ByteArray(0)
        scope.launch { icon(appId)?.takeIf { it.isNotEmpty() }?.let { icons[appId] = it } ?: icons.remove(appId) }
        return null
    }

    /** True when the TV takes key presses; updates [controlAllowed]. */
    suspend fun checkControl(): Boolean = client().canControl().also { _controlAllowed.value = it; _status.value = LinkStatus.CONNECTED }

    companion object {
        val INPUTS = SmartTv.INPUTS

        /** How long after playback a Roku player still counts as on, and its pause as real. */
        const val PLAYER_ON_MS = 30 * 60_000L

        /** [offFront] when nothing was known. */
        private const val UNSET = "\u0000unset"

        /** The Roku key that does what [button] does on the Siri remote. */
        fun keyFor(button: AtvButton): String = when (button) {
            AtvButton.UP -> "Up"
            AtvButton.DOWN -> "Down"
            AtvButton.LEFT -> "Left"
            AtvButton.RIGHT -> "Right"
            AtvButton.SELECT -> "Select"
            AtvButton.MENU -> "Back"
            AtvButton.HOME -> "Home"
            AtvButton.PLAY_PAUSE -> "Play"
            AtvButton.VOLUME_UP -> "VolumeUp"
            AtvButton.VOLUME_DOWN -> "VolumeDown"
            AtvButton.CHANNEL_UP -> "ChannelUp"
            AtvButton.CHANNEL_DOWN -> "ChannelDown"
            AtvButton.SIRI -> "Search"
            AtvButton.SLEEP -> "PowerOff"
            AtvButton.WAKE -> "PowerOn"
            AtvButton.GUIDE -> "Info"
            AtvButton.PAGE_UP -> "Rev"
            AtvButton.PAGE_DOWN -> "Fwd"
            AtvButton.SCREENSAVER -> "Home"
        }

        /** Samsung remote key names (used by the TV remote page) to Roku keys. */
        fun keyForSamsung(key: String): String? = when (key) {
            "KEY_UP" -> "Up"; "KEY_DOWN" -> "Down"; "KEY_LEFT" -> "Left"; "KEY_RIGHT" -> "Right"
            "KEY_ENTER" -> "Select"; "KEY_RETURN" -> "Back"; "KEY_EXIT" -> "Home"; "KEY_HOME" -> "Home"
            "KEY_MENU" -> "Info"; "KEY_PLAY", "KEY_PAUSE" -> "Play"; "KEY_REWIND" -> "Rev"; "KEY_FF" -> "Fwd"; "KEY_REPLAY" -> "InstantReplay"
            "KEY_CHUP" -> "ChannelUp"; "KEY_CHDOWN" -> "ChannelDown"
            "KEY_VOLUP" -> "VolumeUp"; "KEY_VOLDOWN" -> "VolumeDown"; "KEY_MUTE" -> "VolumeMute"
            "KEY_POWER" -> "PowerOff"; "KEY_SOURCE" -> "InputTuner"
            else -> if (key.startsWith("KEY_HDMI")) "InputHDMI" + key.removePrefix("KEY_HDMI") else null
        }
    }
}

/** Roku's own home screen, which active-app reports as an app on newer Roku OS versions. */
internal fun isHomeScreen(a: app.tvremote.core.roku.RokuApp): Boolean =
    a.id == "562859" || a.type.equals("home", ignoreCase = true) || a.name.equals("Roku Dynamic Menu", ignoreCase = true) || a.name.equals("Home", ignoreCase = true)
