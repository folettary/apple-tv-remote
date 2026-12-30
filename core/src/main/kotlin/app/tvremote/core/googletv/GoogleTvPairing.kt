package app.tvremote.core.googletv

import app.tvremote.core.atv.PbMessage
import app.tvremote.core.atv.PbWriter
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.security.MessageDigest
import javax.net.ssl.SSLSocket

/** Messages on both Google TV ports are protobufs, each preceded by its length as a varint. */
internal object Frames {
    fun write(out: OutputStream, msg: ByteArray) {
        synchronized(out) {
            out.write(PbWriter.varintBytes(msg.size.toLong()))
            out.write(msg)
            out.flush()
        }
    }

    fun read(input: InputStream): ByteArray {
        var len = 0L
        var shift = 0
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException("The Google TV closed the connection")
            len = len or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
            if (shift > 28) throw IOException("Bad message from the Google TV")
        }
        if (len > 1_000_000) throw IOException("Bad message from the Google TV")
        val buf = ByteArray(len.toInt())
        var p = 0
        while (p < buf.size) {
            val n = input.read(buf, p, buf.size - p)
            if (n < 0) throw EOFException("The Google TV closed the connection")
            p += n
        }
        return buf
    }

    fun connect(host: String, port: Int, identity: GoogleTvIdentity, timeoutMs: Int): SSLSocket {
        val s = identity.socketFactory().createSocket() as SSLSocket
        try {
            val to = InetSocketAddress(host, port)
            app.tvremote.core.net.HomeSockets.prepare(s, to)
            s.connect(to, timeoutMs)
            s.soTimeout = timeoutMs
            s.startHandshake()
        } catch (e: Exception) {
            runCatching { s.close() }
            throw e
        }
        return s
    }
}

class GoogleTvPairingException(message: String) : IOException(message)

/**
 * Pairing on port 6467 (the "Polo" protocol): the TV shows a 6-character code, and the code
 * proves both sides hold the certificates they presented. Afterwards the TV trusts [identity].
 */
class GoogleTvPairing(
    private val host: String,
    private val identity: GoogleTvIdentity,
    private val port: Int = 6467,
) : Closeable {
    private var socket: SSLSocket? = null

    private fun outer() = PbWriter().int(1, 2).int(2, 200)
    private fun encoding() = PbWriter().int(1, 3).int(2, 6) // hexadecimal, 6 symbols

    private fun send(msg: PbWriter) = Frames.write(socket!!.outputStream, msg.toBytes())

    private fun receive(expectField: Int): PbMessage {
        val msg = PbMessage.read(Frames.read(socket!!.inputStream))
        val status = msg.int(2) ?: 200
        if (status != 200) throw GoogleTvPairingException(
            when (status) {
                402 -> "That code didn't match. Check the code on the TV and try again."
                401 -> "The TV didn't accept the pairing settings."
                else -> "The TV stopped the pairing (status $status)."
            },
        )
        if (!msg.has(expectField)) throw GoogleTvPairingException("The TV answered something unexpected while pairing.")
        return msg
    }

    /** Connects and asks the TV to show its code. Returns when the code is on screen. */
    fun start(clientName: String) {
        socket = Frames.connect(host, port, identity, 10_000)
        send(outer().msg(10, PbWriter().str(1, "atvremote").str(2, clientName)))
        receive(11)
        send(outer().msg(20, PbWriter().msg(1, encoding()).int(3, 1)))
        receive(20)
        send(outer().msg(30, PbWriter().msg(1, encoding()).int(2, 1)))
        receive(31)
        // Typing the code can take a while; the TV holds the session open meanwhile.
        socket!!.soTimeout = 0
    }

    /** Sends the code from the TV's screen. Throws [GoogleTvPairingException] when it's wrong. */
    fun finish(code: String) {
        val s = socket ?: throw IOException("Pairing hasn't started")
        val c = code.trim().uppercase()
        if (!c.matches(Regex("[0-9A-F]{6}"))) throw GoogleTvPairingException("The code is 6 characters, using 0-9 and A-F.")
        val hash = secret(identity, s.session.peerCertificates[0], c)
        if (hash[0] != c.substring(0, 2).toInt(16).toByte()) {
            throw GoogleTvPairingException("That code doesn't match what the TV is showing. Check it and try again.")
        }
        s.soTimeout = 10_000
        send(outer().msg(40, PbWriter().bytes(1, hash)))
        receive(41)
    }

    override fun close() { runCatching { socket?.close() }; socket = null }

    companion object {
        /** SHA-256 over both public keys and the last 4 hex digits of the code; its first byte is the code's first 2. */
        internal fun secret(identity: GoogleTvIdentity, server: java.security.cert.Certificate, code: String): ByteArray {
            val (cm, ce) = GoogleTvIdentity.rsaParts(identity.certificate)
            val (sm, se) = GoogleTvIdentity.rsaParts(server)
            val tail = code.substring(2).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            return MessageDigest.getInstance("SHA-256").run {
                update(cm); update(ce); update(sm); update(se); update(tail); digest()
            }
        }
    }
}
