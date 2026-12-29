package app.tvremote.core.samsung

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

object WakeOnLan {
    fun magicPacket(mac: String): ByteArray {
        val bytes = mac.split(':', '-').map { it.toInt(16).toByte() }
        require(bytes.size == 6) { "Invalid MAC address: $mac" }
        return ByteArray(6) { 0xFF.toByte() } + List(16) { bytes }.flatten().toByteArray()
    }

    /**
     * Sends the magic packet a few times to the broadcast address and straight to the TV's
     * last known IP (some routers drop broadcasts on Wi-Fi).
     */
    suspend fun send(mac: String, tvIp: String?, broadcast: String = "255.255.255.255") = withContext(Dispatchers.IO) {
        val packet = magicPacket(mac)
        DatagramSocket().use { socket ->
            app.tvremote.core.net.HomeSockets.prepare(socket)
            socket.broadcast = true
            val targets = listOfNotNull(broadcast, tvIp).map(InetAddress::getByName)
            repeat(3) {
                for (target in targets) for (port in intArrayOf(9, 7)) {
                    runCatching { socket.send(DatagramPacket(packet, packet.size, target, port)) }
                }
                delay(100)
            }
        }
    }
}
