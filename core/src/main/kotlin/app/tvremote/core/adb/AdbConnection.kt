package app.tvremote.core.adb

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The device didn't accept this phone's key (and no prompt was allowed, or it was declined). */
class AdbNotAllowedException(message: String) : IOException(message)

/** Why a device couldn't be reached over ADB, as far as the failed connection shows. */
enum class AdbFault {
    /** Something is at the address, but not with ADB debugging on. */
    REFUSED,
    /** Nothing at the address answered at all. */
    SILENT,
    /** The connection opened, but the device never finished signing in: its ADB is stuck. */
    STUCK,
    OTHER;

    companion object {
        fun of(e: Throwable): AdbFault = when {
            e.message?.contains("refused", ignoreCase = true) == true -> REFUSED
            e is AdbStuckException -> STUCK
            e is SocketTimeoutException || e is java.net.NoRouteToHostException ||
                e.message?.contains("EHOSTUNREACH") == true || e.message?.contains("ETIMEDOUT") == true -> SILENT
            else -> OTHER
        }
    }
}

/** The device took the connection but didn't answer the sign-in. */
class AdbStuckException(message: String, cause: Throwable) : IOException(message, cause)

/**
 * A network ADB connection (the "ADB debugging" a Fire TV offers on port 5555). It signs in
 * with [key]; a device that doesn't know the key yet shows "Allow USB debugging?" when
 * [allowPrompt] is set. Commands run as shell streams over the one connection, each answered
 * as a whole (`shell:dumpsys power` and so on). One reader thread serves every stream.
 */
class AdbConnection(
    private val host: String,
    private val key: AdbKey,
    private val port: Int = 5555,
    private val clientName: String = "TV Remote",
) : Closeable {
    private val socket = app.tvremote.core.net.HomeSockets.socket()
    private lateinit var input: DataInputStream
    private lateinit var output: OutputStream
    private val writeLock = Any()
    private val nextId = AtomicInteger(1)
    private val streams = ConcurrentHashMap<Int, Stream>()
    @Volatile private var reader: Thread? = null

    @Volatile var alive = false; private set
    @Volatile var lastError: String? = null; private set
    /** The device's banner after connecting, e.g. "device::ro.product.model=AFTMM;...". */
    @Volatile var banner: String = ""; private set
    /** Called once the connection drops. */
    @Volatile var onClosed: (() -> Unit)? = null

    /** Model from the banner ("AFTMM"), if the device sent it. */
    val model: String? get() = Regex("ro\\.product\\.model=([^;]*)").find(banner)?.groupValues?.get(1)?.ifBlank { null }

    private class Stream(val localId: Int) {
        @Volatile var remoteId = 0
        val opened = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val data = ByteArrayOutputStream()
        @Volatile var refused = false
        @Volatile var finished = false
    }

    /**
     * Connects and signs in. [onPrompt] runs when the device is showing its "Allow" prompt;
     * the call then waits up to [promptWaitMs] for someone to press Allow on the TV.
     */
    fun connect(
        timeoutMs: Int = 4000,
        allowPrompt: Boolean = false,
        promptWaitMs: Int = 60_000,
        onPrompt: () -> Unit = {},
    ) {
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            input = DataInputStream(socket.getInputStream().buffered())
            output = socket.getOutputStream()
            send(CNXN, VERSION, MAX_DATA, "host::\u0000".toByteArray())
            var signed = false
            var offered = false
            while (true) {
                val m = try { read() } catch (t: SocketTimeoutException) {
                    throw if (offered) AdbNotAllowedException("Nobody pressed Allow on the TV in time.")
                    else AdbStuckException("The device at $host took the connection but didn't answer.", t)
                } catch (t: java.io.EOFException) {
                    throw if (offered) t else AdbStuckException("The device at $host closed the connection before signing in.", t)
                }
                when (m.command) {
                    CNXN -> { banner = String(m.payload).trimEnd('\u0000'); break }
                    AUTH -> if (m.arg0 == AUTH_TOKEN) {
                        when {
                            !signed -> { signed = true; send(AUTH, AUTH_SIGNATURE, 0, key.sign(m.payload)) }
                            allowPrompt && !offered -> {
                                offered = true
                                send(AUTH, AUTH_RSAPUBLICKEY, 0, key.adbPublicKey(clientName))
                                socket.soTimeout = promptWaitMs
                                onPrompt()
                            }
                            else -> throw AdbNotAllowedException(
                                if (offered) "The TV said no. Choose Allow on the TV." else "This phone isn't allowed yet. It needs approving on the TV.",
                            )
                        }
                    }
                    STLS -> throw IOException("This device wants Wireless debugging pairing, which isn't supported. Use ADB debugging instead.")
                    else -> Unit
                }
            }
            socket.soTimeout = 0
            alive = true
            reader = Thread({ readLoop() }, "adb-$host").apply { isDaemon = true; start() }
        } catch (e: IOException) {
            lastError = e.message
            close()
            throw e
        }
    }

    /** Runs [command] in the device's shell and returns what it printed. */
    fun shell(command: String, timeoutMs: Long = 10_000): String = run("shell:$command", timeoutMs)

    /** Opens a service stream ("shell:...") and collects everything it sends until it closes. */
    fun run(service: String, timeoutMs: Long = 10_000): String {
        if (!alive) throw IOException(lastError ?: "Not connected")
        val s = Stream(nextId.getAndIncrement())
        streams[s.localId] = s
        try {
            send(OPEN, s.localId, 0, (service + "\u0000").toByteArray())
            if (!s.closed.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                if (!alive) throw IOException(lastError ?: "Connection lost")
                // Tell the device we're done with it; the connection itself is fine.
                if (s.remoteId != 0) runCatching { send(CLSE, s.localId, s.remoteId, ByteArray(0)) }
                throw IOException("The device took too long to answer.")
            }
            if (!s.finished) throw IOException(lastError ?: "Connection lost")
            if (s.refused) throw IOException("The device refused $service")
            return synchronized(s.data) { s.data.toString(Charsets.UTF_8) }
        } finally {
            streams.remove(s.localId)
        }
    }

    private fun readLoop() {
        try {
            while (alive) {
                val m = read()
                when (m.command) {
                    OKAY -> streams[m.arg1]?.let { s -> s.remoteId = m.arg0; s.opened.countDown() }
                    WRTE -> {
                        val s = streams[m.arg1]
                        if (s != null) synchronized(s.data) { s.data.write(m.payload) }
                        send(OKAY, m.arg1, m.arg0, ByteArray(0))
                    }
                    CLSE -> streams[m.arg1]?.let { s ->
                        if (s.remoteId == 0 && m.arg0 == 0) s.refused = true
                        s.finished = true
                        s.opened.countDown(); s.closed.countDown()
                    }
                    else -> Unit
                }
            }
        } catch (e: IOException) {
            if (alive) lastError = e.message ?: "Connection lost"
        } finally {
            val was = alive
            close()
            if (was) onClosed?.invoke()
        }
    }

    private class Message(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

    private fun read(): Message {
        val h = ByteArray(24)
        input.readFully(h)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = b.int; val a0 = b.int; val a1 = b.int; val len = b.int
        if (len < 0 || len > 1 shl 20) throw IOException("Bad ADB message")
        val p = ByteArray(len)
        input.readFully(p)
        return Message(cmd, a0, a1, p)
    }

    private fun send(command: Int, arg0: Int, arg1: Int, payload: ByteArray) {
        val b = ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(command).putInt(arg0).putInt(arg1).putInt(payload.size)
        b.putInt(payload.sumOf { it.toInt() and 0xFF }).putInt(command.inv())
        b.put(payload)
        synchronized(writeLock) {
            output.write(b.array())
            output.flush()
        }
    }

    override fun close() {
        alive = false
        runCatching { socket.close() }
        streams.values.forEach { it.opened.countDown(); it.closed.countDown() }
    }

    companion object {
        const val CNXN = 0x4e584e43
        const val AUTH = 0x48545541
        const val OPEN = 0x4e45504f
        const val OKAY = 0x59414b4f
        const val CLSE = 0x45534c43
        const val WRTE = 0x45545257
        const val STLS = 0x534c5453
        const val VERSION = 0x01000000
        const val MAX_DATA = 256 * 1024
        const val AUTH_TOKEN = 1
        const val AUTH_SIGNATURE = 2
        const val AUTH_RSAPUBLICKEY = 3

        /** Quotes [s] for the device's shell. */
        fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
    }
}
