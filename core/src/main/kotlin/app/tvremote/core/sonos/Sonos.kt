package app.tvremote.core.sonos

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

class SonosException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Volume control for a Sonos speaker/soundbar over its local UPnP interface (port 1400).
 * No account or cloud is involved; this keeps working with the TV as the audio source.
 */
class SonosClient(
    private val ip: String,
    private val port: Int = 1400,
    private val http: OkHttpClient = LanHttp.client,
) {

    suspend fun volume(): Int =
        call("GetVolume", "<Channel>Master</Channel>").tag("CurrentVolume")?.toIntOrNull()
            ?: throw SonosException("Sonos didn't report a volume")

    suspend fun setVolume(level: Int) {
        call("SetVolume", "<Channel>Master</Channel><DesiredVolume>${level.coerceIn(0, 100)}</DesiredVolume>")
    }

    /** Changes the volume by [delta] and returns the new level. */
    suspend fun changeVolume(delta: Int): Int =
        call("SetRelativeVolume", "<Channel>Master</Channel><Adjustment>$delta</Adjustment>")
            .tag("NewVolume")?.toIntOrNull() ?: volume()

    suspend fun isMuted(): Boolean = call("GetMute", "<Channel>Master</Channel>").tag("CurrentMute") == "1"

    suspend fun setMuted(muted: Boolean) {
        call("SetMute", "<Channel>Master</Channel><DesiredMute>${if (muted) 1 else 0}</DesiredMute>")
    }

    /** Speaker's room name, e.g. "Living Room". */
    suspend fun roomName(): String? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url("http://$ip:$port/xml/device_description.xml").build()).execute()
                .use { it.body?.string() }?.tag("roomName")
        }.getOrNull()
    }

    private suspend fun call(action: String, args: String): String = withContext(Dispatchers.IO) {
        val envelope = """<?xml version="1.0" encoding="utf-8"?>""" +
            """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">""" +
            """<s:Body><u:$action xmlns:u="$SERVICE"><InstanceID>0</InstanceID>$args</u:$action></s:Body></s:Envelope>"""
        val req = Request.Builder()
            .url("http://$ip:$port/MediaRenderer/RenderingControl/Control")
            .header("SOAPACTION", "\"$SERVICE#$action\"")
            .post(envelope.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
            .build()
        try {
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw SonosException("Sonos rejected $action (HTTP ${resp.code})")
                body
            }
        } catch (e: SonosException) {
            throw e
        } catch (e: IOException) {
            throw SonosException("Can't reach the Sonos speaker", e)
        }
    }

    companion object {
        private const val SERVICE = "urn:schemas-upnp-org:service:RenderingControl:1"

        internal fun String.tag(name: String): String? =
            Regex("<$name>([^<]*)</$name>").find(this)?.groupValues?.get(1)
    }
}
