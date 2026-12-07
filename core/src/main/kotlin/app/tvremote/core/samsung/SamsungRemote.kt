package app.tvremote.core.samsung

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.Base64

class SamsungException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Samsung Tizen TV remote-control WebSocket (wss://IP:8002, the API the SmartThings app's
 * remote uses). The first connection makes the TV ask "Allow this device?"; after that the
 * TV hands back a token which must be stored and passed in on later connections.
 */
class SamsungRemote(
    private val ip: String,
    private val clientName: String,
    private val token: String?,
    private val onNewToken: (String) -> Unit,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var socket: WebSocket? = null
    val closed = CompletableDeferred<Throwable?>()
    val isOpen: Boolean get() = socket != null && !closed.isCompleted

    /**
     * Opens the channel. [timeoutMs] should be long (30s) the first time so there is time
     * to press Allow on the TV.
     */
    suspend fun connect(timeoutMs: Long = 6000) {
        val name = Base64.getEncoder().encodeToString(clientName.toByteArray())
        val url = buildString {
            append("wss://$ip:8002/api/v2/channels/samsung.remote.control?name=$name")
            if (!token.isNullOrBlank()) append("&token=$token")
        }
        val ready = CompletableDeferred<Unit>()
        val listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                when (msg["event"]?.jsonPrimitive?.content) {
                    "ms.channel.connect" -> {
                        val newToken = msg["data"]?.jsonObject?.get("token")?.jsonPrimitive?.content
                        if (!newToken.isNullOrBlank() && newToken != token) onNewToken(newToken)
                        ready.complete(Unit)
                    }
                    "ms.channel.unauthorized" ->
                        ready.completeExceptionally(SamsungException("The TV refused the connection. Allow this phone on the TV (Settings > General > External Device Manager > Device Connection Manager)."))
                    "ms.channel.timeOut" ->
                        ready.completeExceptionally(SamsungException("Nobody pressed Allow on the TV in time"))
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val e = SamsungException("Can't reach the TV's remote service", t)
                ready.completeExceptionally(e)
                closed.complete(e)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                ready.completeExceptionally(SamsungException("TV closed the connection ($reason)"))
                closed.complete(null)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        }
        val ws = LanHttp.selfSigned.newWebSocket(Request.Builder().url(url).build(), listener)
        socket = ws
        try {
            withTimeout(timeoutMs) { ready.await() }
        } catch (e: Throwable) {
            ws.cancel()
            closed.complete(e)
            throw if (e is SamsungException) e else SamsungException("The TV didn't respond", e)
        }
    }

    fun close() {
        socket?.close(1000, null)
        socket = null
        closed.complete(null)
    }

    private fun send(payload: String) {
        val ws = socket ?: throw SamsungException("Not connected to the TV")
        if (closed.isCompleted || !ws.send(payload)) throw SamsungException("Lost connection to the TV")
    }

    /** Sends a key such as "KEY_VOLUP", "KEY_HDMI1", "KEY_SOURCE", "KEY_POWER". */
    fun sendKey(key: String, cmd: String = "Click") {
        send(
            buildJsonObject {
                put("method", "ms.remote.control")
                putJsonObject("params") {
                    put("Cmd", cmd)
                    put("DataOfCmd", key)
                    put("Option", "false")
                    put("TypeOfRemote", "SendRemoteKey")
                }
            }.toString(),
        )
    }

    /** Launches a Tizen app by id; [metaTag] is passed to apps that support deep links. */
    fun launchApp(appId: String, deepLink: Boolean = true, metaTag: String? = null) {
        send(
            buildJsonObject {
                put("method", "ms.channel.emit")
                putJsonObject("params") {
                    put("event", "ed.apps.launch")
                    put("to", "host")
                    putJsonObject("data") {
                        put("appId", appId)
                        put("action_type", if (deepLink) "DEEP_LINK" else "NATIVE_LAUNCH")
                        if (metaTag != null) put("metaTag", metaTag)
                    }
                }
            }.toString(),
        )
    }
}
