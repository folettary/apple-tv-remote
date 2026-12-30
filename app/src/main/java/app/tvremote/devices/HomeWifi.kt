package app.tvremote.devices

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import app.tvremote.core.net.HomeSockets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** The Wi-Fi itself, whatever the phone prefers for the internet (mobile data, a VPN). */
object HomeWifi {
    /** The Wi-Fi network. A VPN over Wi-Fi says it's Wi-Fi too, but its addresses aren't the house's. */
    @Suppress("DEPRECATION")
    fun network(cm: ConnectivityManager): Network? = cm.allNetworks.firstOrNull { n ->
        cm.getNetworkCapabilities(n)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true
    }

    private fun cm(context: Context) = context.getSystemService(ConnectivityManager::class.java)

    @Volatile private var kept: Pair<Long, Network?>? = null

    /** Looked up at most once a second: a scan opens hundreds of sockets. */
    private fun now(context: Context): Network? {
        val t = System.currentTimeMillis()
        kept?.let { (at, n) -> if (t - at in 0..999) return n }
        return cm(context)?.let(::network).also { kept = t to it }
    }

    /** From now on everything the app sends to an address in the house goes over the Wi-Fi. */
    fun install(context: Context) {
        val app = context.applicationContext
        HomeSockets.tie = { s -> now(app)?.bindSocket(s) }
        HomeSockets.tieUdp = { s -> now(app)?.bindSocket(s) }
    }

    /** This phone's IPv4 address on the Wi-Fi, with its network's size; null off Wi-Fi. */
    fun address(context: Context): LinkAddress? {
        val cm = cm(context) ?: return null
        return network(cm)?.let { cm.getLinkProperties(it) }?.linkAddresses?.firstOrNull { it.address is java.net.Inet4Address && !it.address.isLoopbackAddress }
    }

    /**
     * Why the device last at [ip] may be out of reach, as far as the phone can tell: [mine] is the
     * phone's own address on the Wi-Fi. Null when they're on the same network.
     */
    fun apart(what: String, ip: String, mine: String?, prefixLength: Int): String? {
        if (mine == null) return "This phone isn't on Wi-Fi. Join the same Wi-Fi as the $what."
        val a = bits(mine) ?: return null
        val b = bits(ip) ?: return null
        val mask = if (prefixLength <= 0) 0 else -1 shl (32 - prefixLength)
        if (a and mask == b and mask) return null
        return "This phone is on a different network ($mine) than the $what was ($ip). Put both on the same Wi-Fi, not a guest one."
    }

    /**
     * The phone's side of a device that can't be reached: what Wi-Fi it's on and how well, what it
     * sends other traffic over, and whether the router and [targets] answer, both over the Wi-Fi
     * and the way the phone would send it by itself. Those two differing means mobile data or a VPN.
     */
    @Suppress("DEPRECATION")
    suspend fun report(context: Context, targets: List<Pair<String, Int>>): String = withContext(Dispatchers.IO) {
        val cm = cm(context) ?: return@withContext "No network service"
        val wifi = network(cm)
        val lp = wifi?.let { cm.getLinkProperties(it) }
        val me = address(context)
        val gateway = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }?.gateway?.hostAddress
        val info = wifi?.let { cm.getNetworkCapabilities(it) }?.let { c ->
            if (Build.VERSION.SDK_INT >= 29) c.transportInfo as? WifiInfo else null
        } ?: if (wifi != null) context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo else null
        val kind = info?.let {
            listOfNotNull(
                if (Build.VERSION.SDK_INT >= 30) mapOf(4 to "Wi-Fi 4", 5 to "Wi-Fi 5", 6 to "Wi-Fi 6", 8 to "Wi-Fi 7")[it.wifiStandard] else null,
                it.frequency.takeIf { f -> f > 0 }?.let { f -> "$f MHz" }, it.rssi.takeIf { r -> r in -120..-1 }?.let { r -> "$r dBm" },
            ).joinToString(", ")
        }?.ifBlank { null }
        val by = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }?.let {
            when {
                it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "a VPN"
                it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
                else -> "something else"
            }
        } ?: "nothing"
        coroutineScope {
            val router = gateway?.let { async { knock(it, 53, wifi) } }
            val each = targets.map { (h, p) -> async { "$h:$p over Wi-Fi: ${knock(h, p, wifi)}; the phone's own way: ${knock(h, p, null)}" } }
            (listOf(
                "Phone: " + (if (wifi == null) "not on Wi-Fi" else listOfNotNull(me?.let { "${it.address.hostAddress}/${it.prefixLength}" }, kind).joinToString(", ")),
                "Other traffic goes over $by",
                "Router ${gateway ?: "unknown"}: ${router?.await() ?: "not asked"}",
            ) + each.awaitAll()).joinToString("\n")
        }
    }

    /** What happens at [ip]:[port], over [net] or, with none, however the phone sends it. A refusal is an answer too. */
    private fun knock(ip: String, port: Int, net: Network?): String = try {
        java.net.Socket().use { s -> net?.bindSocket(s); s.connect(java.net.InetSocketAddress(ip, port), 1500) }
        "answers"
    } catch (e: java.net.SocketTimeoutException) {
        "no answer"
    } catch (e: java.io.IOException) {
        val m = e.message.orEmpty()
        when {
            "REFUSED" in m.uppercase() -> "there, but refused"
            "EHOSTUNREACH" in m || "No route" in m -> "unreachable"
            else -> m.take(80).ifBlank { e.javaClass.simpleName }
        }
    }

    private fun bits(ip: String): Int? = ip.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
        .takeIf { it.size == 4 }?.fold(0) { x, n -> (x shl 8) or n }
}
