package app.tvremote

import app.tvremote.core.googletv.GoogleTvIdentity
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/**
 * A Google TV on its own loopback address and the real port: it says it's on, which app is in front
 * and its volume, and its volume keys work. [fixed]: a streaming stick, whose level never moves.
 */
class FakeGoogleTv(val ip: String, @Volatile var level: Int, private val app: String, private val fixed: Boolean = false, private val step: Int = 1) : AutoCloseable {
    val keys = CopyOnWriteArrayList<Int>()
    /** Its screen; the power key (26) toggles it. */
    @Volatile var on = true
    /** Changes its screen without telling the phones that are connected (a lost update). */
    @Volatile var silent = false
    @Volatile var muted = false
    /** What went wrong on its side, for a failing test to say. */
    @Volatile var trouble: String? = null
    /** The loudest it has been. */
    @Volatile var loudest = level
    private val server = tls().serverSocketFactory.createServerSocket(6466, 5, InetAddress.getByName(ip))
    private fun tls(): javax.net.ssl.SSLContext {
        val me = GoogleTvIdentity.generate("tv")
        val keys = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply { load(null); setKeyEntry("tv", java.security.KeyFactory.getInstance("RSA").generatePrivate(java.security.spec.PKCS8EncodedKeySpec(me.keyPkcs8)), CharArray(0), arrayOf(me.certificate)) }
        val kmf = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, CharArray(0)) }
        return javax.net.ssl.SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
    }
    private val open = CopyOnWriteArrayList<SSLSocket>()

    private fun varint(n: Int): ByteArray { val o = ByteArrayOutputStream(); var v = n; while (v > 127) { o.write(v and 127 or 128); v = v ushr 7 }; o.write(v); return o.toByteArray() }
    private fun num(f: Int, v: Int) = varint(f shl 3) + varint(v)
    private fun bytes(f: Int, b: ByteArray) = varint(f shl 3 or 2) + varint(b.size) + b
    private fun InputStream.varint(): Int { var v = 0; var s = 0; while (true) { val b = read(); if (b < 0) throw java.io.EOFException(); v = v or (b and 127 shl s); s += 7; if (b < 128) return v } }
    private fun SSLSocket.say(m: ByteArray) = synchronized(this) { outputStream.write(varint(m.size) + m); outputStream.flush() }
    private fun volume() = bytes(50, num(6, 100) + num(7, level) + num(8, if (muted) 1 else 0))

    private fun key(code: Int) {
        keys += code
        if (code == 26) { on = !on; if (!silent) open.forEach { s -> runCatching { s.say(bytes(40, num(1, if (on) 1 else 0))) } } }
        if (fixed) return
        Thread.sleep(30)
        when (code) { 24 -> { level = (level + step).coerceAtMost(100); muted = false }; 25 -> level = (level - step).coerceAtLeast(0); 164 -> muted = !muted; else -> return }
        loudest = maxOf(loudest, level)
        open.forEach { s -> runCatching { s.say(volume()) } }
    }

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() as SSLSocket }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        s.say(bytes(1, num(1, 0x3FF)))
                        while (true) {
                            val m = s.inputStream.readNBytes(s.inputStream.varint())
                            when {
                                m[0].toInt() == 0x0A -> s.say(bytes(2, num(1, 0x3FF)))
                                m[0].toInt() == 0x12 -> { open += s; s.say(volume()); s.say(bytes(20, bytes(1, bytes(12, app.toByteArray())))); s.say(bytes(40, num(1, if (on) 1 else 0))) }
                                m[0].toInt() == 0x52 -> m.inputStream().apply { skip(2); varint() }.let { key(it.varint()) }
                            }
                        }
                    }.onFailure { trouble = it.toString() }
                    open -= s
                }
            }
        }
    }

    override fun close() { server.close(); open.forEach { runCatching { it.close() } } }
}
