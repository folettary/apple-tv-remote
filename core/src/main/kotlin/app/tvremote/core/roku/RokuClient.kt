package app.tvremote.core.roku

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What a Roku says about itself (query/device-info). */
data class RokuInfo(
    val name: String,
    val model: String,
    val serial: String?,
    val isTv: Boolean,
    /** "PowerOn" when the screen is on; "DisplayOff", "Ready", "Headless" and so on when it's off. */
    val powerMode: String?,
    val wifiMac: String?,
    val ethernetMac: String?,
    val networkType: String?,
    val supportsWakeOnWlan: Boolean,
) {
    val isOn: Boolean get() = powerMode.equals("PowerOn", ignoreCase = true)
    /** The MAC address of whichever network the Roku is using, for Wake-on-LAN. */
    val mac: String? get() = if (networkType.equals("ethernet", true)) ethernetMac ?: wifiMac else wifiMac ?: ethernetMac
}

data class RokuApp(val id: String, val name: String, val type: String)

/** The Roku refused a command because "Control by mobile apps" isn't set to allow it. */
class RokuControlOffException : IOException(
    "The Roku TV isn't letting the app press buttons. On the TV: Settings > System > Advanced system settings > " +
        "Control by mobile apps > Network access, then choose Enabled (or Permissive).",
)

/**
 * [state] is Roku's: play, pause, buffer, startup, close, stop or none. Times in ms. [appId] is the
 * channel id (12 for Netflix). Roku never says the title: ECP has no field for it.
 */
data class RokuPlayer(val state: String, val app: String?, val positionMs: Long?, val durationMs: Long?, val appId: String? = null) {
    val playing get() = state == "play" || state == "buffer"
    val paused get() = state == "pause"
}

/**
 * Roku External Control Protocol: plain HTTP on port 8060. No pairing; the only gate is
 * the TV's "Control by mobile apps" setting, which must allow key presses.
 */
class RokuClient(
    val ip: String,
    private val http: OkHttpClient = LanHttp.client.newBuilder().readTimeout(5, TimeUnit.SECONDS).build(),
    private val base: HttpUrl = "http://$ip:8060/".toHttpUrl(),
) {
    private val empty = ByteArray(0).toRequestBody("text/plain".toMediaType())

    private suspend fun post(path: String, query: Map<String, String> = emptyMap()) = withContext(Dispatchers.IO) {
        val url = base.newBuilder().addEncodedPathSegments(path).apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        http.newCall(Request.Builder().url(url).post(empty).build()).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw RokuControlOffException()
            if (!r.isSuccessful) throw IOException("The Roku TV said no (${r.code}).")
        }
    }

    private suspend fun getBytes(path: String): ByteArray = withContext(Dispatchers.IO) {
        val url = base.newBuilder().addEncodedPathSegments(path).build()
        http.newCall(Request.Builder().url(url).get().build()).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw RokuControlOffException()
            if (!r.isSuccessful) throw IOException("The Roku TV said no (${r.code}).")
            r.body?.bytes() ?: ByteArray(0)
        }
    }

    private suspend fun get(path: String): String = String(getBytes(path))

    // ------------------------------------------------------------------ keys

    /** Presses one key, e.g. "Home", "Select", "VolumeUp", "InputHDMI2", "PowerOn". */
    suspend fun key(name: String) = post("keypress/$name")
    suspend fun keyDown(name: String) = post("keydown/$name")
    suspend fun keyUp(name: String) = post("keyup/$name")

    /** Holds a key the way a long press on the real remote does. */
    suspend fun longPress(name: String, holdMs: Long = 900) {
        keyDown(name)
        try { delay(holdMs) } finally { keyUp(name) }
    }

    /** Types into whatever on-screen keyboard the Roku is showing, one letter at a time. */
    suspend fun typeText(text: String, clearFirst: Int = 0) {
        repeat(clearFirst) { key("Backspace") }
        for (ch in text) {
            // Lit_ takes the character URL-encoded in the path, e.g. Lit_%20 for a space.
            post("keypress/Lit_" + java.net.URLEncoder.encode(ch.toString(), "UTF-8").replace("+", "%20"))
            delay(40)
        }
    }

    // ---------------------------------------------------------------- apps

    /** Opens an app, optionally straight to a title ([contentId] in that app's own ids). */
    suspend fun launch(appId: String, contentId: String? = null, mediaType: String? = null) {
        val q = buildMap {
            if (!contentId.isNullOrBlank()) put("contentId", contentId)
            if (!contentId.isNullOrBlank() && !mediaType.isNullOrBlank()) put("mediaType", mediaType)
        }
        post("launch/$appId", q)
    }

    suspend fun apps(): List<RokuApp> = parseApps(get("query/apps"))

    suspend fun activeApp(): RokuApp? = parseApps(get("query/active-app")).firstOrNull()

    suspend fun icon(appId: String): ByteArray = getBytes("query/icon/$appId")

    suspend fun deviceInfo(): RokuInfo = parseDeviceInfo(get("query/device-info"))

    /** What's playing: the app, play or pause, and where it is (query/media-player). */
    suspend fun mediaPlayer(): RokuPlayer = parsePlayer(get("query/media-player"))

    /**
     * True when the TV takes key presses. query/icon is gated by the same setting as keypress
     * (Roku OS 14.1+) and changes nothing on screen, so it's a safe test.
     */
    suspend fun canControl(): Boolean = try {
        getBytes("query/icon/12")
        true
    } catch (e: RokuControlOffException) {
        false
    } catch (e: IOException) {
        // 404 for a missing Netflix icon still means the request was allowed.
        e.message?.contains("(404)") == true
    }

    companion object {
        private fun tag(xml: String, t: String) =
            Regex("<$t>([^<]*)</$t>").find(xml)?.groupValues?.get(1)?.let(::unescape)?.trim()?.takeIf { it.isNotEmpty() }

        private fun unescape(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'")

        fun parseDeviceInfo(xml: String): RokuInfo = RokuInfo(
            name = tag(xml, "user-device-name") ?: tag(xml, "friendly-device-name") ?: tag(xml, "default-device-name") ?: "Roku TV",
            model = tag(xml, "friendly-model-name") ?: tag(xml, "model-name") ?: "Roku",
            serial = tag(xml, "serial-number") ?: tag(xml, "device-id"),
            isTv = tag(xml, "is-tv") == "true",
            powerMode = tag(xml, "power-mode"),
            wifiMac = tag(xml, "wifi-mac"),
            ethernetMac = tag(xml, "ethernet-mac"),
            networkType = tag(xml, "network-type"),
            supportsWakeOnWlan = tag(xml, "supports-wake-on-wlan") == "true",
        )

        fun parsePlayer(xml: String): RokuPlayer {
            val state = Regex("""<player[^>]*\bstate="([^"]*)"""").find(xml)?.groupValues?.get(1).orEmpty()
            val plugin = Regex("""<plugin\b[^>]*>""").find(xml)?.value.orEmpty()
            fun attr(a: String) = Regex("""\b$a="([^"]*)"""").find(plugin)?.groupValues?.get(1)?.let(::unescape)?.takeIf { it.isNotBlank() }
            fun ms(t: String) = tag(xml, t)?.substringBefore(' ')?.toLongOrNull()?.takeIf { it >= 0 }
            return RokuPlayer(state, attr("name"), ms("position"), ms("duration")?.takeIf { it > 0 }, attr("id"))
        }

        fun parseApps(xml: String): List<RokuApp> =
            Regex("""<app\s+([^>]*)>([^<]*)</app>""").findAll(xml).mapNotNull { m ->
                val attrs = Regex("""(\w[\w-]*)="([^"]*)"""").findAll(m.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] }
                val id = attrs["id"] ?: return@mapNotNull null
                RokuApp(id, unescape(m.groupValues[2]).trim(), attrs["type"] ?: "appl")
            }.toList()
    }
}
