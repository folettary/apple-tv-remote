package app.tvremote.core.atv

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/** Thrown when the Apple TV rejects a request or the link fails. */
class CompanionException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * One TCP connection to an Apple TV's Companion service, with frame parsing,
 * request/response matching and the ChaCha20-Poly1305 transport encryption.
 *
 * Ported from pyatv (protocols/companion/connection.py and protocol.py).
 */
class CompanionConnection(
    private val host: String,
    private val port: Int,
    private val scope: CoroutineScope,
) {
    object Frame {
        const val PS_START = 3
        const val PS_NEXT = 4
        const val PV_START = 5
        const val PV_NEXT = 6
        const val U_OPACK = 7
        const val E_OPACK = 8
        const val P_OPACK = 9
    }

    private object MessageType {
        const val EVENT = 1L
        const val REQUEST = 2L
        const val RESPONSE = 3L
    }

    data class Event(val name: String, val content: Map<*, *>)

    private var socket: Socket? = null
    private var output: OutputStream? = null
    private var readerJob: Job? = null
    private val writeLock = Any()

    private var outKey: ByteArray? = null
    private var inKey: ByteArray? = null
    private var outCounter = 0L
    private var inCounter = 0L

    private var xid = Random.nextLong(0, 65536)
    private val pending = ConcurrentHashMap<Any, CompletableDeferred<Map<*, *>>>()

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 32)
    val events: SharedFlow<Event> = _events

    /** Completes when the socket closes for any reason. */
    val closed = CompletableDeferred<Throwable?>()

    val isOpen: Boolean get() = socket?.isConnected == true && !closed.isCompleted

    suspend fun connect(timeoutMs: Int = 4000) = withContext(Dispatchers.IO) {
        val s = app.tvremote.core.net.HomeSockets.socket()
        s.tcpNoDelay = true
        s.keepAlive = true
        s.connect(InetSocketAddress(host, port), timeoutMs)
        socket = s
        output = s.getOutputStream()
        val input = DataInputStream(s.getInputStream().buffered())
        readerJob = scope.launch(Dispatchers.IO) { readLoop(input) }
    }

    fun close() {
        runCatching { socket?.close() }
        socket = null
        fail(CompanionException("Connection closed"))
    }

    fun enableEncryption(outputKey: ByteArray, inputKey: ByteArray) {
        outKey = outputKey
        inKey = inputKey
        outCounter = 0
        inCounter = 0
    }

    /** Sends a pairing frame and waits for the matching reply frame. */
    suspend fun exchangeAuth(frameType: Int, data: MutableMap<String, Any?>, timeoutMs: Long = 8000): Map<*, *> {
        val replyKey = when (frameType) {
            Frame.PS_START -> Frame.PS_NEXT
            Frame.PV_START -> Frame.PV_NEXT
            else -> frameType
        }
        return exchange(frameType, data, "frame:$replyKey", timeoutMs)
    }

    /** Sends an encrypted request and waits for the response with the same transaction id. */
    suspend fun request(identifier: String, content: Map<String, Any?>, timeoutMs: Long = 5000): Map<*, *> {
        val id = nextXid()
        val msg = mutableMapOf<String, Any?>("_i" to identifier, "_t" to MessageType.REQUEST, "_c" to content, "_x" to id)
        return exchange(Frame.E_OPACK, msg, "xid:$id", timeoutMs)
    }

    /** Sends an encrypted event (fire and forget). */
    fun event(identifier: String, content: Map<String, Any?>) {
        val msg = mapOf("_i" to identifier, "_t" to MessageType.EVENT, "_c" to content, "_x" to nextXid())
        send(Frame.E_OPACK, Opack.pack(msg))
    }

    private suspend fun exchange(frameType: Int, data: MutableMap<String, Any?>, key: String, timeoutMs: Long): Map<*, *> {
        if (!data.containsKey("_x")) data["_x"] = nextXid()
        val deferred = CompletableDeferred<Map<*, *>>()
        pending[key] = deferred
        try {
            withContext(Dispatchers.IO) { send(frameType, Opack.pack(data)) }
            val reply = withTimeout(timeoutMs) { deferred.await() }
            reply["_em"]?.let { throw CompanionException("Apple TV refused the command: $it") }
            return reply
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw CompanionException("Apple TV did not answer", e)
        } finally {
            pending.remove(key)
        }
    }

    @Synchronized
    private fun nextXid(): Long = xid++

    private fun send(frameType: Int, plain: ByteArray) {
        synchronized(writeLock) {
            val out = output ?: throw CompanionException("Not connected")
            val key = outKey
            val length = if (key != null && plain.isNotEmpty()) plain.size + 16 else plain.size
            val header = byteArrayOf(frameType.toByte(), (length shr 16).toByte(), (length shr 8).toByte(), length.toByte())
            val payload = if (key != null && plain.isNotEmpty()) {
                HapCrypto.chachaEncrypt(key, counterNonce(outCounter++), plain, header)
            } else plain
            try {
                out.write(header + payload)
                out.flush()
            } catch (e: IOException) {
                close()
                throw CompanionException("Lost connection to Apple TV", e)
            }
        }
    }

    private fun counterNonce(counter: Long): ByteArray = ByteArray(12) { i -> if (i < 8) (counter ushr (8 * i)).toByte() else 0 }

    private fun readLoop(input: DataInputStream) {
        try {
            while (true) {
                val header = ByteArray(4)
                input.readFully(header)
                val length = ((header[1].toInt() and 0xFF) shl 16) or
                    ((header[2].toInt() and 0xFF) shl 8) or (header[3].toInt() and 0xFF)
                var payload = ByteArray(length)
                input.readFully(payload)
                val key = inKey
                if (key != null && payload.isNotEmpty()) {
                    payload = HapCrypto.chachaDecrypt(key, counterNonce(inCounter++), payload, header)
                }
                handleFrame(header[0].toInt() and 0xFF, payload)
            }
        } catch (e: Throwable) {
            fail(e)
        }
    }

    private fun handleFrame(type: Int, payload: ByteArray) {
        if (payload.isEmpty()) return
        val isAuth = type in Frame.PS_START..Frame.PV_NEXT
        val isOpack = type in Frame.U_OPACK..Frame.P_OPACK
        if (!isAuth && !isOpack) return
        val obj = runCatching { Opack.unpack(payload) }.getOrNull() as? Map<*, *> ?: return
        if (isAuth) {
            pending["frame:$type"]?.complete(obj)
            return
        }
        when ((obj["_t"] as? Long)) {
            MessageType.EVENT -> {
                val name = obj["_i"] as? String ?: return
                _events.tryEmit(Event(name, obj["_c"] as? Map<*, *> ?: emptyMap<Any, Any>()))
            }
            MessageType.RESPONSE -> pending["xid:${obj["_x"]}"]?.complete(obj)
        }
    }

    private fun fail(e: Throwable) {
        if (closed.complete(e)) {
            val err = e as? CompanionException ?: CompanionException("Lost connection to Apple TV", e)
            pending.values.forEach { it.completeExceptionally(err) }
            pending.clear()
            runCatching { socket?.close() }
        }
    }
}
