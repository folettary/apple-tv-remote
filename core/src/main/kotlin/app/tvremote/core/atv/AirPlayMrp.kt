package app.tvremote.core.atv

import app.tvremote.core.image.ImageSize
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.random.Random

/** The Apple TV refused our AirPlay pairing (HTTP 470 or a failed pair-verify): pair for AirPlay. */
class AirPlayAuthException(message: String) : IOException(message)

/**
 * What the Apple TV says is playing, from its Media Remote state.
 * [elapsedS] was the position at [elapsedAtMs]; [positionMs] moves it on while playing.
 */
data class AtvNowPlaying(
    val app: String?,
    val bundleId: String?,
    val title: String?,
    val series: String?,
    /** Often the episode title (or the show, when [title] is the episode). */
    val subtitle: String? = null,
    val season: Int?,
    val episode: Int?,
    val playing: Boolean,
    val durationS: Double?,
    val elapsedS: Double?,
    val elapsedAtMs: Long,
    val stateAtMs: Long = 0,
    val rate: Double,
    val artwork: ByteArray?,
    val artworkUrl: String?,
) {
    fun positionMs(now: Long = System.currentTimeMillis()): Long? = elapsedS?.let { e ->
        val moved = if (playing) (now - elapsedAtMs) / 1000.0 * rate else 0.0
        val s = (e + moved).coerceAtLeast(0.0)
        ((durationS?.let { minOf(s, it) } ?: s) * 1000).toLong()
    }

    override fun equals(other: Any?): Boolean = other is AtvNowPlaying && app == other.app && bundleId == other.bundleId &&
        title == other.title && series == other.series && subtitle == other.subtitle && season == other.season && episode == other.episode &&
        playing == other.playing && durationS == other.durationS && elapsedS == other.elapsedS &&
        elapsedAtMs == other.elapsedAtMs && stateAtMs == other.stateAtMs && rate == other.rate && artworkUrl == other.artworkUrl &&
        (artwork?.size ?: -1) == (other.artwork?.size ?: -1)

    override fun hashCode(): Int = listOf(app, title, series, playing, elapsedS, artwork?.size).hashCode()
}

/** A TCP socket with optional HAP framing: 1024-byte blocks, ChaCha20-Poly1305, 2-byte length as AAD. */
internal class HapSocket(host: String, port: Int, readTimeoutMs: Int) {
    private val socket = app.tvremote.core.net.HomeSockets.socket().apply {
        connect(InetSocketAddress(host, port), 4000)
        tcpNoDelay = true
        soTimeout = readTimeoutMs
    }
    private val raw = DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val out = socket.getOutputStream()
    val localIp: String get() = socket.localAddress.hostAddress ?: "127.0.0.1"

    @Volatile private var outKey: ByteArray? = null
    @Volatile private var inKey: ByteArray? = null
    private var outCounter = 0L
    private var inCounter = 0L
    private var buf = ByteArray(0)

    fun enable(outputKey: ByteArray, inputKey: ByteArray) {
        outKey = outputKey; inKey = inputKey; outCounter = 0; inCounter = 0
    }

    private fun nonce(c: Long) = ByteArray(12) { i -> if (i < 4) 0 else (c ushr (8 * (i - 4))).toByte() }

    @Synchronized fun write(data: ByteArray) {
        val k = outKey
        if (k == null) { out.write(data); out.flush(); return }
        val bos = ByteArrayOutputStream()
        var i = 0
        while (i < data.size) {
            val n = minOf(1024, data.size - i)
            val len = byteArrayOf((n and 0xFF).toByte(), (n shr 8).toByte())
            bos.write(len)
            bos.write(HapCrypto.chachaEncrypt(k, nonce(outCounter++), data.copyOfRange(i, i + n), len))
            i += n
        }
        out.write(bos.toByteArray())
        out.flush()
    }

    private fun fill() {
        val k = inKey
        val more = if (k == null) {
            val tmp = ByteArray(4096)
            val n = raw.read(tmp)
            if (n < 0) throw EOFException("closed")
            tmp.copyOf(n)
        } else {
            val lo = raw.readUnsignedByte()
            val hi = raw.readUnsignedByte()
            val sealed = ByteArray((lo or (hi shl 8)) + 16)
            raw.readFully(sealed)
            HapCrypto.chachaDecrypt(k, nonce(inCounter++), sealed, byteArrayOf(lo.toByte(), hi.toByte()))
        }
        buf += more
    }

    fun readExactly(n: Int): ByteArray {
        while (buf.size < n) fill()
        return buf.copyOf(n).also { buf = buf.copyOfRange(n, buf.size) }
    }

    fun readLine(): String {
        while (true) {
            for (i in 0 until buf.size - 1) {
                if (buf[i] == '\r'.code.toByte() && buf[i + 1] == '\n'.code.toByte()) {
                    val line = String(buf, 0, i)
                    buf = buf.copyOfRange(i + 2, buf.size)
                    return line
                }
            }
            fill()
        }
    }

    /** An HTTP/RTSP message: first line, headers (lower-case names) and body. */
    fun readMessage(): Triple<String, Map<String, String>, ByteArray> {
        val first = readLine()
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine()
            if (line.isEmpty()) break
            val c = line.indexOf(':')
            if (c > 0) headers[line.substring(0, c).trim().lowercase()] = line.substring(c + 1).trim()
        }
        val body = readExactly(headers["content-length"]?.toIntOrNull() ?: 0)
        return Triple(first, headers, body)
    }

    fun close() { runCatching { socket.close() } }
}

/**
 * Media Remote (now playing, seeking) over an AirPlay 2 remote-control session, the way an
 * iPhone's Control Center talks to an Apple TV on tvOS 15 and later:
 *  1. Pair-verify on the AirPlay port (7000) and encrypt the control connection.
 *  2. RTSP SETUP an event channel, RECORD, then SETUP a data stream (type 130).
 *  3. Media Remote protobuf messages flow over the data stream.
 * Reference: pyatv (protocols/airplay ap2_session.py, channels.py; protocols/mrp).
 */
/** "S6:E2 The Girl with the Curls", "S6, E2 · Title", "S6 E2" */
internal val EPISODE_LINE = Regex("""^\s*S(\d+)\s*[:,]?\s*E(\d+)\s*[:\-–·]?\s*(.*)$""", RegexOption.IGNORE_CASE)

/** The player id an app uses when it names none (pyatv: MediaRemote-DefaultPlayer). */
internal const val DEFAULT_PLAYER = "MediaRemote-DefaultPlayer"

/** Artwork size we ask apps for: wide and full-size for the phone's media card. */
internal const val ART_W = 1280
internal const val ART_H = 720
/** Narrower than this and the media card has to stretch it. */
internal const val SHARP_W = 640

/** Names for apps that don't send their own display name. */
internal val APP_NAMES = mapOf(
    "com.disney.disneyplus" to "Disney+",
    "com.netflix.Netflix" to "Netflix",
    "com.wbd.stream" to "HBO Max",
    "com.hbo.hbonow" to "HBO Max",
    "com.cbsvideo.app" to "Paramount+",
    "com.peacocktv.peacock" to "Peacock",
    "com.google.ios.youtubeunplugged" to "YouTube TV",
    "com.google.ios.youtube" to "YouTube",
    "com.amazon.aiv.AIVApp" to "Prime Video",
    "com.apple.TVWatchList" to "Apple TV",
    "com.hulu.plus" to "Disney+",
)

class AirPlayMrp(
    private val host: String,
    private val port: Int,
    private val identity: ClientIdentity,
    private val scope: CoroutineScope,
) {
    private var control: HapSocket? = null
    private var events: HapSocket? = null
    private var data: HapSocket? = null
    private val controlLock = Mutex()
    // Touched from the reader thread and from callers on other threads: thread-safe collections,
    // so reading what's playing while an update arrives can't throw ConcurrentModificationException.
    private val jobs = java.util.concurrent.CopyOnWriteArrayList<Job>()
    private var cseq = 0
    private val sessionId = Random.nextLong(0, 1L shl 32)
    private val dacpId = "%X".format(Random.nextLong() and Long.MAX_VALUE)
    private val activeRemote = Random.nextLong(0, 1L shl 32)
    private val sendSeq = java.util.concurrent.atomic.AtomicLong(Random.nextLong(0x100000000L, 0x1FFFFFFFFL))
    @Volatile private var framesIn = 0
    @Volatile private var framesOut = 0
    @Volatile private var syncIn = 0
    @Volatile private var lastError: String? = null
    private val deviceInfo = CompletableDeferred<Unit>()

    private val _nowPlaying = MutableStateFlow<AtvNowPlaying?>(null)
    val nowPlaying: StateFlow<AtvNowPlaying?> = _nowPlaying
    val closed = CompletableDeferred<Unit>()
    val isOpen get() = !closed.isCompleted && data != null

    // ---------------------------------------------------------------- HTTP on the control port

    private fun httpPost(sock: HapSocket, path: String, body: ByteArray): Pair<Int, ByteArray> {
        val head = "POST $path HTTP/1.1\r\nUser-Agent: AirPlay/320.20\r\nConnection: keep-alive\r\nX-Apple-HKP: 3\r\n" +
            "Content-Type: application/octet-stream\r\nContent-Length: ${body.size}\r\n\r\n"
        sock.write(head.toByteArray() + body)
        val (first, _, resp) = sock.readMessage()
        val code = first.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
        if (code == 470) throw AirPlayAuthException("The Apple TV needs AirPlay pairing")
        return code to resp
    }

    // ---------------------------------------------------------------- pairing (one time)

    /** Starts AirPlay pairing: the Apple TV shows a 4-digit code; pass it to [Pairing.finish]. */
    suspend fun startPairing(): Pairing = withContext(Dispatchers.IO) {
        val sock = HapSocket(host, port, 10_000)
        try {
            httpPost(sock, "/pair-pin-start", ByteArray(0))
            val (_, body) = httpPost(sock, "/pair-setup", Tlv8.write(Tlv8.METHOD to byteArrayOf(0), Tlv8.SEQ_NO to byteArrayOf(1)))
            val tlv = Tlv8.read(body)
            if (tlv.containsKey(Tlv8.ERROR)) throw IOException("Apple TV refused pairing: ${Tlv8.describeError(tlv)}")
            Pairing(sock, HapCrypto.randomBytes(32), tlv.getValue(Tlv8.SALT), tlv.getValue(Tlv8.PUBLIC_KEY))
        } catch (e: Exception) {
            sock.close(); throw e
        }
    }

    inner class Pairing internal constructor(
        private val sock: HapSocket,
        private val seed: ByteArray,
        private val salt: ByteArray,
        private val serverPublic: ByteArray,
    ) {
        suspend fun finish(pin: String): HapCredentials = withContext(Dispatchers.IO) {
            try {
                val pairingId = UUID.randomUUID().toString().uppercase().toByteArray()
                val ourPublic = HapCrypto.ed25519Public(seed)
                val srp = SrpClient("Pair-Setup", pin.trim(), seed)
                srp.process(serverPublic, salt)
                val (_, m4) = httpPost(sock, "/pair-setup", Tlv8.write(Tlv8.SEQ_NO to byteArrayOf(3), Tlv8.PUBLIC_KEY to srp.publicKeyBytes(), Tlv8.PROOF to srp.proof))
                val t4 = Tlv8.read(m4)
                if (t4.containsKey(Tlv8.ERROR)) {
                    if (t4[Tlv8.ERROR]?.firstOrNull()?.toInt() == 0x02) throw WrongPinException(Tlv8.describeError(t4))
                    throw IOException(Tlv8.describeError(t4))
                }
                val signKey = HapCrypto.hkdfSha512("Pair-Setup-Controller-Sign-Salt", "Pair-Setup-Controller-Sign-Info", srp.sessionKey)
                val encKey = HapCrypto.hkdfSha512("Pair-Setup-Encrypt-Salt", "Pair-Setup-Encrypt-Info", srp.sessionKey)
                val signature = HapCrypto.ed25519Sign(seed, signKey + pairingId + ourPublic)
                val inner = Tlv8.write(Tlv8.IDENTIFIER to pairingId, Tlv8.PUBLIC_KEY to ourPublic, Tlv8.SIGNATURE to signature)
                val (_, m6) = httpPost(
                    sock, "/pair-setup",
                    Tlv8.write(Tlv8.SEQ_NO to byteArrayOf(5), Tlv8.ENCRYPTED_DATA to HapCrypto.chachaEncrypt(encKey, "PS-Msg05".toByteArray(), inner)),
                )
                val t6 = Tlv8.read(m6)
                if (t6.containsKey(Tlv8.ERROR)) throw IOException(Tlv8.describeError(t6))
                val result = Tlv8.read(HapCrypto.chachaDecrypt(encKey, "PS-Msg06".toByteArray(), t6.getValue(Tlv8.ENCRYPTED_DATA)))
                HapCredentials(
                    ltpk = result.getValue(Tlv8.PUBLIC_KEY),
                    ltsk = seed,
                    atvId = result.getValue(Tlv8.IDENTIFIER),
                    clientId = pairingId,
                )
            } finally {
                sock.close()
            }
        }

        fun cancel() = sock.close()
    }

    // ---------------------------------------------------------------- connecting

    /** Connects with [creds] (AirPlay or, if the Apple TV accepts them, Companion credentials). */
    suspend fun connect(creds: HapCredentials) = withContext(Dispatchers.IO) {
        try {
            val c = HapSocket(host, port, 8000)
            control = c
            val shared = verify(c, creds)
            c.enable(
                HapCrypto.hkdfSha512("Control-Salt", "Control-Write-Encryption-Key", shared),
                HapCrypto.hkdfSha512("Control-Salt", "Control-Read-Encryption-Key", shared),
            )
            setupEventChannel(shared)
            rtsp("RECORD")
            setupDataChannel(shared)
            jobs += scope.launch(Dispatchers.IO) {
                while (!closed.isCompleted) {
                    delay(2000)
                    if (runCatching { rtsp("POST", "/feedback") }.isFailure) { close(); break }
                }
            }
            startMediaRemote(creds)
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private fun verify(c: HapSocket, creds: HapCredentials): ByteArray {
        val keys = HapCrypto.X25519KeyPair()
        val (code, m2) = httpPost(c, "/pair-verify", Tlv8.write(Tlv8.SEQ_NO to byteArrayOf(1), Tlv8.PUBLIC_KEY to keys.publicKey))
        if (code != 200) throw AirPlayAuthException("AirPlay pair-verify refused ($code)")
        val t2 = Tlv8.read(m2)
        if (t2.containsKey(Tlv8.ERROR)) throw AirPlayAuthException("AirPlay pair-verify refused")
        val serverPublic = t2.getValue(Tlv8.PUBLIC_KEY)
        val shared = keys.agree(serverPublic)
        val sessionKey = HapCrypto.hkdfSha512("Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info", shared)
        val inner = Tlv8.read(HapCrypto.chachaDecrypt(sessionKey, "PV-Msg02".toByteArray(), t2.getValue(Tlv8.ENCRYPTED_DATA)))
        val identifier = inner.getValue(Tlv8.IDENTIFIER)
        if (!HapCrypto.ed25519Verify(creds.ltpk, serverPublic + identifier + keys.publicKey, inner.getValue(Tlv8.SIGNATURE))) {
            throw AirPlayAuthException("These credentials aren't for this Apple TV's AirPlay")
        }
        val ourSig = HapCrypto.ed25519Sign(creds.ltsk, keys.publicKey + creds.clientId + serverPublic)
        val reply = Tlv8.write(Tlv8.IDENTIFIER to creds.clientId, Tlv8.SIGNATURE to ourSig)
        val (code4, m4) = httpPost(
            c, "/pair-verify",
            Tlv8.write(Tlv8.SEQ_NO to byteArrayOf(3), Tlv8.ENCRYPTED_DATA to HapCrypto.chachaEncrypt(sessionKey, "PV-Msg03".toByteArray(), reply)),
        )
        if (code4 != 200 || (m4.isNotEmpty() && Tlv8.read(m4).containsKey(Tlv8.ERROR))) throw AirPlayAuthException("AirPlay pair-verify refused")
        return shared
    }

    /** One RTSP request on the encrypted control connection; returns the response body. */
    private suspend fun rtsp(method: String, uri: String? = null, plist: Map<String, Any>? = null): ByteArray = controlLock.withLock {
        withContext(Dispatchers.IO) {
            val c = control ?: throw IOException("AirPlay not connected")
            val n = cseq++
            val body = plist?.let { BPlist.write(it) } ?: ByteArray(0)
            val sb = StringBuilder("$method ${uri ?: "rtsp://${c.localIp}/$sessionId"} RTSP/1.0\r\n")
            sb.append("CSeq: $n\r\nDACP-ID: $dacpId\r\nActive-Remote: $activeRemote\r\nClient-Instance: $dacpId\r\nUser-Agent: AirPlay/550.10\r\n")
            if (plist != null) sb.append("Content-Type: application/x-apple-binary-plist\r\n")
            if (body.isNotEmpty()) sb.append("Content-Length: ${body.size}\r\n")
            sb.append("\r\n")
            c.write(sb.toString().toByteArray() + body)
            while (true) {
                val (first, headers, resp) = c.readMessage()
                if (headers["cseq"]?.toIntOrNull() != n) continue
                val code = first.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
                if (code == 470) throw AirPlayAuthException("The Apple TV needs AirPlay pairing")
                if (code != 200) throw IOException("AirPlay $method failed ($code)")
                return@withContext resp
            }
            @Suppress("UNREACHABLE_CODE") ByteArray(0)
        }
    }

    private suspend fun setupEventChannel(shared: ByteArray) {
        val resp = BPlist.read(
            rtsp(
                "SETUP",
                plist = mapOf(
                    "isRemoteControlOnly" to true,
                    "osName" to "iPhone OS",
                    "sourceVersion" to "550.10",
                    "timingProtocol" to "None",
                    "model" to identity.model,
                    "deviceID" to identity.deviceId,
                    "osVersion" to "17.4",
                    "osBuildVersion" to "21E219",
                    "macAddress" to identity.deviceId,
                    "sessionUUID" to UUID.randomUUID().toString().uppercase(),
                    "name" to identity.name,
                ),
            ),
        ) as? Map<*, *> ?: throw IOException("AirPlay SETUP gave no event port")
        val eventPort = (resp["eventPort"] as? Number)?.toInt() ?: throw IOException("AirPlay SETUP gave no event port")
        val ev = HapSocket(host, eventPort, 0)
        // Read and write are swapped: the Apple TV is the one that talks on this channel.
        ev.enable(
            HapCrypto.hkdfSha512("Events-Salt", "Events-Read-Encryption-Key", shared),
            HapCrypto.hkdfSha512("Events-Salt", "Events-Write-Encryption-Key", shared),
        )
        events = ev
        jobs += scope.launch(Dispatchers.IO) {
            try {
                while (true) {
                    val (first, headers, _) = ev.readMessage()
                    val proto = first.substringAfterLast(' ').ifBlank { "RTSP/1.0" }
                    val sb = StringBuilder("$proto 200 OK\r\nContent-Length: 0\r\nAudio-Latency: 0\r\n")
                    headers["server"]?.let { sb.append("Server: $it\r\n") }
                    headers["cseq"]?.let { sb.append("CSeq: $it\r\n") }
                    sb.append("\r\n")
                    ev.write(sb.toString().toByteArray())
                }
            } catch (e: Exception) {
                close()
            }
        }
    }

    private suspend fun setupDataChannel(shared: ByteArray) {
        val seed = Random.nextLong(0, Long.MAX_VALUE)
        val resp = BPlist.read(
            rtsp(
                "SETUP",
                plist = mapOf(
                    "streams" to listOf(
                        mapOf(
                            "controlType" to 2,
                            "channelID" to UUID.randomUUID().toString().uppercase(),
                            "seed" to seed,
                            "clientUUID" to UUID.randomUUID().toString().uppercase(),
                            "type" to 130,
                            "wantsDedicatedSocket" to true,
                            "clientTypeUUID" to "1910A70F-DBC0-4242-AF95-115DB30604E1",
                        ),
                    ),
                ),
            ),
        ) as? Map<*, *>
        val stream = (resp?.get("streams") as? List<*>)?.firstOrNull() as? Map<*, *>
        val dataPort = (stream?.get("dataPort") as? Number)?.toInt() ?: throw IOException("AirPlay SETUP gave no data port")
        val d = HapSocket(host, dataPort, 0)
        d.enable(
            HapCrypto.hkdfSha512("DataStream-Salt$seed", "DataStream-Output-Encryption-Key", shared),
            HapCrypto.hkdfSha512("DataStream-Salt$seed", "DataStream-Input-Encryption-Key", shared),
        )
        data = d
        jobs += scope.launch(Dispatchers.IO) {
            try {
                while (true) {
                    val header = d.readExactly(32)
                    val bb = ByteBuffer.wrap(header)
                    val size = bb.int
                    val type = String(header, 4, 4)
                    val seq = ByteBuffer.wrap(header, 20, 8).long
                    val payload = d.readExactly((size - 32).coerceAtLeast(0))
                    framesIn++
                    if (type == "sync") syncIn++
                    if (payload.isNotEmpty()) runCatching { handlePayload(payload) }.onFailure { lastError = "${it::class.simpleName}: ${it.message}" }
                    if (type == "sync") d.write(frame("rply", null, seq, ByteArray(0)))
                }
            } catch (e: Exception) {
                close()
            }
        }
    }

    private fun frame(type: String, command: String?, seq: Long, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(32 + payload.size)
            .putInt(32 + payload.size)
            .put(type.toByteArray().copyOf(12))
            .put(command?.toByteArray()?.copyOf(4) ?: ByteArray(4))
            .putLong(seq)
            .putInt(0)
            .put(payload)
            .array()

    // ---------------------------------------------------------------- Media Remote messages

    /**
     * A ProtocolMessage. Requests carry an identifier (field 2): the Apple TV only answers a
     * request that has one, echoing it back (pyatv's send_and_receive). Without it, DEVICE_INFO,
     * CLIENT_UPDATES_CONFIG and queue requests go unanswered and nothing is pushed until
     * something changes on the TV.
     */
    private fun message(type: Int, ext: Int? = null, inner: PbWriter? = null, request: Boolean = true): ByteArray {
        val w = PbWriter().int(1, type.toLong())
        if (request) w.str(2, UUID.randomUUID().toString().uppercase())
        w.int(4, 0)
        if (ext != null && inner != null) w.msg(ext, inner)
        return w.str(85, UUID.randomUUID().toString().uppercase()).toBytes()
    }

    private fun send(msg: ByteArray) {
        val d = data ?: throw IOException("AirPlay not connected")
        val payload = BPlist.write(mapOf("params" to mapOf("data" to PbWriter.varintBytes(msg.size.toLong()) + msg)))
        d.write(frame("sync", "comm", sendSeq.get(), payload)) // one seqno for the session, like pyatv
        framesOut++
    }

    private suspend fun startMediaRemote(creds: HapCredentials) {
        val info = PbWriter()
            // A fresh id for every session, like pyatv. Reusing one id makes the Apple TV ignore the
            // new session while it still holds an older one with that id (e.g. from before an update).
            .str(1, UUID.randomUUID().toString().uppercase())
            .str(2, identity.name)
            .str(3, "iPhone")
            .str(4, "21E219")
            .str(5, "com.apple.TVRemote")
            .str(6, "344.28")
            .int(7, 1)
            .int(8, 108)
            .bool(9, true)
            .bool(10, true)
            .str(12, "com.apple.TVMusic")
            .bool(13, true)
            .bool(14, true)
            .bool(15, true)
            .int(17, 2)
            .int(21, 1)
            .int(22, 1)
        send(message(15, 20, info)) // DEVICE_INFO_MESSAGE; nothing else is answered before it
        // Carry on even without an answer: pushes still arrive when something changes.
        if (withTimeoutOrNull(6000) { deviceInfo.await() } == null) lastError = "no answer to DEVICE_INFO"
        send(message(38, 42, PbWriter().int(1, 2), request = false)) // SET_CONNECTION_STATE: Connected
        send(message(16, 21, PbWriter().bool(1, true).bool(2, false).bool(3, true).bool(4, true).bool(5, true))) // CLIENT_UPDATES_CONFIG
        send(message(24)) // GET_KEYBOARD_SESSION
    }

    /** Jumps to [seconds] in what's playing. */
    suspend fun seek(seconds: Double) = withContext(Dispatchers.IO) {
        send(message(1, 6, PbWriter().int(1, 45).msg(2, PbWriter().double(9, seconds)))) // SeekToPlaybackPosition
    }

    /**
     * Asks the Apple TV for the current item again (state, position, metadata). Used when
     * Companion's play/pause flags change, so the position and state are re-anchored even if
     * the Apple TV didn't push an update for this player.
     */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        send(message(32, 37, PbWriter().int(1, 0).int(2, 1).bool(3, true).double(4, -1.0).double(5, 400.0).bool(13, true)))
    }

    private val connectionStates = java.util.concurrent.CopyOnWriteArrayList<String>()

    private fun handlePayload(payload: ByteArray) {
        val root = BPlist.read(payload) as? Map<*, *> ?: run { lastError = "payload not a dictionary"; return }
        var bytes = ((root["params"] as? Map<*, *>)?.get("data") as? ByteArray)
            ?: run { if (root.isNotEmpty()) lastError = "no params.data in ${root.keys}"; return }
        while (bytes.isNotEmpty()) {
            val one: ByteArray
            if (bytes[0].toInt() == 0x08) {
                one = bytes; bytes = ByteArray(0)
            } else {
                var shift = 0; var len = 0L; var p = 0
                while (true) {
                    val b = bytes[p++].toInt() and 0xFF
                    len = len or ((b and 0x7F).toLong() shl shift)
                    if (b and 0x80 == 0) break
                    shift += 7
                }
                if (p + len > bytes.size) return
                one = bytes.copyOfRange(p, p + len.toInt())
                bytes = bytes.copyOfRange(p + len.toInt(), bytes.size)
            }
            runCatching { handle(PbMessage.read(one)) }.onFailure { lastError = "message: ${it::class.simpleName}: ${it.message}" }
        }
    }

    /**
     * One player inside an app. An app can run several (Netflix: the show plus a preview or
     * trailer player), each with its own item, so they're kept apart by app AND player, as
     * pyatv does. Sharing one record let a metadata-less player wipe the show's title.
     */
    private class Player(val bundle: String, val id: String) {
        val key get() = "$bundle|$id"
        var app: String? = null
        /** Item we last asked the full metadata for, so we ask once per item. */
        var metaAskedFor: String? = null
        var state: Int? = null
        /** When play/pause last changed here (state or rate), to compare with Companion's flags. */
        var stateAt = 0L
        var itemId: String? = null
        val meta = HashMap<Int, Any>()
        var legacy: PbMessage? = null
        var artwork: ByteArray? = null
        var artworkAskedFor: String? = null
        var updatedAt = 0L
        var receivedAt = System.currentTimeMillis()
    }

    private val players = java.util.concurrent.ConcurrentHashMap<String, Player>()

    /** What the Apple TV last sent about the current item, for the details view in Settings. */
    @Volatile private var detail: String = "No now-playing info yet"

    /** What's been received, then what the Apple TV last said about the current item. */
    val debug: String get() = "frames in=$framesIn (sync $syncIn) out=$framesOut${lastError?.let { " error=$it" } ?: ""} messages=${synchronized(seen) { seen.toString() }} " +
        "last=${if (lastMessageAt == 0L) "never" else "${(System.currentTimeMillis() - lastMessageAt) / 1000}s ago"}" +
        "${if (connectionStates.isEmpty()) "" else " connState=${connectionStates.takeLast(4)}"}\n$detail"
    private var activeBundle: String? = null
    /** The player each app says is current (SET_NOW_PLAYING_PLAYER), by bundle. */
    private val activePlayer = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val appNames = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun player(path: PbMessage?): Player {
        val client = path?.msg(2)
        val bundle = client?.str(2) ?: activeBundle ?: ""
        val id = path?.msg(3)?.str(1) ?: activePlayer[bundle] ?: DEFAULT_PLAYER
        val p = players.getOrPut("$bundle|$id") { Player(bundle, id) }
        client?.str(7)?.let { p.app = it; appNames[bundle] = it }
        if (p.app == null) p.app = appNames[bundle]
        p.updatedAt = System.currentTimeMillis()
        return p
    }

    private fun mergeItem(p: Player, item: PbMessage) {
        val id = item.str(1)
        if (id != null && p.itemId != null && id != p.itemId) { p.meta.clear(); p.artwork = null; p.legacy = null }
        if (id != null) p.itemId = id
        val oldRate = p.meta[39]
        item.msg(2)?.fields?.forEach { (k, v) -> v.lastOrNull()?.let { if (!blankOver(p.meta[k], it)) p.meta[k] = it } }
        if (p.meta[39] != oldRate) p.stateAt = System.currentTimeMillis()
        item.bytes(3)?.takeIf { it.isNotEmpty() }?.let { p.artwork = biggerArt(p.artwork, it) }
        p.receivedAt = System.currentTimeMillis()
    }

    private val seen = java.util.TreeMap<Int, Int>()
    /** When the Apple TV last sent anything on this session. */
    @Volatile var lastMessageAt = 0L; private set

    /** One Media Remote message from the Apple TV. Internal so tests can feed it what the Apple TV sends. */
    internal fun handle(m: PbMessage) {
        synchronized(seen) { seen.merge(m.int(1)?.toInt() ?: -1, 1, Int::plus) }
        lastMessageAt = System.currentTimeMillis()
        when (m.int(1)) {
            15 -> deviceInfo.complete(Unit)
            4 -> m.msg(9)?.let { s -> // SET_STATE
                val p = player(s.msg(9))
                s.int(6)?.let { if (it != p.state) { p.state = it; p.stateAt = System.currentTimeMillis() } }
                val item = s.msg(3)?.msgs(2)?.firstOrNull()
                if (s.has(10)) {
                    // Answer to our queue request: fresh for the same item, but never wipes art we have.
                    item?.bytes(3)?.takeIf { it.isNotEmpty() }?.let { p.artwork = biggerArt(p.artwork, it) }
                    val same = item?.str(1) == null || p.itemId == null || item.str(1) == p.itemId
                    item?.msg(2)?.fields?.forEach { (k, v) -> if (same || !p.meta.containsKey(k)) v.lastOrNull()?.let { if (!blankOver(p.meta[k], it)) p.meta[k] = it } }
                    if (same && item != null) p.receivedAt = System.currentTimeMillis()
                } else item?.let { mergeItem(p, it) }
                s.msg(1)?.let { p.legacy = it; p.receivedAt = System.currentTimeMillis() }
                if (s.msg(9)?.msg(2)?.str(2) != null && activeBundle == null) activeBundle = p.bundle
            }
            56 -> m.msg(60)?.let { u -> // UPDATE_CONTENT_ITEM
                val p = player(u.msg(2))
                u.msgs(1).forEach { item -> if (item.str(1) == null || p.itemId == null || item.str(1) == p.itemId) mergeItem(p, item) }
            }
            46 -> m.msg(50)?.msg(1)?.let { c -> // SET_NOW_PLAYING_CLIENT
                c.str(2)?.let { b -> activeBundle = b; c.str(7)?.let { n -> appNames[b] = n; players.values.filter { it.bundle == b }.forEach { it.app = n } } }
            }
            38 -> { // SET_CONNECTION_STATE from the Apple TV: only noted for the details view.
                // Closing on it (PR 54) made sessions churn and the Apple TV stop answering.
                connectionStates.add(m.msg(42)?.int(1)?.toString() ?: "?")
                return
            }
            47 -> m.msg(51)?.msg(1)?.let { path -> // SET_NOW_PLAYING_PLAYER
                val b = path.msg(2)?.str(2) ?: return@let
                activeBundle = b
                path.msg(3)?.str(1)?.let { activePlayer[b] = it }
            }
            else -> return
        }
        publish()
    }

    /** Whether this player has a title for its current item. */
    private fun Player.titled() = (meta[1] as? ByteArray)?.let { String(it).isNotBlank() } == true || legacy?.str(9)?.isNotBlank() == true ||
        (meta[7] as? ByteArray)?.let { String(it).isNotBlank() && EPISODE_LINE.find(String(it)) == null } == true

    /**
     * A blank text field (HBO Max sends an empty title mid-movie) never replaces one that says
     * something: that's how the card lost the movie's name and showed "TV Remote is running".
     */
    private fun blankOver(old: Any?, new: Any): Boolean =
        new is ByteArray && old is ByteArray && String(old).isNotBlank() && String(new).isBlank()

    /** Keeps the larger picture: a later update's thumbnail never replaces the full-size art we asked for. */
    private fun biggerArt(old: ByteArray?, new: ByteArray): ByteArray {
        if (old == null) return new
        val o = ImageSize.of(old)?.first ?: 0
        val n = ImageSize.of(new)?.first ?: 0
        return if (n >= o) new else old
    }

    /**
     * The player to show: in the current app, its current player if that one knows the title,
     * else the app's player that does (playing first), else the current one. With no current
     * app, whatever played last.
     */
    private fun pick(): Player? {
        val inApp = pickInActiveApp()
        if (inApp?.state == 1) return inApp
        // The Apple TV doesn't always move "now playing" to a new app (YouTube TV): the last app's
        // paused show stays current while another app's player plays. Playing beats paused.
        // Likewise a show paused in that other app after the current app's item last changed.
        // A playing player counts even before it has a title (Netflix sends the title later, if
        // at all): its app is right, and the old app's title would be wrong.
        val others = players.values.filter { it.bundle != inApp?.bundle }
        val elsewhere = others.filter { it.state == 1 }
            .sortedWith(compareByDescending<Player> { it.titled() }.thenByDescending { it.updatedAt }).firstOrNull()
            ?: others.filter { it.titled() && it.state == 2 && it.stateAt > (inApp?.stateAt ?: 0L) + 2000 }.maxByOrNull { it.stateAt }
        return elsewhere ?: inApp
    }

    private fun pickInActiveApp(): Player? {
        val b = activeBundle ?: return players.values.filter { it.state == 1 }.maxByOrNull { it.updatedAt }
        val mine = players.values.filter { it.bundle == b }
        val current = mine.firstOrNull { it.id == (activePlayer[b] ?: DEFAULT_PLAYER) } ?: mine.maxByOrNull { it.updatedAt }
        if (current != null && current.titled()) return current
        return mine.filter { it.titled() }.sortedWith(compareByDescending<Player> { it.state == 1 }.thenByDescending { it.updatedAt }).firstOrNull()
            ?: current
            ?: players.values.filter { it.state == 1 }.maxByOrNull { it.updatedAt }
    }

    private fun publish() {
        val p = pick()
        if (p == null) { _nowPlaying.value = null; return }
        fun str(f: Int) = (p.meta[f] as? ByteArray)?.let { String(it).trim().ifBlank { null } }
        fun dbl(f: Int) = (p.meta[f] as? Long)?.let { java.lang.Double.longBitsToDouble(it) }
        fun int(f: Int) = (p.meta[f] as? Long)?.toInt()
        fun flt(f: Int) = (p.meta[f] as? Int)?.let { java.lang.Float.intBitsToFloat(it).toDouble() }
        val legacy = p.legacy
        // Some apps (Disney+) put the episode in one line, field 7: "S6:E2 The Girl with the Curls".
        val episodeLine = str(7)?.let { EPISODE_LINE.find(it) }
        // HBO Max leaves the title (1) blank and names the movie in field 7 ("Meet the Fockers").
        val title = str(1) ?: legacy?.str(9)?.trim()?.ifBlank { null } ?: str(7)?.takeIf { episodeLine == null }
        val rateRaw = flt(39) ?: legacy?.float(5)?.toDouble()
        // Playing needs the state AND a moving rate: some apps keep state=playing and only drop the rate.
        val playing = (p.state == 1 && (rateRaw == null || rateRaw > 0)) || (p.state == null && (rateRaw ?: 0.0) > 0)
        if (title == null && p.state != 1 && p.state != 2) { _nowPlaying.value = null; return }
        val stamp = dbl(74) ?: legacy?.double(8)
        val elapsedAt = stamp?.let { ((it + 978307200.0) * 1000).toLong() } ?: p.receivedAt
        val artUrl = str(70)?.replace("{w}", "$ART_W")?.replace("{h}", "$ART_H")?.replace("{f}", "jpg")?.replace("{c}", "bb")
        detail = buildString {
            append("app=${p.app} bundle=${p.bundle} state=${p.state} item=${p.itemId}\n")
            append("active=$activeBundle/${activeBundle?.let { activePlayer[it] }} players=${players.values.joinToString { "${it.key}:${it.state}${if (it.titled()) ":titled" else ""}" }}\n")
            p.meta.toSortedMap().forEach { (k, v) ->
                val shown = when (v) {
                    is ByteArray -> String(v).filter { it.code in 32..126 }.take(60).ifBlank { "${v.size} bytes" }
                    is Long -> "$v / ${"%.1f".format(java.lang.Double.longBitsToDouble(v))}"
                    is Int -> "%.2f".format(java.lang.Float.intBitsToFloat(v))
                    else -> v.toString()
                }
                append("$k: $shown\n")
            }
            legacy?.fields?.keys?.let { append("legacy fields: $it\n") }
            append("artwork: ${p.artwork?.size ?: 0} bytes, asked=${p.artworkAskedFor != null}")
        }
        _nowPlaying.value = AtvNowPlaying(
            app = p.app ?: APP_NAMES[p.bundle],
            bundleId = p.bundle.ifBlank { null },
            title = title,
            series = str(63),
            subtitle = str(2) ?: episodeLine?.groupValues?.get(3)?.trim()?.ifBlank { null },
            season = int(10)?.takeIf { it > 0 } ?: episodeLine?.groupValues?.get(1)?.toIntOrNull(),
            episode = int(11)?.takeIf { it > 0 } ?: episodeLine?.groupValues?.get(2)?.toIntOrNull(),
            playing = playing,
            durationS = (dbl(14) ?: legacy?.double(3))?.takeIf { it > 0 && it.isFinite() },
            elapsedS = dbl(35) ?: legacy?.double(4),
            elapsedAtMs = elapsedAt,
            stateAtMs = p.stateAt,
            rate = (rateRaw?.takeIf { it > 0 } ?: 1.0),
            artwork = p.artwork,
            artworkUrl = artUrl,
        )
        // No title for this item (it came with a state change only): ask for the full item once.
        val id = p.itemId
        if (title == null && id != null && p.metaAskedFor != id) {
            p.metaAskedFor = id
            runCatching { send(message(32, 37, PbWriter().int(1, 0).int(2, 1).bool(3, true).double(4, ART_W.toDouble()).double(5, -1.0).bool(13, true))) }
        }
        // Ask once per item for full-size artwork when the update has none, or only a thumbnail
        // (the phone's media card is about 840 px wide, so anything much smaller looks blurry).
        val small = p.artwork?.let { (ImageSize.of(it)?.first ?: 0) < SHARP_W } ?: true
        if (small && artUrl == null && id != null && p.artworkAskedFor != id) {
            p.artworkAskedFor = id
            runCatching { send(message(32, 37, PbWriter().int(1, 0).int(2, 1).double(4, ART_W.toDouble()).double(5, -1.0).bool(13, true))) }
        }
    }

    fun close() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        control?.close(); events?.close(); data?.close()
        control = null; events = null; data = null
        _nowPlaying.value = null
        closed.complete(Unit)
    }
}
