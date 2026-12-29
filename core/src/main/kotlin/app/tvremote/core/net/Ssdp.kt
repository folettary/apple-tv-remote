package app.tvremote.core.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException

/** One SSDP answer from a device on the network. */
data class SsdpDevice(val ip: String, val searchTarget: String, val location: String?, val server: String?)

/**
 * SSDP (UPnP) discovery. On Android, hold a WifiManager.MulticastLock while this runs or
 * replies may be filtered.
 */
object Ssdp {
    const val SONOS = "urn:schemas-upnp-org:device:ZonePlayer:1"
    const val SAMSUNG_TV = "urn:samsung.com:device:RemoteControlReceiver:1"

    suspend fun search(target: String, timeoutMs: Int = 2500): List<SsdpDevice> = withContext(Dispatchers.IO) {
        val msg = (
            "M-SEARCH * HTTP/1.1\r\n" +
                "HOST: 239.255.255.250:1900\r\n" +
                "MAN: \"ssdp:discover\"\r\n" +
                "MX: 1\r\n" +
                "ST: $target\r\n\r\n"
            ).toByteArray()
        val found = LinkedHashMap<String, SsdpDevice>()
        MulticastSocket().use { socket ->
            HomeSockets.prepare(socket)
            socket.soTimeout = 300
            val group = InetAddress.getByName("239.255.255.250")
            val deadline = System.currentTimeMillis() + timeoutMs
            var sends = 0
            val buf = ByteArray(2048)
            while (System.currentTimeMillis() < deadline) {
                if (sends < 3 && (System.currentTimeMillis() - (deadline - timeoutMs)) >= sends * 600L) {
                    socket.send(DatagramPacket(msg, msg.size, group, 1900))
                    sends++
                }
                try {
                    val p = DatagramPacket(buf, buf.size)
                    socket.receive(p)
                    val text = String(p.data, 0, p.length)
                    val headers = text.split("\r\n").mapNotNull { line ->
                        val i = line.indexOf(':')
                        if (i <= 0) null else line.substring(0, i).trim().uppercase() to line.substring(i + 1).trim()
                    }.toMap()
                    val st = headers["ST"] ?: continue
                    if (!st.equals(target, ignoreCase = true)) continue
                    val ip = p.address.hostAddress ?: continue
                    found.putIfAbsent(ip, SsdpDevice(ip, st, headers["LOCATION"], headers["SERVER"]))
                } catch (_: SocketTimeoutException) {
                }
            }
        }
        found.values.toList()
    }
}
