package app.tvremote.core.samsung

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request

/** Basic facts the TV reports about itself on http://IP:8001/api/v2/. */
data class SamsungTvInfo(
    val name: String,
    val model: String,
    val wifiMac: String?,
    val powerState: String?, // "on" or "standby" on 2018+ models
    val tokenAuthSupport: Boolean,
) {
    val isOn: Boolean get() = powerState == null || powerState.equals("on", ignoreCase = true)
}

object SamsungTvInfoApi {
    private val json = Json { ignoreUnknownKeys = true }

    /** Returns null when the TV doesn't answer (off, or network standby disabled). */
    suspend fun fetch(ip: String): SamsungTvInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("http://$ip:8001/api/v2/").build()
            LanHttp.client.newBuilder().callTimeout(java.time.Duration.ofSeconds(3)).build()
                .newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    parse(resp.body!!.string())
                }
        }.getOrNull()
    }

    fun parse(body: String): SamsungTvInfo {
        val root = json.parseToJsonElement(body).jsonObject
        val device = root["device"]?.jsonObject ?: JsonObject(emptyMap())
        fun s(o: JsonObject, k: String) = o[k]?.jsonPrimitive?.content
        return SamsungTvInfo(
            name = s(device, "name") ?: s(root, "name") ?: "Samsung TV",
            model = s(device, "modelName") ?: "",
            wifiMac = s(device, "wifiMac"),
            powerState = s(device, "PowerState"),
            tokenAuthSupport = s(device, "TokenAuthSupport") == "true",
        )
    }
}
