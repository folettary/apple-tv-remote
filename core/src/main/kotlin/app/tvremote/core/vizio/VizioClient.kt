package app.tvremote.core.vizio

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** What a Vizio TV says about itself (state/device/deviceinfo). */
data class VizioInfo(val name: String?, val model: String?)

/** The TV is showing a PIN and waiting for it ([challengeType] and [token] go back with the PIN). */
data class VizioPairing(val challengeType: Int, val token: Int)

/** The PIN typed didn't match the one on the TV. */
class VizioWrongPinException : IOException("That PIN doesn't match the one on the TV. Check it and try again.")

/** The TV no longer knows this phone (it was reset, or the pairing was removed): pair again. */
class VizioNotPairedException : IOException("The Vizio TV doesn't know this phone any more. Pair it again in Settings > the room > Vizio TV.")

/**
 * Vizio SmartCast's local API: JSON over HTTPS (self-signed) on port 7345, or 9000 on older
 * sets. Pairing shows a 4-digit PIN on the TV and gives back a token that goes in the AUTH
 * header of every command. Power and volume are remote keys; power state is
 * state/device/power_mode. Protocol as in pyvizio.
 */
class VizioClient(
    /** "ip:port". */
    val host: String,
    private val token: String? = null,
    private val http: OkHttpClient = LanHttp.selfSigned,
    private val base: HttpUrl = "https://$host/".toHttpUrl(),
) {
    private val jsonType = "application/json".toMediaType()

    private suspend fun call(path: String, body: JsonObject? = null): JsonObject = withContext(Dispatchers.IO) {
        val url = base.newBuilder().addPathSegments(path.trim('/')).apply { if (path.endsWith("/")) addPathSegment("") }.build()
        val req = Request.Builder().url(url).apply {
            token?.let { header("AUTH", it) }
            if (body != null) put(body.toString().toRequestBody(jsonType)) else get()
        }.build()
        http.newCall(req).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw VizioNotPairedException()
            if (!r.isSuccessful) throw IOException("The Vizio TV said no (${r.code}).")
            val obj = runCatching { Json.parseToJsonElement(r.body?.string().orEmpty()) as JsonObject }
                .getOrElse { throw IOException("The Vizio TV sent an answer the app can't read.") }
            val status = obj.field("STATUS") as? JsonObject
            val result = (status?.field("RESULT") as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (!result.equals("SUCCESS", ignoreCase = true)) {
                val detail = (status?.field("DETAIL") as? JsonPrimitive)?.contentOrNull
                when {
                    result.contains("PIN", true) || result.contains("CHALLENGE", true) -> throw VizioWrongPinException()
                    result.contains("AUTH", true) -> throw VizioNotPairedException()
                    else -> throw IOException("The Vizio TV said no (${detail ?: result.ifBlank { "no reason given" }}).")
                }
            }
            obj
        }
    }

    // ------------------------------------------------------------- pairing

    /** Asks the TV to show a PIN. [deviceId] must stay the same for [finishPairing]. */
    suspend fun startPairing(deviceId: String, deviceName: String): VizioPairing {
        val item = call("pairing/start", buildJsonObject { put("DEVICE_ID", deviceId); put("DEVICE_NAME", deviceName) }).field("ITEM") as? JsonObject
            ?: throw IOException("The Vizio TV didn't start pairing.")
        val type = (item.field("CHALLENGE_TYPE") as? JsonPrimitive)?.intOrNull ?: 1
        val tok = (item.field("PAIRING_REQ_TOKEN") as? JsonPrimitive)?.intOrNull ?: throw IOException("The Vizio TV didn't start pairing.")
        return VizioPairing(type, tok)
    }

    /** Sends the PIN from the TV's screen; returns the token for [VizioClient]'s AUTH header. */
    suspend fun finishPairing(deviceId: String, pairing: VizioPairing, pin: String): String {
        val item = call(
            "pairing/pair",
            buildJsonObject {
                put("DEVICE_ID", deviceId)
                put("CHALLENGE_TYPE", pairing.challengeType)
                put("PAIRING_REQ_TOKEN", pairing.token)
                put("RESPONSE_VALUE", pin.trim())
            },
        ).field("ITEM") as? JsonObject
        return (item?.field("AUTH_TOKEN") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw VizioWrongPinException()
    }

    /** Takes the PIN off the TV's screen (backing out of pairing). */
    suspend fun cancelPairing(deviceId: String, deviceName: String) {
        runCatching { call("pairing/cancel", buildJsonObject { put("DEVICE_ID", deviceId); put("DEVICE_NAME", deviceName) }) }
    }

    // ---------------------------------------------------------------- keys

    /** Presses remote keys, in order, in one request. */
    suspend fun keys(vararg keys: VizioKey) {
        call(
            "key_command/",
            buildJsonObject {
                put(
                    "KEYLIST",
                    buildJsonArray {
                        keys.forEach { k -> add(buildJsonObject { put("CODESET", k.codeset); put("CODE", k.code); put("ACTION", "KEYPRESS") }) }
                    },
                )
            },
        )
    }

    suspend fun powerOn() = keys(VizioKey.POWER_ON)
    suspend fun powerOff() = keys(VizioKey.POWER_OFF)
    suspend fun volumeStep(up: Boolean) = keys(if (up) VizioKey.VOLUME_UP else VizioKey.VOLUME_DOWN)
    suspend fun muteToggle() = keys(VizioKey.MUTE_TOGGLE)

    // --------------------------------------------------------------- state

    /** True when the screen is on (power_mode 1). Needs no pairing. */
    suspend fun isOn(): Boolean = parsePowerMode(call("state/device/power_mode"))

    /** The TV's volume, 0-100, or null when it won't say. */
    suspend fun volume(): Int? = parseItemValue(call("menu_native/dynamic/tv_settings/audio/volume"), "volume")

    /** Whether it's muted, or null when it won't say. */
    suspend fun isMuted(): Boolean? = parseMuted(call("menu_native/dynamic/tv_settings/audio/mute"))

    /** Name and model. Needs no pairing, so it also tells a Vizio from anything else on port 7345. */
    suspend fun deviceInfo(): VizioInfo = parseDeviceInfo(call("state/device/deviceinfo"))

    companion object {
        /** The ports SmartCast listens on: newer sets first. */
        val PORTS = listOf(7345, 9000)

        /** Vizio's JSON keys are upper case, but not always: look them up either way. */
        internal fun JsonObject.field(name: String): JsonElement? = this[name] ?: entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        private fun items(obj: JsonObject): List<JsonObject> = (obj.field("ITEMS") as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

        fun parsePowerMode(obj: JsonObject): Boolean {
            val v = items(obj).firstOrNull()?.field("VALUE") as? JsonPrimitive
            return (v?.intOrNull ?: v?.contentOrNull?.toIntOrNull()) == 1
        }

        fun parseItemValue(obj: JsonObject, cname: String): Int? {
            val all = items(obj)
            val item = all.firstOrNull { (it.field("CNAME") as? JsonPrimitive)?.contentOrNull.equals(cname, true) } ?: all.firstOrNull()
            val v = item?.field("VALUE") as? JsonPrimitive
            return v?.intOrNull ?: v?.contentOrNull?.toIntOrNull()
        }

        /** The audio menu's Mute: "On" or "Off". */
        fun parseMuted(obj: JsonObject): Boolean? {
            val item = items(obj).firstOrNull { (it.field("CNAME") as? JsonPrimitive)?.contentOrNull.equals("mute", true) }
            return when ((item?.field("VALUE") as? JsonPrimitive)?.contentOrNull?.lowercase()) { "on", "true", "1" -> true; "off", "false", "0" -> false; else -> null }
        }

        fun parseDeviceInfo(obj: JsonObject): VizioInfo {
            val value = items(obj).firstOrNull()?.field("VALUE") as? JsonObject
            fun str(o: JsonObject?, k: String) = (o?.field(k) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            val sys = value?.field("SYSTEM_INFO") as? JsonObject
            return VizioInfo(
                name = str(value, "NAME") ?: str(value, "FRIENDLY_NAME") ?: str(sys, "NAME"),
                model = str(value, "MODEL_NAME") ?: str(sys, "MODEL_NAME"),
            )
        }
    }
}

/** Vizio remote keys as (codeset, code), from pyvizio. */
enum class VizioKey(val codeset: Int, val code: Int) {
    VOLUME_DOWN(5, 0),
    VOLUME_UP(5, 1),
    MUTE_TOGGLE(5, 4),
    POWER_OFF(11, 0),
    POWER_ON(11, 1),
    POWER_TOGGLE(11, 2),
}
