package app.tvremote.core.atv

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import java.util.UUID
import kotlin.random.Random

/** Buttons the Apple TV accepts through the Companion "_hidC" command. */
enum class AtvButton(val code: Int) {
    UP(1), DOWN(2), LEFT(3), RIGHT(4), MENU(5), SELECT(6), HOME(7),
    VOLUME_UP(8), VOLUME_DOWN(9), SIRI(10), SCREENSAVER(11), SLEEP(12), WAKE(13),
    PLAY_PAUSE(14), CHANNEL_UP(15), CHANNEL_DOWN(16), GUIDE(17), PAGE_UP(18), PAGE_DOWN(19),
}

enum class AtvMediaCommand(val code: Int) {
    PLAY(1), PAUSE(2), NEXT(3), PREVIOUS(4), SKIP_BY(7),
}

/** Identity this phone presents to the Apple TV. Persist it so the Apple TV sees the same device. */
data class ClientIdentity(
    val name: String,
    val model: String = "iPhone14,3",
    val deviceId: String = randomMac(),
    val rpId: String = Random.nextBytes(6).toHex(),
) {
    companion object {
        fun randomMac(): String = Random.nextBytes(6).joinToString(":") { "%02X".format(it) }
    }
}

/**
 * High-level Apple TV client over the Companion protocol: pairing, remote buttons,
 * power, app launching and URL deep links.
 *
 * Create one per connection attempt; [AppleTvSession] in the app layer handles
 * reconnecting by creating new clients.
 */
class AppleTvClient(
    private val host: String,
    private val port: Int,
    private val identity: ClientIdentity,
    private val scope: CoroutineScope,
) {
    private val conn = CompanionConnection(host, port, scope)
    private var sid: Long = 0

    val events: SharedFlow<CompanionConnection.Event> get() = conn.events

    /**
     * Which media controls the Apple TV offers right now ("_iMC" flags): Pause means something is
     * playing, Play without Pause means something is paused, none means nothing is up. Null until
     * the Apple TV has said. Collected from the start so the first report isn't missed.
     */
    val mediaFlags = kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)
    /**
     * True while a text field (a search box's keyboard) has focus on the Apple TV, from its
     * "_tiStarted" / "_tiStopped" events. False until it says otherwise.
     */
    val keyboardOpen = kotlinx.coroutines.flow.MutableStateFlow(false)
    private val flagsJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
        conn.events.collect { e ->
            when (e.name) {
                "_iMC" -> (e.content["_mcF"] as? Number)?.let { mediaFlags.value = it.toLong() }
                "_tiStarted" -> keyboardOpen.value = true
                "_tiStopped" -> keyboardOpen.value = false
            }
        }
    }
    val isOpen: Boolean get() = conn.isOpen
    val closed get() = conn.closed

    // ---------------------------------------------------------------- pairing

    /**
     * Starts pairing. The Apple TV shows a 4-digit PIN; pass it to [Pairing.finish].
     */
    suspend fun startPairing(): Pairing {
        conn.connect()
        val seed = HapCrypto.randomBytes(32)
        val resp = conn.exchangeAuth(
            CompanionConnection.Frame.PS_START,
            mutableMapOf(
                "_pd" to Tlv8.write(Tlv8.METHOD to byteArrayOf(0), Tlv8.SEQ_NO to byteArrayOf(1)),
                "_pwTy" to 1,
            ),
        )
        val tlv = pairingData(resp)
        return Pairing(seed, tlv.getValue(Tlv8.SALT), tlv.getValue(Tlv8.PUBLIC_KEY))
    }

    inner class Pairing internal constructor(
        private val seed: ByteArray,
        private val salt: ByteArray,
        private val serverPublic: ByteArray,
    ) {
        suspend fun finish(pin: String): HapCredentials {
            val pairingId = UUID.randomUUID().toString().toByteArray()
            val ourPublic = HapCrypto.ed25519Public(seed)

            val srp = SrpClient("Pair-Setup", pin.trim(), seed)
            srp.process(serverPublic, salt)
            var resp = conn.exchangeAuth(
                CompanionConnection.Frame.PS_NEXT,
                mutableMapOf(
                    "_pd" to Tlv8.write(
                        Tlv8.SEQ_NO to byteArrayOf(3),
                        Tlv8.PUBLIC_KEY to srp.publicKeyBytes(),
                        Tlv8.PROOF to srp.proof,
                    ),
                    "_pwTy" to 1,
                ),
            )
            pairingData(resp) // throws on a wrong PIN

            val signKey = HapCrypto.hkdfSha512(
                "Pair-Setup-Controller-Sign-Salt", "Pair-Setup-Controller-Sign-Info", srp.sessionKey,
            )
            val encKey = HapCrypto.hkdfSha512("Pair-Setup-Encrypt-Salt", "Pair-Setup-Encrypt-Info", srp.sessionKey)
            val signature = HapCrypto.ed25519Sign(seed, signKey + pairingId + ourPublic)
            val inner = Tlv8.write(
                Tlv8.IDENTIFIER to pairingId,
                Tlv8.PUBLIC_KEY to ourPublic,
                Tlv8.SIGNATURE to signature,
                Tlv8.NAME to Opack.pack(mapOf("name" to identity.name)),
            )
            resp = conn.exchangeAuth(
                CompanionConnection.Frame.PS_NEXT,
                mutableMapOf(
                    "_pd" to Tlv8.write(
                        Tlv8.SEQ_NO to byteArrayOf(5),
                        Tlv8.ENCRYPTED_DATA to HapCrypto.chachaEncrypt(encKey, "PS-Msg05".toByteArray(), inner),
                    ),
                    "_pwTy" to 1,
                ),
            )
            val sealed = pairingData(resp).getValue(Tlv8.ENCRYPTED_DATA)
            val result = Tlv8.read(HapCrypto.chachaDecrypt(encKey, "PS-Msg06".toByteArray(), sealed))
            conn.close()
            return HapCredentials(
                ltpk = result.getValue(Tlv8.PUBLIC_KEY),
                ltsk = seed,
                atvId = result.getValue(Tlv8.IDENTIFIER),
                clientId = pairingId,
            )
        }

        fun cancel() = conn.close()
    }

    // ------------------------------------------------------------ connecting

    /** Connects, verifies the stored pairing, and opens a remote-control session. */
    suspend fun connect(credentials: HapCredentials) {
        conn.connect()
        verify(credentials)
        conn.request(
            "_systemInfo",
            mapOf(
                "_bf" to 0, "_cf" to 512, "_clFl" to 128,
                "_i" to identity.rpId,
                "_idsID" to credentials.clientId,
                "_pubID" to identity.deviceId,
                "_sf" to 256, "_sv" to "170.18",
                "model" to identity.model,
                "name" to identity.name,
            ),
        )
        conn.request("_touchStart", mapOf("_height" to 1000.0, "_tFl" to 0, "_width" to 1000.0))
        val localSid = Random.nextLong(0, 0xFFFFFFFFL)
        val resp = conn.request("_sessionStart", mapOf("_srvT" to "com.apple.tvremoteservices", "_sid" to localSid))
        val remoteSid = (resp["_c"] as? Map<*, *>)?.get("_sid") as? Long ?: 0L
        sid = (remoteSid shl 32) or localSid
        runCatching { conn.request("TVRCSessionStart", mapOf("ProtocolVersionKey" to "1.2")) }
        conn.event("_interest", mapOf("_regEvents" to listOf("SystemStatus", "TVSystemStatus")))
        runCatching { conn.event("_interest", mapOf("_regEvents" to listOf("_iMC"))) }
        runCatching { conn.event("_interest", mapOf("_regEvents" to listOf("_tiStarted", "_tiStopped"))) }
    }

    private suspend fun verify(creds: HapCredentials) {
        val keys = HapCrypto.X25519KeyPair()
        val resp = conn.exchangeAuth(
            CompanionConnection.Frame.PV_START,
            mutableMapOf(
                "_pd" to Tlv8.write(Tlv8.SEQ_NO to byteArrayOf(1), Tlv8.PUBLIC_KEY to keys.publicKey),
                "_auTy" to 4,
            ),
        )
        val tlv = pairingData(resp)
        val serverPublic = tlv.getValue(Tlv8.PUBLIC_KEY)
        val shared = keys.agree(serverPublic)
        val sessionKey = HapCrypto.hkdfSha512("Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info", shared)

        val inner = Tlv8.read(
            HapCrypto.chachaDecrypt(sessionKey, "PV-Msg02".toByteArray(), tlv.getValue(Tlv8.ENCRYPTED_DATA)),
        )
        val identifier = inner.getValue(Tlv8.IDENTIFIER)
        val signature = inner.getValue(Tlv8.SIGNATURE)
        if (!identifier.contentEquals(creds.atvId)) {
            throw CompanionException("This isn't the Apple TV we paired with")
        }
        if (!HapCrypto.ed25519Verify(creds.ltpk, serverPublic + identifier + keys.publicKey, signature)) {
            throw CompanionException("Apple TV signature check failed")
        }
        val ourSig = HapCrypto.ed25519Sign(creds.ltsk, keys.publicKey + creds.clientId + serverPublic)
        val reply = Tlv8.write(Tlv8.IDENTIFIER to creds.clientId, Tlv8.SIGNATURE to ourSig)
        val resp2 = conn.exchangeAuth(
            CompanionConnection.Frame.PV_NEXT,
            mutableMapOf(
                "_pd" to Tlv8.write(
                    Tlv8.SEQ_NO to byteArrayOf(3),
                    Tlv8.ENCRYPTED_DATA to HapCrypto.chachaEncrypt(sessionKey, "PV-Msg03".toByteArray(), reply),
                ),
            ),
        )
        pairingData(resp2, requireData = false)

        val outKey = HapCrypto.hkdfSha512("", "ClientEncrypt-main", shared)
        val inKey = HapCrypto.hkdfSha512("", "ServerEncrypt-main", shared)
        conn.enableEncryption(outKey, inKey)
    }

    private fun pairingData(resp: Map<*, *>, requireData: Boolean = true): Map<Int, ByteArray> {
        val pd = resp["_pd"] as? ByteArray
        if (pd == null) {
            if (requireData) throw CompanionException("Apple TV sent no pairing data")
            return emptyMap()
        }
        val tlv = Tlv8.read(pd)
        if (tlv.containsKey(Tlv8.ERROR)) {
            val msg = Tlv8.describeError(tlv)
            if (tlv[Tlv8.ERROR]?.firstOrNull()?.toInt() == 0x02) throw WrongPinException(msg)
            throw CompanionException(msg)
        }
        return tlv
    }

    fun close() {
        runCatching { conn.event("_interest", mapOf("_deregEvents" to listOf("SystemStatus", "TVSystemStatus", "_iMC", "_tiStarted", "_tiStopped"))) }
        flagsJob.cancel()
        conn.close()
    }

    // --------------------------------------------------------------- commands

    /** Press and release a button. Use [longPress] for e.g. holding Home or Select. */
    suspend fun press(button: AtvButton) {
        conn.request("_hidC", mapOf("_hBtS" to 1, "_hidC" to button.code))
        conn.request("_hidC", mapOf("_hBtS" to 2, "_hidC" to button.code))
    }

    suspend fun longPress(button: AtvButton, holdMs: Long = 1000) {
        conn.request("_hidC", mapOf("_hBtS" to 1, "_hidC" to button.code))
        delay(holdMs)
        conn.request("_hidC", mapOf("_hBtS" to 2, "_hidC" to button.code))
    }

    suspend fun wake() {
        conn.request("_hidC", mapOf("_hBtS" to 2, "_hidC" to AtvButton.WAKE.code))
    }

    suspend fun sleep() {
        conn.request("_hidC", mapOf("_hBtS" to 2, "_hidC" to AtvButton.SLEEP.code))
    }

    suspend fun media(command: AtvMediaCommand, args: Map<String, Any?> = emptyMap()) {
        conn.request("_mcc", mapOf("_mcc" to command.code) + args)
    }

    /** Skips forward (positive) or back (negative) by [seconds]. */
    suspend fun skip(seconds: Double) = media(AtvMediaCommand.SKIP_BY, mapOf("_skpS" to seconds))

    /** Trackpad swipe in a 1000x1000 coordinate space. */
    suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, durationMs: Long = 200) {
        val start = System.nanoTime()
        val steps = (durationMs / 16).coerceAtLeast(2)
        touch(fromX, fromY, 1, start)
        for (i in 1 until steps) {
            val x = fromX + (toX - fromX) * i / steps
            val y = fromY + (toY - fromY) * i / steps
            touch(x.toInt(), y.toInt(), 3, start)
            delay(16)
        }
        touch(toX, toY, 4, start)
    }

    private fun touch(x: Int, y: Int, phase: Int, base: Long) {
        conn.event(
            "_hidT",
            mapOf(
                "_ns" to (System.nanoTime() - base),
                "_tFg" to 1,
                "_cx" to x.coerceIn(0, 1000),
                "_tPh" to phase,
                "_cy" to y.coerceIn(0, 1000),
            ),
        )
    }

    /** Launches an app by bundle id, e.g. "com.netflix.Netflix". */
    suspend fun launchApp(bundleId: String) {
        conn.request("_launchApp", mapOf("_bundleID" to bundleId))
    }

    /** Opens a URL (universal link or custom scheme) on the Apple TV, which routes it to the right app. */
    /**
     * Types [text] into the text field that has focus on the Apple TV (search boxes included),
     * replacing what's there. Returns false when no text field is focused right now.
     */
    suspend fun typeText(text: String, replace: Boolean = true): Boolean {
        runCatching { conn.request("_tiStop", emptyMap()) }
        val resp = conn.request("_tiStart", emptyMap())
        val tiD = (resp["_c"] as? Map<*, *>)?.get("_tiD") as? ByteArray ?: return false
        val session = Rti.sessionUuid(tiD) ?: return false
        if (replace) conn.event("_tiC", mapOf("_tiV" to 1, "_tiD" to Rti.clearPayload(session)))
        if (text.isNotEmpty()) conn.event("_tiC", mapOf("_tiV" to 1, "_tiD" to Rti.inputPayload(session, text)))
        return true
    }

    /** True when a text field (a search box's keyboard) has focus on the Apple TV right now. Types nothing. */
    suspend fun textFieldFocused(): Boolean {
        runCatching { conn.request("_tiStop", emptyMap()) }
        val resp = conn.request("_tiStart", emptyMap())
        val tiD = (resp["_c"] as? Map<*, *>)?.get("_tiD") as? ByteArray ?: return false
        return Rti.sessionUuid(tiD) != null
    }

    suspend fun openUrl(url: String) {
        conn.request("_launchApp", mapOf("_urlS" to url))
    }

    /** Returns bundle id -> app name for every app the Apple TV can launch. */
    suspend fun appList(): Map<String, String> {
        val resp = conn.request("FetchLaunchableApplicationsEvent", emptyMap())
        val c = resp["_c"] as? Map<*, *> ?: return emptyMap()
        return c.entries.mapNotNull { (k, v) -> (k as? String)?.let { it to (v as? String ?: it) } }.toMap()
    }

    /** Asks whether the Apple TV is awake. Returns null if this tvOS version doesn't say. */
    /**
     * True if the Apple TV answers on this connection. An answer that refuses the request
     * still proves the link works; only silence or a broken socket counts as dead.
     */
    suspend fun ping(timeoutMs: Long = 2500): Boolean = try {
        conn.request("FetchAttentionState", emptyMap(), timeoutMs = timeoutMs)
        true
    } catch (e: CompanionException) {
        conn.isOpen && e.message?.contains("did not answer") != true
    } catch (e: java.io.IOException) {
        false
    }

    suspend fun isAwake(): Boolean? = runCatching {
        val resp = conn.request("FetchAttentionState", emptyMap(), timeoutMs = 2000)
        val state = (resp["_c"] as? Map<*, *>)?.get("state") as? Long ?: return null
        state != 1L
    }.getOrNull()
}

class WrongPinException(message: String) : java.io.IOException(message)
