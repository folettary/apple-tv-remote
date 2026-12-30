package app.tvremote.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import app.tvremote.core.atv.ClientIdentity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Everything the app remembers between launches. Pairings live here, so they survive restarts. */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("tvremote", Context.MODE_PRIVATE)

    private val _changes = MutableStateFlow(0)
    /** Ticks whenever a setting changes, so screens can refresh. */
    val changes: StateFlow<Int> = _changes

    private fun edit(block: SharedPreferences.Editor.() -> Unit) {
        sp.edit().apply(block).apply()
        _changes.value++
    }

    private fun str(key: String) = sp.getString(key, null)?.takeIf { it.isNotBlank() }

    /** Raw access for [DevicePrefs], which stores a room's devices under its own key prefix. */
    internal fun getStr(key: String) = str(key)
    internal fun putStr(key: String, v: String?) = edit { putString(key, v) }
    internal fun getInt(key: String, def: Int) = sp.getInt(key, def)
    internal fun putInt(key: String, v: Int) = edit { putInt(key, v) }

    /** The Living Room's devices: the original keys, untouched, so nothing set up is ever lost. */
    val living = DevicePrefs(this, "")

    /** A room's devices. Other rooms keep the same settings under "r_<room id>_". */
    fun devices(roomId: String): DevicePrefs = if (roomId == LIVING_ROOM) living else DevicePrefs(this, "r_${roomId}_")

    val identity: ClientIdentity
        get() {
            val name = "TV Remote (${Build.MODEL})"
            val dev = str("id_device") ?: ClientIdentity.randomMac().also { v -> edit { putString("id_device", v) } }
            val rp = str("id_rp") ?: ClientIdentity(name).rpId.also { v -> edit { putString("id_rp", v) } }
            return ClientIdentity(name = name, deviceId = dev, rpId = rp)
        }

    /**
     * The certificate Google TVs know this phone by. Made once and kept (it's in the backup):
     * a new one would mean pairing every Google TV again.
     */
    val googleTvIdentity: app.tvremote.core.googletv.GoogleTvIdentity
        @Synchronized get() {
            str("gtv_identity")?.let { app.tvremote.core.googletv.GoogleTvIdentity.decode(it) }?.let { return it }
            val made = app.tvremote.core.googletv.GoogleTvIdentity.generate()
            sp.edit().putString("gtv_identity", made.encode()).commit()
            return made
        }

    /**
     * The key Fire TVs know this phone by (ADB). Made once and kept (it's in the backup): a new
     * one would mean approving the phone on every Fire TV again.
     */
    val adbKey: app.tvremote.core.adb.AdbKey
        @Synchronized get() {
            str("adb_key")?.let { app.tvremote.core.adb.AdbKey.decode(it) }?.let { return it }
            val made = app.tvremote.core.adb.AdbKey.generate()
            sp.edit().putString("adb_key", made.encode()).commit()
            return made
        }

    // Living Room shortcuts (same keys as always).
    var atvName by living::atvName
    var atvHost by living::atvHost
    var atvPort by living::atvPort
    var atvServiceName by living::atvServiceName
    var atvCredentials by living::atvCredentials
    var airplayCredentials by living::airplayCredentials
    var tvIp by living::tvIp
    var tvName by living::tvName
    var tvMac by living::tvMac
    var tvWsToken by living::tvWsToken
    var tvIpControlToken by living::tvIpControlToken
    var appleTvInput by living::appleTvInput
    var inputMethod by living::inputMethod
    var sonosIp by living::sonosIp
    var sonosName by living::sonosName
    fun inputLabel(input: String): String = living.inputLabel(input)
    fun setInputLabel(input: String, label: String) = living.setInputLabel(input, label)

    /** Volume change per button press. */
    var volumeStep: Int
        get() = sp.getInt("vol_step", 2)
        set(v) = edit { putInt("vol_step", v) }

    // -------------------------------------------------------------- Search
    /** Key typed in Settings, else the one built into the app. */
    var searchApiKey: String?
        get() = str("search_key") ?: app.tvremote.BuildConfig.SEARCH_API_KEY.takeIf { it.isNotBlank() }
        set(v) = edit { putString("search_key", v) }
    var myServices: Set<String>
        get() = sp.getStringSet("my_services", null)
            ?: setOf("hbo", "netflix", "apple", "disney", "paramount", "peacock", "youtubetv", "prime")
        set(v) = edit { putStringSet("my_services", v) }
    /** Discover searches you finished (pressed Search or opened a result), newest first, at most 8. */
    var recentSearches: List<String>
        get() = str("recent_searches")?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
        set(v) = edit { putString("recent_searches", v.take(8).joinToString("\n")) }
    /** Your apps, best first (service ids). Apps it doesn't name come after, in the usual order. */
    var appOrder: List<String>
        get() = str("app_order")?.split(',')?.filter { it.isNotBlank() }.orEmpty()
        set(v) = edit { putString("app_order", v.joinToString(",")) }
    /** Channels you pay for inside Prime Video, by name ("MGM+"). Their titles count as yours and play in Prime Video. */
    var primeChannels: Set<String>
        get() = sp.getStringSet("prime_channels", null) ?: emptySet()
        set(v) = edit { putStringSet("prime_channels", v) }
    /**
     * Your YouTube TV channels (network names as TMDB gives them). YouTube TV doesn't share your
     * plan, so it starts as the base plan and you edit it. Shows on these can be recorded.
     */
    var yttvChannels: Set<String>
        get() = sp.getStringSet("yttv_channels", null) ?: app.tvremote.core.search.TvAirings.baseChannels.toSet()
        set(v) = edit { putStringSet("yttv_channels", v) }
    /** Play goes to a YouTube TV recording first when it's out sooner than streaming (for shows you record). */
    var preferYttv: Boolean
        get() = sp.getBoolean("prefer_yttv", true)
        set(v) = edit { putBoolean("prefer_yttv", v) }
    /** Title pages leave out rent, buy and add-ons when one of your apps has the title (or episode). */
    var hidePaidWhenMine: Boolean
        get() = sp.getBoolean("hide_paid_when_mine", true)
        set(v) = edit { putBoolean("hide_paid_when_mine", v) }
    /** Your birthday, for the house view: it's decorated that day. */
    var birthday: java.time.MonthDay?
        get() = str("birthday")?.let { runCatching { java.time.MonthDay.parse(it) }.getOrNull() }
        set(v) = edit { putString("birthday", v?.toString()) }
    /** A look the house view keeps whatever the date (a HouseLook id); null follows the calendar. */
    var houseLook: String?
        get() = str("house_look")
        set(v) = edit { putString("house_look", v) }
    /** YouTube TV is one of your apps, so its channel list counts. */
    val hasYttv: Boolean get() = "youtubetv" in myServices

    // ----------------------------------------------------------------- TVs
    /**
     * The TVs besides the Living Room (whose Apple TV, Samsung and Sonos settings above are
     * unchanged), as JSON. Living Room is always there and has the id [LIVING_ROOM].
     */
    var extraTvs: List<TvEntry>
        get() = str("extra_tvs")?.let { runCatching { tvJson.decodeFromString<List<TvEntry>>(it) }.getOrNull() } ?: emptyList()
        set(v) = edit { putString("extra_tvs", tvJson.encodeToString(v)) }

    fun updateTv(id: String, change: (TvEntry) -> TvEntry) {
        extraTvs = extraTvs.map { if (it.id == id) change(it) else it }
    }

    /**
     * Houses: groups of rooms, each on its own Wi-Fi. Before any were added, every room is in
     * [HOME] ("Home"), so existing setups need nothing.
     */
    var houses: List<House>
        get() = str("houses")?.let { runCatching { tvJson.decodeFromString<List<House>>(it) }.getOrNull() }
            ?.takeIf { it.isNotEmpty() } ?: listOf(House(HOME, "Home"))
        set(v) = edit { putString("houses", tvJson.encodeToString(v)) }

    fun updateHouse(id: String, change: (House) -> House) {
        houses = houses.map { if (it.id == id) change(it) else it }
    }

    /** The Living Room's house (other rooms keep theirs in [TvEntry.house]). */
    var livingHouse: String
        get() = str("living_house") ?: HOME
        set(v) = edit { putString("living_house", v) }

    /** Which TV the remote, Apps and Play go to. */
    var activeTvId: String
        get() = str("active_tv")?.takeIf { id -> id == LIVING_ROOM || extraTvs.any { it.id == id } } ?: LIVING_ROOM
        set(v) = edit { putString("active_tv", v) }

    /** The Living Room's name in the TV switcher. */
    var livingRoomName: String
        get() = str("living_name") ?: atvName ?: "Living Room"
        set(v) = edit { putString("living_name", v) }

    // ----------------------------------------------------------------- App
    var setupDone: Boolean
        get() = sp.getBoolean("setup_done", false)
        set(v) = edit { putBoolean("setup_done", v) }
    /** Keep the notification remote running. */
    var keepRunning: Boolean
        get() = sp.getBoolean("keep_running", true)
        set(v) = edit { putBoolean("keep_running", v) }
    /** What the phone's network looked like the last times a device couldn't be reached, newest first (Settings > a room > Advanced). */
    var connectionLog: List<String>
        get() = sp.getString("connection_log", null)?.split("\n\n")?.filter { it.isNotBlank() } ?: emptyList()
        set(v) = sp.edit().putString("connection_log", v.take(12).joinToString("\n\n")).apply()

    /** Wi-Fi networks where one of your devices has answered (subnet, gateway and DNS), so home counts even with everything off. */
    var homeNetworks: Set<String>
        get() = sp.getStringSet("home_networks", null) ?: emptySet()
        set(v) = sp.edit().putStringSet("home_networks", v).apply()
    /** Whether the last check found the phone on a network with your devices (arriving says "Remote ready"). */
    var wasHome: Boolean
        get() = sp.getBoolean("was_home", true)
        set(v) = sp.edit().putBoolean("was_home", v).apply()
    /** Phone volume keys control the Sonos while the app is open. */
    var volumeKeys: Boolean
        get() = sp.getBoolean("volume_keys", true)
        set(v) = edit { putBoolean("volume_keys", v) }
    /** Whether we've already asked Android to exempt the app from battery restrictions. */
    var batteryAsked: Boolean
        get() = sp.getBoolean("battery_asked", false)
        set(v) = edit { putBoolean("battery_asked", v) }
    /** Notify about new episodes, movies, and season dates in My List. */
    var episodeAlerts: Boolean
        get() = sp.getBoolean("episode_alerts", true)
        set(v) = edit { putBoolean("episode_alerts", v) }
    /** "showId|S2E5" for every episode already announced (or there before alerts started). */
    var alertedEpisodes: Set<String>
        get() = sp.getStringSet("alerted_episodes", null)?.toSet() ?: emptySet()
        set(v) = edit { putStringSet("alerted_episodes", v) }
    var alertsSeeded: Boolean
        get() = sp.getBoolean("alerts_seeded", false)
        set(v) = edit { putBoolean("alerts_seeded", v) }
    /** Seasons that already had dates or had started, by saved show id. Missing shows need a baseline. */
    var knownDateSeasons: Map<String, Set<Int>>
        get() = str("known_date_seasons")
            ?.let { runCatching { Json.decodeFromString<Map<String, Set<Int>>>(it) }.getOrNull() }
            .orEmpty()
        set(v) = sp.edit().putString("known_date_seasons", Json.encodeToString(v)).apply()
    var haptics: Boolean
        get() = sp.getBoolean("haptics", true)
        set(v) = edit { putBoolean("haptics", v) }
    /** After Play, switch to the Remote tab, where the Starting card follows the launch. */
    /** Moving what's playing to another room turns the old room off (the switch in the room sheet). */
    var moveTurnOff: Boolean
        get() = sp.getBoolean("move_turn_off", true)
        set(v) = edit { putBoolean("move_turn_off", v) }
    var remoteAfterPlay: Boolean
        get() = sp.getBoolean("remote_after_play", true)
        set(v) = edit { putBoolean("remote_after_play", v) }
    /** Apps seen landing on their title page on a device (key "device|service"): Play is pressed for you there. */
    fun pressPlayLearned(key: String, default: Boolean = false): Boolean = sp.getBoolean("autoplay_$key", default)
    fun setPressPlayLearned(key: String, learned: Boolean) = sp.edit().putBoolean("autoplay_$key", learned).apply()
    /** How long the app usually takes to start playing by itself on a device (ms), or null. */
    fun launchMs(key: String): Int? = sp.getInt("launchms_$key", -1).takeIf { it > 0 }
    fun setLaunchMs(key: String, ms: Int) = sp.edit().putInt("launchms_$key", ms).apply()
    /** The app drops a link on a cold start on this device, so it's sent again without waiting long. */
    fun resendNeeded(key: String): Boolean = sp.getBoolean("resend_$key", false)
    fun setResendNeeded(key: String, needed: Boolean) = sp.edit().putBoolean("resend_$key", needed).apply()
    /** A service's app icon URL (TMDB's logo), kept once found. */
    /** What last played in a room, by name (Now Playing keeps it across a restart). */
    fun lastNamed(roomId: String): String? = str("nowname_$roomId")
    fun setLastNamed(roomId: String, v: String) = sp.edit().putString("nowname_$roomId", v).apply()

    fun iconUrl(serviceId: String): String? = str("logo_$serviceId")
    fun setIconUrl(serviceId: String, url: String) = sp.edit().putString("logo_$serviceId", url).apply()

    /** The Living Room Apple TV's cached app list. */
    var cachedApps by living::cachedApps
}

const val LIVING_ROOM = "living"
/** The house every room starts in. */
const val HOME = "home"

/** A house: a group of rooms on one Wi-Fi. [networks] are fingerprints of the Wi-Fi where its devices answered. */
@Serializable
data class House(val id: String, val name: String, val networks: Set<String> = emptySet())

private val tvJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/**
 * A room besides the Living Room, and its smart TV if it has one. [kind] is "roku",
 * "googletv" or "firetv" when the room has one, else "room". For a Google TV, [serial] holds its
 * network service name, used to find it again if its address changes; for a Fire TV, its serial
 * number (ro.serialno), and [model] its model code.
 */
@Serializable
data class TvEntry(
    val id: String,
    val kind: String,
    val name: String,
    val ip: String,
    val serial: String? = null,
    val mac: String? = null,
    /** Friendly names for inputs, e.g. "InputHDMI2" to "Xbox". */
    val inputLabels: Map<String, String> = emptyMap(),
    /** Fire TV: its model code ("AFTMM"). */
    val model: String? = null,
    /** Fire TV or Roku: whether its volume keys change the TV's volume (null: not tested yet). */
    val cecVolume: Boolean? = null,
    /** Fire TV or Roku player: whether the TV turns off with it over HDMI-CEC (null: not tested yet). */
    val cecPowerOff: Boolean? = null,
    /** Fire TV: the key that turns it (and the TV) off: SLEEP (223) unless the power test found POWER (26) works better. */
    val offKey: Int? = null,
    /** Roku player: whether the TV turns on with it over HDMI-CEC (null: not tested yet). */
    val cecPowerOn: Boolean? = null,
    /** Roku: true for a Roku TV, false for a Roku player plugged into another TV (null: not known yet). */
    val isTv: Boolean? = null,
    /** The house this room is in. */
    val house: String = HOME,
    /** Fire TV: the token its own remote service gave for the PIN (null: buttons go over ADB). Never thrown away except with the Fire TV. */
    val remoteToken: String? = null,
) {
    fun inputLabel(input: String): String = inputLabels[input] ?: input.removePrefix("Input").replace("HDMI", "HDMI ")
}

/**
 * One room's devices: Apple TV, Samsung TV and Sonos settings, stored under [prefix]
 * ("" for the Living Room, so its original keys are used unchanged).
 */
class DevicePrefs internal constructor(val global: Prefs, private val prefix: String) {
    private fun str(key: String) = global.getStr(prefix + key)
    private fun put(key: String, v: String?) = global.putStr(prefix + key, v)

    val identity: ClientIdentity get() = global.identity
    val volumeStep: Int get() = global.volumeStep

    /**
     * The room's TV last said it was off, or was told to turn off from here. A TV that then stops
     * answering is off; one that goes quiet without that is only "not answering".
     */
    var tvSaidOff: Boolean
        get() = global.getInt(prefix + "tv_said_off", 0) == 1
        set(v) { if (v != tvSaidOff) global.putInt(prefix + "tv_said_off", if (v) 1 else 0) }

    // ------------------------------------------------------------ Apple TV
    var atvName: String?
        get() = str("atv_name")
        set(v) = put("atv_name", v)
    var atvHost: String?
        get() = str("atv_host")
        set(v) = put("atv_host", v)
    var atvPort: Int
        get() = global.getInt(prefix + "atv_port", 0)
        set(v) = global.putInt(prefix + "atv_port", v)
    /** mDNS instance name, used to find the Apple TV again if its address or port changes. */
    var atvServiceName: String?
        get() = str("atv_service")
        set(v) = put("atv_service", v)
    var atvCredentials: String?
        get() = str("atv_creds")
        set(v) = put("atv_creds", v)
    /** The Apple TV's own AirPlay pairing (for Now Playing). */
    var airplayCredentials: String?
        get() = str("atv_airplay_creds")
        set(v) = put("atv_airplay_creds", v)

    // ------------------------------------------------------------- Samsung
    var tvIp: String?
        get() = str("tv_ip")
        set(v) = put("tv_ip", v)
    var tvName: String?
        get() = str("tv_name")
        set(v) = put("tv_name", v)
    var tvMac: String?
        get() = str("tv_mac")
        set(v) = put("tv_mac", v)
    var tvWsToken: String?
        get() = str("tv_ws_token")
        set(v) = put("tv_ws_token", v)
    var tvIpControlToken: String?
        get() = str("tv_ipc_token")
        set(v) = put("tv_ipc_token", v)
    /** Which TV input the Apple TV is plugged into, e.g. "HDMI1" (Roku TVs: "InputHDMI1"). */
    var appleTvInput: String
        get() = str("atv_input") ?: "HDMI1"
        set(v) = put("atv_input", v)
    /** Friendly names for inputs, e.g. HDMI2 -> "Xbox". */
    fun inputLabel(input: String): String = str("label_$input") ?: input.removePrefix("Input").replace("HDMI", "HDMI ")
    fun setInputLabel(input: String, label: String) = put("label_$input", label)
    /** How input switching last worked on this TV: "ipc", "ws" or null if not yet known. */
    var inputMethod: String?
        get() = str("input_method")
        set(v) = put("input_method", v)

    // --------------------------------------------------------------- Vizio
    /**
     * A Vizio TV beside a Roku or Fire TV stick: "ip:port" of its SmartCast API. It takes the
     * room's power and volume, which a stick can only pass on over HDMI-CEC (or not at all).
     */
    var vizioHost: String?
        get() = str("vizio_host")
        set(v) = put("vizio_host", v)
    /** The pairing token from the PIN on the TV. Never thrown away except by removing the TV. */
    var vizioToken: String?
        get() = str("vizio_token")
        set(v) = put("vizio_token", v)
    var vizioName: String?
        get() = str("vizio_name")
        set(v) = put("vizio_name", v)
    /** Its model, to find it again if the router gives it a new address. */
    var vizioModel: String?
        get() = str("vizio_model")
        set(v) = put("vizio_model", v)

    // ------------------------------------------------------------------ LG
    /**
     * An LG webOS TV beside a Roku or Fire TV stick: its IP. Like the Vizio, it takes the room's
     * power and volume and says whether the TV is on.
     */
    var lgHost: String?
        get() = str("lg_host")
        set(v) = put("lg_host", v)
    /** The client key the TV gave when Allow was pressed. Never thrown away except by removing the TV. */
    var lgKey: String?
        get() = str("lg_key")
        set(v) = put("lg_key", v)
    var lgName: String?
        get() = str("lg_name")
        set(v) = put("lg_name", v)
    /** Its model, to find it again if the router gives it a new address. */
    var lgModel: String?
        get() = str("lg_model")
        set(v) = put("lg_model", v)
    /** Its wired and Wi-Fi MAC addresses, comma separated, for waking it from off. */
    var lgMacs: List<String>
        get() = str("lg_mac")?.split(',')?.filter { it.isNotBlank() }.orEmpty()
        set(v) = put("lg_mac", v.joinToString(",").ifBlank { null })

    // --------------------------------------------------------------- Sonos
    var sonosIp: String?
        get() = str("sonos_ip")
        set(v) = put("sonos_ip", v)
    var sonosName: String?
        get() = str("sonos_name")
        set(v) = put("sonos_name", v)
    /** Sonos level (0-100) to start at when the app turns this room on; null keeps the last level. */
    var startVolume: Int?
        get() = global.getInt(prefix + "start_vol", -1).takeIf { it in 0..100 }
        set(v) = global.putInt(prefix + "start_vol", v ?: -1)
    /** What happened the last time the app set the start volume (shown in Settings). */
    var startVolumeLog: String?
        get() = str("start_vol_log")
        set(v) = put("start_vol_log", v)

    /** Cached Apple TV app list as "bundle\tname" lines. */
    var cachedApps: Map<String, String>
        get() = str("apps")?.lines()?.mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }?.toMap()
            ?: emptyMap()
        set(v) = put("apps", v.entries.joinToString("\n") { "${it.key}\t${it.value}" })

    /** Forgets every device of this room (removing a room). */
    fun clear() {
        listOf("atv_name", "atv_host", "atv_service", "atv_creds", "atv_airplay_creds", "tv_ip", "tv_name", "tv_mac",
            "tv_ws_token", "tv_ipc_token", "atv_input", "input_method", "sonos_ip", "sonos_name", "apps", "start_vol_log", "vizio_host", "vizio_token", "vizio_name", "vizio_model",
            "lg_host", "lg_key", "lg_name", "lg_model", "lg_mac").forEach { put(it, null) }
        startVolume = null
    }
}
