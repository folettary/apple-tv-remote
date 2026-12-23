package app.tvremote.core.lg

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** The TV said no to a command, or the connection went wrong. */
open class LgException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The TV no longer knows this phone (it was reset, or the phone was removed): pair again. */
class LgNotPairedException : LgException("The LG TV doesn't know this phone any more. Pair it again in Settings > the room > LG TV.")

/** The TV didn't answer in time. */
class LgNoAnswerException : LgException("The LG TV didn't answer.")

/** Someone pressed Decline on the TV, or nobody answered in time. */
class LgDeclinedException(message: String) : LgException(message)

/**
 * What the TV says about its power (com.webos.service.tvpower/power/getPowerState).
 * [state] is "Active", "Screen Off", "Active Standby", "Suspend" or "Power Off"; while it's
 * turning off, [processing] says so ("Request Power Off", "Prepare Active Standby") before
 * [state] changes. Read as in aiowebostv (Home Assistant's LG integration).
 */
data class LgPower(val state: String?, val processing: String? = null) {
    /** The TV is on (its screen may be off, but it's playing sound: still on). */
    val isOn: Boolean get() {
        if (state == null || state in OFF_STATES) return false
        val p = processing.orEmpty().lowercase()
        return OFF_PROCESSING.none { it in p }
    }
    /** On, with only the screen turned off: turnOnScreen brings it back. */
    val screenOff: Boolean get() = state == "Screen Off"

    companion object {
        private val OFF_STATES = setOf("Power Off", "Suspend", "Active Standby")
        private val OFF_PROCESSING = listOf("power off", "active standby", "suspend")
    }
}

/** An LG's own volume. */
data class LgVolume(val level: Int, val muted: Boolean, val max: Int)

/**
 * LG webOS TV's local control API (SSAP): JSON over a WebSocket, wss on port 3001 (newer
 * firmware requires it) or ws on 3000 (older sets). The first connection registers with a
 * manifest and the TV asks "Allow this device?"; Allow gives back a client key that goes in
 * every later registration, after which the TV never asks again. Protocol, manifest and
 * endpoints as in aiowebostv.
 *
 * One client is one connection: [connect] once, then [request] as often as needed, then [close].
 */
class LgClient(
    val ip: String,
    private val http: OkHttpClient = LanHttp.selfSigned,
    /** Tried in order: wss first, then plain ws for older TVs. */
    private val urls: List<String> = listOf("wss://$ip:$WSS_PORT", "ws://$ip:$WS_PORT"),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var socket: WebSocket? = null
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()
    private val subscriptions = ConcurrentHashMap<String, (JsonObject) -> Unit>()
    private val registration = Channel<JsonObject>(Channel.UNLIMITED)

    /** Completes when the connection ends, with the reason (null when closed on purpose). */
    val closed = CompletableDeferred<Throwable?>()
    val isOpen: Boolean get() = socket != null && !closed.isCompleted

    /**
     * Opens the connection and registers. With a stored [clientKey] the TV lets the phone straight
     * in. Without one (or when the TV forgot it), the TV asks to allow this phone: only when
     * [allowPrompt] is that waited for (up to [promptTimeoutMs]), with [onPrompt] called once the
     * question is on screen; otherwise it fails with [LgNotPairedException] at once.
     * Returns the client key to keep.
     */
    suspend fun connect(
        clientKey: String?,
        allowPrompt: Boolean = false,
        onPrompt: () -> Unit = {},
        timeoutMs: Long = 3_000,
        promptTimeoutMs: Long = 60_000,
    ): String {
        var lastError: Throwable? = null
        for (url in urls) {
            val opened = runCatching { open(url, timeoutMs) }
            if (opened.isSuccess) { lastError = null; break }
            lastError = opened.exceptionOrNull()
        }
        if (lastError != null || socket == null) {
            throw LgException("Can't reach the LG TV at $ip.", lastError)
        }
        try {
            // Newer firmware turns down the signed manifest: then the same thing, unsigned.
            var answer = register(clientKey, signed = true, timeoutMs)
            if (answer.type == "error") answer = register(clientKey, signed = false, timeoutMs)
            if (answer.type == "response" && answer.payload["pairingType"].str() == "PROMPT") {
                if (!allowPrompt) throw LgNotPairedException()
                onPrompt()
                answer = withTimeoutOrNull(promptTimeoutMs) { nextRegistration() }
                    ?: throw LgDeclinedException("Nobody pressed Allow on the TV in time. Try again and press Allow with the TV remote.")
            }
            when (answer.type) {
                "registered" -> return answer.payload["client-key"].str()?.takeIf { it.isNotBlank() } ?: clientKey
                    ?: throw LgException("The LG TV didn't give the app a key.")
                "error" -> {
                    val why = answer.error.orEmpty()
                    throw if (why.contains("denied", true) || why.contains("cancel", true) || why.startsWith("403"))
                        LgDeclinedException("The TV said no to this phone. Try again and press Allow on the TV.")
                    else LgException("The LG TV wouldn't let the app in ($why).")
                }
                else -> throw LgException("The LG TV sent an answer the app can't read.")
            }
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    private class Handshake(val type: String?, val payload: JsonObject, val error: String?)

    private suspend fun register(clientKey: String?, signed: Boolean, timeoutMs: Long): Handshake {
        send(registrationMessage(clientKey, signed).toString())
        return withTimeoutOrNull(timeoutMs) { nextRegistration() }
            ?: throw LgNoAnswerException()
    }

    private suspend fun nextRegistration(): Handshake {
        val msg = registration.receive()
        return Handshake(msg["type"].str(), msg["payload"] as? JsonObject ?: JsonObject(emptyMap()), msg["error"].str())
    }

    private suspend fun open(url: String, timeoutMs: Long) {
        val ready = CompletableDeferred<Unit>()
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { ready.complete(Unit) }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return
                val id = msg["id"].str() ?: return
                if (id == REGISTER_ID) { registration.trySend(msg); return }
                pending.remove(id)?.complete(msg)
                    ?: subscriptions[id]?.let { cb -> (msg["payload"] as? JsonObject)?.let { runCatching { cb(it) } } }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                ready.completeExceptionally(t)
                // A failed first try (wss on an older TV) isn't this client's connection.
                if (socket === webSocket) ended(LgException("Lost the connection to the LG TV.", t))
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                ready.completeExceptionally(LgException("The LG TV closed the connection."))
                if (socket === webSocket) ended(LgException("The LG TV closed the connection."))
            }
        }
        val ws = http.newWebSocket(Request.Builder().url(url).build(), listener)
        try {
            withTimeout(timeoutMs) { ready.await() }
            socket = ws
            if (closed.isCompleted) throw LgException("The LG TV closed the connection.")
        } catch (e: Throwable) {
            ws.cancel()
            throw e
        }
    }

    private fun ended(why: Throwable?) {
        closed.complete(why)
        val e = why ?: LgException("The connection to the LG TV was closed.")
        pending.values.forEach { it.completeExceptionally(e) }
        pending.clear()
        registration.close(e)
    }

    fun close() {
        socket?.close(1000, null)
        socket = null
        ended(null)
    }

    private fun send(text: String) {
        val ws = socket ?: throw LgException("Not connected to the LG TV.")
        if (closed.isCompleted || !ws.send(text)) throw LgException("Lost the connection to the LG TV.")
    }

    /** Sends ssap://[uri] and returns the answer's payload; throws if the TV says no. */
    suspend fun request(uri: String, payload: JsonObject = JsonObject(emptyMap()), timeoutMs: Long = 5_000): JsonObject {
        val id = "r${nextId.getAndIncrement()}"
        val answer = CompletableDeferred<JsonObject>()
        pending[id] = answer
        try {
            send(message(id, "request", uri, payload))
            val msg = withTimeoutOrNull(timeoutMs) { answer.await() } ?: throw LgNoAnswerException()
            return parseAnswer(msg)
        } finally {
            pending.remove(id)
        }
    }

    /** Asks the TV to send [uri]'s payload now and every time it changes, to [onChange]. */
    suspend fun subscribe(uri: String, onChange: (JsonObject) -> Unit) {
        val id = "s${nextId.getAndIncrement()}"
        subscriptions[id] = onChange
        val answer = CompletableDeferred<JsonObject>()
        pending[id] = answer
        try {
            send(message(id, "subscribe", uri, JsonObject(emptyMap())))
            val first = withTimeoutOrNull(5_000) { answer.await() } ?: throw LgNoAnswerException()
            onChange(parseAnswer(first))
        } catch (e: Throwable) {
            subscriptions.remove(id)
            throw e
        } finally {
            pending.remove(id)
        }
    }

    private fun message(id: String, type: String, uri: String, payload: JsonObject) = buildJsonObject {
        put("id", id); put("type", type); put("uri", "ssap://$uri"); put("payload", payload)
    }.toString()

    // ---------------------------------------------------------------- commands

    suspend fun powerState(): LgPower = parsePower(request(GET_POWER_STATE))

    /** Live power changes, including the TV's own remote turning it off. */
    suspend fun watchPower(onChange: (LgPower) -> Unit) = subscribe(GET_POWER_STATE) { onChange(parsePower(it)) }

    /**
     * Turns the TV off. While it shuts down it may never answer (or close the connection first),
     * so a missing answer counts as done.
     */
    suspend fun turnOff() {
        try {
            request("system/turnOff", timeoutMs = 2_000)
        } catch (e: LgNoAnswerException) {
            // Shutting down: it often doesn't answer.
        } catch (e: LgException) {
            if (e is LgNotPairedException || !closed.isCompleted) throw e
        }
    }

    /** Lights the screen of a TV that's on with only its screen off. */
    suspend fun turnOnScreen() {
        runCatching { request("com.webos.service.tvpower/power/turnOnScreen", buildJsonObject { put("standbyMode", "active") }) }
            .recoverCatching { request("com.webos.service.tv.power/turnOnScreen", buildJsonObject { put("standbyMode", "active") }) }
            .getOrThrow()
    }

    suspend fun volumeStep(up: Boolean) { request(if (up) "audio/volumeUp" else "audio/volumeDown") }

    /** The volume now and at every change, also by the TV's own remote. Null while a soundbar or receiver has the sound. */
    suspend fun watchVolume(onChange: (LgVolume?) -> Unit) = subscribe("audio/getVolume") { onChange(parseVolume(it)) }

    suspend fun setVolume(level: Int) { request("audio/setVolume", buildJsonObject { put("volume", level) }) }

    /** Whether the TV is muted now. */
    suspend fun isMuted(): Boolean? = request("audio/getStatus").let { p ->
        (p["mute"] as? JsonPrimitive)?.booleanOrNull ?: ((p["volumeStatus"] as? JsonObject)?.get("muteStatus") as? JsonPrimitive)?.booleanOrNull
    }

    suspend fun setMute(mute: Boolean) { request("audio/setMute", buildJsonObject { put("mute", mute) }) }

    /** Mutes, or unmutes when it's muted. */
    suspend fun muteToggle() = setMute(!(isMuted() ?: false))

    /** The TV's wired and Wi-Fi MAC addresses, for waking it with a magic packet. */
    suspend fun macAddresses(): List<String> = parseMacs(request("com.webos.service.connectionmanager/getinfo"))

    /** The model ("OLED55C1PUB"), when the TV says. */
    suspend fun modelName(): String? = (request("system/getSystemInfo")["modelName"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        const val WS_PORT = 3000
        const val WSS_PORT = 3001
        const val REGISTER_ID = "register_0"
        const val GET_POWER_STATE = "com.webos.service.tvpower/power/getPowerState"
        /** Search target for LG TVs on SSDP. */
        const val SSDP_TARGET = "urn:lge-com:service:webos-second-screen:1"

        private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull

        /**
         * audio/getVolume: flat on older TVs ("volume", "muted"), in "volumeStatus" since webOS 5. Null when
         * the TV has no level of its own to change (sound out over HDMI or optical).
         */
        fun parseVolume(p: JsonObject): LgVolume? {
            val v = p["volumeStatus"] as? JsonObject ?: p
            fun flag(vararg names: String) = names.firstNotNullOfOrNull { (v[it] as? JsonPrimitive)?.booleanOrNull }
            if (flag("adjustVolume") == false) return null
            val level = v["volume"].str()?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val max = v["maxVolume"].str()?.toIntOrNull()?.takeIf { it > 0 } ?: 100
            return LgVolume(level, flag("muteStatus", "muted", "mute") == true, max)
        }

        /** The payload of an answer, or why the TV said no. */
        fun parseAnswer(msg: JsonObject): JsonObject {
            val payload = msg["payload"] as? JsonObject ?: JsonObject(emptyMap())
            if (msg["type"].str() == "error") {
                val why = msg["error"].str().orEmpty()
                if (why.startsWith("401") || why.contains("insufficient permissions", true)) throw LgNotPairedException()
                throw LgException("The LG TV said no (${why.ifBlank { "no reason given" }}).")
            }
            if ((payload["returnValue"] as? JsonPrimitive)?.booleanOrNull == false) {
                val why = payload["errorText"].str() ?: payload["errorCode"].str() ?: "no reason given"
                throw LgException("The LG TV said no ($why).")
            }
            return payload
        }

        fun parsePower(payload: JsonObject) = LgPower(payload["state"].str(), payload["processing"].str())

        fun parseMacs(payload: JsonObject): List<String> = listOf("wiredInfo", "wifiInfo").mapNotNull { k ->
            ((payload[k] as? JsonObject)?.get("macAddress") as? JsonPrimitive)?.contentOrNull?.lowercase()
                ?.takeIf { Regex("([0-9a-f]{2}[:-]){5}[0-9a-f]{2}").matches(it) && it != "00:00:00:00:00:00" }
                ?.replace('-', ':')
        }.distinct()

        /** The registration message, with the manifest LG's own remote app uses (from aiowebostv). */
        fun registrationMessage(clientKey: String?, signed: Boolean): JsonObject = buildJsonObject {
            put("type", "register")
            put("id", REGISTER_ID)
            put(
                "payload",
                buildJsonObject {
                    put("forcePairing", false)
                    put("pairingType", "PROMPT")
                    if (!clientKey.isNullOrBlank()) put("client-key", clientKey)
                    put(
                        "manifest",
                        buildJsonObject {
                            put("appVersion", "1.1")
                            put("manifestVersion", 1)
                            if (signed) {
                                put("permissions", strings(PERMISSIONS))
                                put("signatures", buildJsonArray { add(buildJsonObject { put("signature", SIGNATURE); put("signatureVersion", 1) }) })
                                put(
                                    "signed",
                                    buildJsonObject {
                                        put("appId", "com.lge.test")
                                        put("created", "20140509")
                                        put("localizedAppNames", buildJsonObject { put("", "LG Remote App"); put("ko-KR", "리모컨 앱"); put("zxx-XX", "ЛГ Rэмotэ AПП") })
                                        put("localizedVendorNames", buildJsonObject { put("", "LG Electronics") })
                                        put("permissions", strings(SIGNED_PERMISSIONS))
                                        put("serial", "2f930e2d2cfe083771f68e4fe7bb07")
                                        put("vendorId", "com.lge")
                                    },
                                )
                            } else {
                                put("permissions", strings((PERMISSIONS + SIGNED_PERMISSIONS).toSortedSet().toList()))
                            }
                        },
                    )
                },
            )
        }

        private fun strings(list: List<String>) = JsonArray(list.map { JsonPrimitive(it) })

        private val PERMISSIONS = listOf(
            "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE", "TEST_OPEN", "TEST_PROTECTED", "CONTROL_AUDIO",
            "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK", "CONTROL_INPUT_MEDIA_RECORDING", "CONTROL_INPUT_MEDIA_PLAYBACK",
            "CONTROL_INPUT_TV", "CONTROL_POWER", "CONTROL_TV_SCREEN", "READ_APP_STATUS", "READ_CURRENT_CHANNEL",
            "READ_INPUT_DEVICE_LIST", "READ_NETWORK_STATE", "READ_RUNNING_APPS", "READ_TV_CHANNEL_LIST",
            "WRITE_NOTIFICATION_TOAST", "READ_POWER_STATE", "READ_COUNTRY_INFO", "CONTROL_INPUT_TEXT",
            "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS", "READ_SETTINGS",
        )
        private val SIGNED_PERMISSIONS = listOf(
            "TEST_SECURE", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS", "READ_LGE_SDX",
            "READ_NOTIFICATIONS", "SEARCH", "WRITE_SETTINGS", "WRITE_NOTIFICATION_ALERT", "CONTROL_POWER",
            "READ_CURRENT_CHANNEL", "READ_RUNNING_APPS", "READ_UPDATE_INFO", "UPDATE_FROM_REMOTE_APP",
            "READ_LGE_TV_INPUT_EVENTS", "READ_TV_CURRENT_TIME",
        )
        private const val SIGNATURE =
            "eyJhbGdvcml0aG0iOiJSU0EtU0hBMjU2Iiwia2V5SWQiOiJ0ZXN0LXNpZ25pbm" +
                "ctY2VydCIsInNpZ25hdHVyZVZlcnNpb24iOjF9.hrVRgjCwXVvE2OOSpDZ58hR" +
                "+59aFNwYDyjQgKk3auukd7pcegmE2CzPCa0bJ0ZsRAcKkCTJrWo5iDzNhMBWRy" +
                "aMOv5zWSrthlf7G128qvIlpMT0YNY+n/FaOHE73uLrS/g7swl3/qH/BGFG2Hu4" +
                "RlL48eb3lLKqTt2xKHdCs6Cd4RMfJPYnzgvI4BNrFUKsjkcu+WD4OO2A27Pq1n" +
                "50cMchmcaXadJhGrOqH5YmHdOCj5NSHzJYrsW0HPlpuAx/ECMeIZYDh6RMqaFM" +
                "2DXzdKX9NmmyqzJ3o/0lkk/N97gfVRLW5hA29yeAwaCViZNCP8iC9aO0q9fQoj" +
                "oa7NQnAtw=="
    }
}
