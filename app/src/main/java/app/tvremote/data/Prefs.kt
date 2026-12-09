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

    // ------------------------------------------------------------ Apple TV
    var atvName: String?
        get() = str("atv_name")
        set(v) = edit { putString("atv_name", v) }
    var atvHost: String?
        get() = str("atv_host")
        set(v) = edit { putString("atv_host", v) }
    var atvPort: Int
        get() = sp.getInt("atv_port", 0)
        set(v) = edit { putInt("atv_port", v) }
    /** mDNS instance name, used to find the Apple TV again if its address or port changes. */
    var atvServiceName: String?
        get() = str("atv_service")
        set(v) = edit { putString("atv_service", v) }
    var atvCredentials: String?
        get() = str("atv_creds")
        set(v) = edit { putString("atv_creds", v) }
    /** The Apple TV's own AirPlay pairing (for Now Playing), when it wanted one. */
    var airplayCredentials: String?
        get() = str("atv_airplay_creds")
        set(v) = edit { putString("atv_airplay_creds", v) }

    val identity: ClientIdentity
        get() {
            val name = "TV Remote (${Build.MODEL})"
            val dev = str("id_device") ?: ClientIdentity.randomMac().also { v -> edit { putString("id_device", v) } }
            val rp = str("id_rp") ?: ClientIdentity(name).rpId.also { v -> edit { putString("id_rp", v) } }
            return ClientIdentity(name = name, deviceId = dev, rpId = rp)
        }

    // ------------------------------------------------------------- Samsung
    var tvIp: String?
        get() = str("tv_ip")
        set(v) = edit { putString("tv_ip", v) }
    var tvName: String?
        get() = str("tv_name")
        set(v) = edit { putString("tv_name", v) }
    var tvMac: String?
        get() = str("tv_mac")
        set(v) = edit { putString("tv_mac", v) }
    var tvWsToken: String?
        get() = str("tv_ws_token")
        set(v) = edit { putString("tv_ws_token", v) }
    var tvIpControlToken: String?
        get() = str("tv_ipc_token")
        set(v) = edit { putString("tv_ipc_token", v) }
    /** Which HDMI input the Apple TV is plugged into, e.g. "HDMI1". */
    var appleTvInput: String
        get() = str("atv_input") ?: "HDMI1"
        set(v) = edit { putString("atv_input", v) }
    /** Friendly names for inputs, e.g. HDMI2 -> "Xbox". */
    fun inputLabel(input: String): String = str("label_$input") ?: input.replace("HDMI", "HDMI ")
    fun setInputLabel(input: String, label: String) = edit { putString("label_$input", label) }

    /** How input switching last worked on this TV: "ipc", "ws" or null if not yet known. */
    var inputMethod: String?
        get() = str("input_method")
        set(v) = edit { putString("input_method", v) }

    // --------------------------------------------------------------- Sonos
    var sonosIp: String?
        get() = str("sonos_ip")
        set(v) = edit { putString("sonos_ip", v) }
    var sonosName: String?
        get() = str("sonos_name")
        set(v) = edit { putString("sonos_name", v) }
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
    /** Phone volume keys control the Sonos while the app is open. */
    var volumeKeys: Boolean
        get() = sp.getBoolean("volume_keys", true)
        set(v) = edit { putBoolean("volume_keys", v) }
    /** Whether we've already asked Android to exempt the app from battery restrictions. */
    var batteryAsked: Boolean
        get() = sp.getBoolean("battery_asked", false)
        set(v) = edit { putBoolean("battery_asked", v) }
    /** Notify when a show in My Shows gets a new episode. */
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
    var haptics: Boolean
        get() = sp.getBoolean("haptics", true)
        set(v) = edit { putBoolean("haptics", v) }
    fun iconUrl(serviceId: String): String? = str("icon_$serviceId")
    fun setIconUrl(serviceId: String, url: String) = sp.edit().putString("icon_$serviceId", url).apply()

    /** Cached Apple TV app list as "bundle\tname" lines. */
    var cachedApps: Map<String, String>
        get() = str("apps")?.lines()?.mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }?.toMap()
            ?: emptyMap()
        set(v) = edit { putString("apps", v.entries.joinToString("\n") { "${it.key}\t${it.value}" }) }
}

const val LIVING_ROOM = "living"

private val tvJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** A TV added with "Add a TV". [kind] is "roku" (and later "googletv"). */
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
) {
    fun inputLabel(input: String): String = inputLabels[input] ?: input.removePrefix("Input").replace("HDMI", "HDMI ")
}
