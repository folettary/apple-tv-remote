package app.tvremote.core.net

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What's sent to the house goes over the Wi-Fi, even when the phone prefers mobile data. */
class HomeSocketsTest {
    private val tied = mutableListOf<Socket>()
    @AfterTest fun reset() { HomeSockets.tie = null }

    @Test fun onlyHomeAddressesAreTied() {
        HomeSockets.tie = { tied += it }
        HomeSockets.prepare(Socket(), InetSocketAddress("192.168.86.42", 8060))
        HomeSockets.prepare(Socket(), InetSocketAddress("10.0.0.5", 5555))
        assertEquals(2, tied.size)
        HomeSockets.prepare(Socket(), InetSocketAddress(InetAddress.getByName("8.8.8.8"), 443))
        HomeSockets.prepare(Socket(), InetSocketAddress(InetAddress.getByName("127.0.0.1"), 80))
        assertEquals(2, tied.size, "The internet goes as the phone likes")
        assertTrue(HomeSockets.isHome(InetAddress.getByName("fd12::1")))
        assertFalse(HomeSockets.isHome(InetAddress.getByName("2606:4700::1")))
    }

    /** OkHttp's requests really pass through here, before they connect. */
    @Test fun requestsToADeviceAreTiedBeforeTheyConnect() {
        var connected: Boolean? = null
        HomeSockets.tie = { connected = it.isConnected; throw java.io.IOException("stop here") }
        val http = LanHttp.client.newBuilder().connectTimeout(200, java.util.concurrent.TimeUnit.MILLISECONDS).build()
        runCatching { http.newCall(okhttp3.Request.Builder().url("http://10.255.255.1:8060/").build()).execute().close() }
        assertEquals(false, connected)
    }

    @Test fun aPhoneThatWontTieItStillConnects() {
        HomeSockets.tie = { throw java.io.IOException("EPERM") }
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { s ->
            HomeSockets.socket().use { it.connect(InetSocketAddress(s.inetAddress, s.localPort), 1000); assertTrue(it.isConnected) }
        }
        HomeSockets.prepare(Socket(), InetSocketAddress("192.168.1.2", 1)) // doesn't throw
    }
}
