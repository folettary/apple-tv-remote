package app.tvremote.core.firetv

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/** The press never reached the Fire TV (or it refused it), so it's safe to send it another way. */
open class FireRemoteNotSentException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The Fire TV doesn't know this phone's token (any more): pair again with a PIN. */
class FireRemoteNotPairedException : FireRemoteNotSentException("The Fire TV wants a new PIN for its remote.")

/** The PIN typed didn't match the one on the TV. */
class FireRemoteWrongPinException : IOException("That PIN doesn't match the one on the TV. Check it and try again.")

/**
 * The Fire TV's own remote service, the one Amazon's phone app uses: JSON over HTTPS (self-signed)
 * on port 8080. A press is one small request on an open connection, where ADB's `input` starts a
 * whole program for each. Pairing shows a PIN on the TV once and gives back a token. The service
 * sleeps when unused; a request to port 8009 starts it. Not documented by Amazon: everything it
 * does can also be done over ADB, which stays the fallback.
 */
class FireRemoteClient(
    host: String,
    private val token: String? = null,
    private val http: OkHttpClient = client,
    private val base: HttpUrl = "https://$host:8080/".toHttpUrl(),
    private val starter: HttpUrl = "http://$host:8009/".toHttpUrl(),
) {
    /** Starts the remote service if it's asleep. It may turn a sleeping Fire TV on, so only use it on one that's awake. */
    suspend fun start() = withContext(Dispatchers.IO) {
        val url = starter.newBuilder().addPathSegments("apps/FireTVRemote").build()
        runCatching { http.newCall(Request.Builder().url(url).post("".toRequestBody()).build()).execute().close() }
        Unit
    }

    /** Whether the service takes connections; leaves one open, so the next press goes straight out. */
    suspend fun ready(): Boolean = withContext(Dispatchers.IO) {
        // Any answer will do, even "not found": it's the open connection that counts.
        runCatching { http.newCall(request("v1/FireTV").get().build()).execute().close() }.isSuccess
    }

    /** Shows a PIN on the TV. */
    suspend fun showPin(phoneName: String) {
        post("v1/FireTV/pin/display", body = buildJsonObject { put("friendlyName", phoneName) }.toString())
    }

    /** Sends the PIN from the TV's screen; returns the token for later presses. */
    suspend fun verifyPin(pin: String): String {
        val out = try {
            post("v1/FireTV/pin/verify", body = buildJsonObject { put("pin", pin.trim()) }.toString())
        } catch (e: RefusedException) {
            throw FireRemoteWrongPinException()
        } catch (e: FireRemoteNotPairedException) {
            throw FireRemoteWrongPinException()
        }
        val answer = runCatching { Json.parseToJsonElement(out) as JsonObject }.getOrNull()
        return (answer?.get("description") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && !it.equals("OK", ignoreCase = true) }
            ?: throw FireRemoteWrongPinException()
    }

    /** Presses one key ([actionFor]). Throws [FireRemoteNotSentException] when the Fire TV certainly didn't take it. */
    suspend fun press(action: String) { post("v1/FireTV", action = action) }

    private class RefusedException(code: Int) : FireRemoteNotSentException("The Fire TV's remote said no ($code).")

    private fun request(path: String, action: String? = null) = Request.Builder()
        .url(base.newBuilder().addPathSegments(path).apply { action?.let { addQueryParameter("action", it) } }.build())
        .header("X-Api-Key", API_KEY)
        .apply { token?.let { header("X-Client-Token", it) } }

    private suspend fun post(path: String, action: String? = null, body: String = ""): String = withContext(Dispatchers.IO) {
        val req = request(path, action).post(body.toRequestBody(JSON)).build()
        try {
            http.newCall(req).execute().use { r ->
                if (r.code == 401 || r.code == 403) throw FireRemoteNotPairedException()
                if (!r.isSuccessful) throw RefusedException(r.code)
                r.body?.string().orEmpty()
            }
        } catch (e: FireRemoteNotSentException) {
            throw e
        } catch (e: IOException) {
            if (neverConnected(e)) throw FireRemoteNotSentException("The Fire TV's remote isn't answering.", e)
            throw e
        }
    }

    companion object {
        /** The fixed key every copy of Amazon's app sends; the token is what tells phones apart. */
        private const val API_KEY = "0987654321"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        private val client by lazy {
            LanHttp.selfSigned.newBuilder()
                .connectTimeout(1200, TimeUnit.MILLISECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .build()
        }

        /** Failed before the request went out; anything later may have been taken, and must not be sent twice. */
        internal fun neverConnected(e: IOException): Boolean =
            e is ConnectException || e is NoRouteToHostException || e is SSLException ||
                (e is SocketTimeoutException && e.message?.contains("connect", ignoreCase = true) == true)

        /** The remote's name for a Fire TV key, or null for keys that only go over ADB. */
        fun actionFor(key: Int): String? = when (key) {
            FtvKey.DPAD_UP -> "dpad_up"
            FtvKey.DPAD_DOWN -> "dpad_down"
            FtvKey.DPAD_LEFT -> "dpad_left"
            FtvKey.DPAD_RIGHT -> "dpad_right"
            FtvKey.DPAD_CENTER -> "select"
            FtvKey.BACK -> "back"
            FtvKey.HOME -> "home"
            FtvKey.MENU -> "menu"
            else -> null
        }
    }
}
