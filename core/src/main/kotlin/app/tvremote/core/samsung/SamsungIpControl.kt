package app.tvremote.core.samsung

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class SamsungRpcException(val code: Int, message: String) : java.io.IOException(message) {
    val methodMissing: Boolean get() = code == -32601
    val unauthorized: Boolean get() = code == -32010
}

/**
 * Samsung "IP Control": JSON-RPC 2.0 over HTTPS on port 1516 (2020+ models).
 *
 * The TV must have Settings > Connection > Network > Expert Settings > IP Remote turned on.
 * Unlike the WebSocket remote, powerControl(powerOn) works even from full standby, and
 * inputSourceControl can jump straight to an HDMI input on models that implement it.
 * Reference: TheFab21/ha-samsungtv-smart IP_Control_Protocol_Reference.md.
 */
class SamsungIpControl(
    private val ip: String,
    private val port: Int = 1516,
    var accessToken: String? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val http = LanHttp.selfSigned.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()
    private var id = 1

    /** Asks the TV for a token; the TV shows an on-screen prompt that must be accepted. */
    suspend fun pair(): String {
        val pairingHttp = http.newBuilder().callTimeout(45, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).build()
        val result = call("createAccessToken", emptyMap(), includeToken = false, client = pairingHttp)
        val token = (result as? JsonObject)?.get("AccessToken")?.jsonPrimitive?.content
            ?: throw SamsungException("TV didn't return an access token")
        accessToken = token
        return token
    }

    suspend fun powerOn() { call("powerControl", mapOf("power" to "powerOn")) }
    suspend fun powerOff() { call("powerControl", mapOf("power" to "powerOff")) }

    suspend fun isPoweredOn(): Boolean? = runCatching {
        val r = call("powerControl", emptyMap()) as? JsonObject
        r?.get("power")?.jsonPrimitive?.content == "powerOn"
    }.getOrNull()

    /** e.g. "HDMI1".."HDMI4" or "TV". Throws [SamsungRpcException] when the model doesn't support it. */
    suspend fun setInput(source: String) { call("inputSourceControl", mapOf("inputSource" to source)) }

    suspend fun currentInput(): String? = runCatching {
        (call("getTVStates", emptyMap()) as? JsonObject)?.get("inputSource")?.jsonPrimitive?.content
    }.getOrNull()

    suspend fun remoteKey(key: String) { call("remoteKeyControl", mapOf("remoteKey" to key)) }

    suspend fun volume(): Int? = runCatching {
        (call("directVolumeControl", emptyMap()) as? JsonObject)?.get("volume")?.jsonPrimitive?.int
    }.getOrNull()

    private suspend fun call(
        method: String,
        params: Map<String, Any>,
        includeToken: Boolean = true,
        client: okhttp3.OkHttpClient = http,
    ): JsonElement? = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id++)
            put("method", method)
            if (includeToken) {
                val token = accessToken ?: throw SamsungException("IP Control isn't paired yet")
                put(
                    "params",
                    JsonObject(
                        params.mapValues { (_, v) -> if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString()) } +
                            ("AccessToken" to JsonPrimitive(token)),
                    ),
                )
            }
        }
        val req = Request.Builder()
            .url("https://$ip:$port/")
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val text = try {
            client.newCall(req).execute().use { it.body?.string().orEmpty() }
        } catch (e: java.io.IOException) {
            throw SamsungException("Can't reach the TV's IP Control service", e)
        }
        val root = runCatching { json.parseToJsonElement(text).jsonObject }
            .getOrElse { throw SamsungException("Unexpected IP Control reply") }
        root["error"]?.jsonObject?.let { err ->
            val code = err["code"]?.jsonPrimitive?.int ?: -32000
            throw SamsungRpcException(code, err["message"]?.jsonPrimitive?.content ?: "IP Control error $code")
        }
        root["result"]
    }
}
