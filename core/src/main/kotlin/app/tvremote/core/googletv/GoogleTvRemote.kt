package app.tvremote.core.googletv

import app.tvremote.core.atv.PbMessage
import app.tvremote.core.atv.PbWriter
import java.io.Closeable
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket

/** Android key codes the Google TV remote protocol takes (Android's KeyEvent numbers). */
object GtvKey {
    const val HOME = 3
    const val BACK = 4
    const val DPAD_UP = 19
    const val DPAD_DOWN = 20
    const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22
    const val DPAD_CENTER = 23
    const val VOLUME_UP = 24
    const val VOLUME_DOWN = 25
    const val POWER = 26
    const val DEL = 67
    const val ENTER = 66
    const val MENU = 82
    const val SEARCH = 84
    const val MEDIA_PLAY_PAUSE = 85
    const val MEDIA_NEXT = 87
    const val MEDIA_PREVIOUS = 88
    const val MEDIA_REWIND = 89
    const val MEDIA_FAST_FORWARD = 90
    const val VOLUME_MUTE = 164
    const val INFO = 165
    const val CHANNEL_UP = 166
    const val CHANNEL_DOWN = 167
    const val GUIDE = 172
    const val SETTINGS = 176
    const val TV_INPUT = 178
    const val SLEEP = 223
    const val WAKEUP = 224
    const val TV_INPUT_HDMI_1 = 243
    const val MEDIA_SKIP_FORWARD = 272
    const val MEDIA_SKIP_BACKWARD = 273

    const val SHORT = 3
    const val START_LONG = 1
    const val END_LONG = 2
}

/** Thrown when the TV refuses the connection because it doesn't know this phone (pair again). */
class GoogleTvNotPairedException(message: String) : IOException(message)

/**
 * The remote connection on port 6466 (Android TV Remote protocol v2). The TV starts by sending
 * its configuration, then pings every few seconds; it reports whether the screen is on, the app
 * in front, and the volume. One reader thread answers the TV and keeps the state.
 */
class GoogleTvRemote(
    private val host: String,
    private val identity: GoogleTvIdentity,
    private val port: Int = 6466,
) : Closeable {
    @Volatile private var socket: SSLSocket? = null
    private val started = CountDownLatch(1)

    @Volatile var isOn: Boolean? = null; private set
    @Volatile var currentApp: String? = null; private set
    @Volatile var volumeLevel: Int? = null; private set
    @Volatile var volumeMax: Int? = null; private set
    @Volatile var muted: Boolean? = null; private set
    @Volatile var model: String? = null; private set
    @Volatile var vendor: String? = null; private set
    /** When the TV last said a text box has focus (it shows the "type on your phone" keyboard). */
    @Volatile var textFieldAt: Long = 0L; private set
    @Volatile var lastError: String? = null; private set
    @Volatile var closed = false; private set

    @Volatile private var imeCounter = 0
    @Volatile private var fieldCounter = 0
    @Volatile private var haveImeCounter = false
    @Volatile private var haveFieldCounter = false

    /** Called (on the reader thread) whenever the TV reports something new, and once when the connection ends. */
    @Volatile var onChange: (() -> Unit)? = null

    val alive: Boolean get() = !closed && socket?.isClosed == false

    /** Connects and waits until the TV says it's ready for commands. */
    fun connect(timeoutMs: Long = 8000) {
        val s = try {
            Frames.connect(host, port, identity, timeoutMs.toInt())
        } catch (e: javax.net.ssl.SSLException) {
            // The TV drops the handshake for a certificate it hasn't paired with.
            throw GoogleTvNotPairedException("The Google TV doesn't know this phone yet. Pair it again in Settings.")
        }
        // The TV pings every 5 seconds; nothing for 20 means the connection is gone.
        s.soTimeout = 20_000
        socket = s
        Thread({ readLoop(s) }, "googletv-reader").apply { isDaemon = true }.start()
        if (!started.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            close()
            throw IOException(lastError ?: "The Google TV didn't answer.")
        }
    }

    private fun readLoop(s: SSLSocket) {
        try {
            while (!closed) handle(PbMessage.read(Frames.read(s.inputStream)))
        } catch (e: SocketTimeoutException) {
            lastError = "The Google TV stopped answering."
        } catch (e: Exception) {
            if (!closed) lastError = e.message ?: e::class.simpleName
        } finally {
            closed = true
            runCatching { s.close() }
            onChange?.invoke()
        }
    }

    private fun send(msg: PbWriter) {
        val s = socket ?: throw IOException("Not connected to the Google TV")
        if (closed) throw IOException(lastError ?: "The connection to the Google TV closed")
        try {
            Frames.write(s.outputStream, msg.toBytes())
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    private fun handle(m: PbMessage) {
        var changed = false
        when {
            m.has(1) -> m.msg(1)?.let { cfg ->
                // The TV's configuration: answer with the features we use.
                val supported = cfg.int(1) ?: FEATURES
                cfg.msg(2)?.let { d -> model = d.str(1); vendor = d.str(2) }
                send(PbWriter().msg(1, PbWriter().int(1, (FEATURES and supported).toLong()).msg(2,
                    PbWriter().int(3, 1).str(4, "1").str(5, "atvremote").str(6, "1.0.0"))))
            }
            m.has(2) -> send(PbWriter().msg(2, PbWriter().int(1, FEATURES.toLong())))
            m.has(8) -> { val v = m.msg(8)?.long(1) ?: 0L; send(PbWriter().msg(9, PbWriter().int(1, v))) }
            m.has(3) -> lastError = "The Google TV reported an error."
            m.has(20) -> m.msg(20)?.let { inj ->
                val app = inj.msg(1)
                app?.str(12)?.takeIf { it.isNotBlank() }?.let { currentApp = it; changed = true }
                app?.int(1)?.let { imeCounter = it; haveImeCounter = it != 0 }
                inj.msg(2)?.int(1)?.let { fieldCounter = it; haveFieldCounter = it != 0 }
                if (inj.has(2)) textFieldAt = System.currentTimeMillis()
            }
            m.has(22) -> m.msg(22)?.msg(2)?.let { st ->
                fieldCounter = st.int(1) ?: fieldCounter; haveFieldCounter = true
                textFieldAt = System.currentTimeMillis()
            }
            m.has(21) -> m.msg(21)?.let { b ->
                if (!haveImeCounter) imeCounter = b.int(1) ?: imeCounter
                if (!haveFieldCounter) fieldCounter = b.int(2) ?: fieldCounter
            }
            m.has(50) -> m.msg(50)?.let { v ->
                volumeMax = v.int(6); volumeLevel = v.int(7) ?: 0; muted = v.bool(8) ?: false; changed = true
            }
            m.has(40) -> {
                // proto3 leaves "false" out, so an empty start message means the screen is off.
                isOn = m.msg(40)?.bool(1) ?: false
                started.countDown()
                changed = true
            }
        }
        if (changed) onChange?.invoke()
    }

    fun key(code: Int, direction: Int = GtvKey.SHORT) =
        send(PbWriter().msg(10, PbWriter().int(1, code.toLong()).int(2, direction.toLong())))

    /** Opens a link on the TV: an app's https link, or a title's page in it. */
    fun openLink(url: String) = send(PbWriter().msg(90, PbWriter().str(1, url)))

    /** Types [text] into the text box that has focus on the TV. */
    fun type(text: String) {
        require(text.isNotEmpty())
        val obj = PbWriter().int(1, text.length.toLong()).int(2, text.length.toLong()).str(3, text)
        val edit = PbWriter().int(1, 1).msg(2, obj)
        send(PbWriter().msg(21, PbWriter().int(1, imeCounter.toLong()).int(2, fieldCounter.toLong()).msg(3, edit)))
    }

    override fun close() {
        closed = true
        runCatching { socket?.close() }
    }

    companion object {
        // PING | KEY | IME | POWER | VOLUME | APP_LINK
        const val FEATURES = 1 or 2 or 4 or 32 or 64 or 512
    }
}
