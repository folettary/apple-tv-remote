package app.tvremote.core.net

import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/**
 * Sockets for devices in the house. A phone can stay on the Wi-Fi yet send everything over mobile
 * data (weak Wi-Fi, or one without internet): then nothing in the house can be reached. So a
 * socket to a home address is tied to the Wi-Fi first. Anything on the internet goes as the phone
 * likes. The app sets how; on its own (tests) these are plain sockets.
 */
object HomeSockets {
    @Volatile var tie: ((Socket) -> Unit)? = null
    @Volatile var tieUdp: ((DatagramSocket) -> Unit)? = null

    fun isHome(a: InetAddress): Boolean =
        !a.isLoopbackAddress && (a.isSiteLocalAddress || a.isLinkLocalAddress || (a is Inet6Address && (a.address[0].toInt() and 0xFE) == 0xFC))

    /** Ties [s], not connected yet, to the Wi-Fi if [to] is in the house. If the phone won't, it goes the usual way. */
    fun prepare(s: Socket, to: SocketAddress?) {
        val a = (to as? InetSocketAddress)?.address ?: return
        if (isHome(a)) runCatching { tie?.invoke(s) }
    }

    fun prepare(s: DatagramSocket) { runCatching { tieUdp?.invoke(s) } }

    fun socket(): Socket = object : Socket() {
        override fun connect(endpoint: SocketAddress?, timeout: Int) { prepare(this, endpoint); super.connect(endpoint, timeout) }
    }

    /** For OkHttp, which makes a socket first and connects it after. */
    val factory: SocketFactory = object : SocketFactory() {
        override fun createSocket(): Socket = socket()
        override fun createSocket(host: String, port: Int): Socket = socket().apply { connect(InetSocketAddress(host, port), 0) }
        override fun createSocket(host: InetAddress, port: Int): Socket = socket().apply { connect(InetSocketAddress(host, port), 0) }
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket =
            socket().apply { bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(host, port), 0) }
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket =
            socket().apply { bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(host, port), 0) }
    }
}
