package app.tvremote.devices

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import app.tvremote.core.net.ScanRange
import app.tvremote.core.net.Ssdp
import app.tvremote.core.net.LanHttp
import app.tvremote.core.samsung.SamsungTvInfoApi
import app.tvremote.core.sonos.SonosClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request

data class FoundAppleTv(val serviceName: String, val name: String, val host: String, val port: Int)
data class FoundTv(val ip: String, val name: String, val model: String, val mac: String?)
data class FoundSonos(val ip: String, val room: String, val model: String)
/** A Google TV (or Android TV) found by its remote service; [serviceName] is the TV's own name. */
data class FoundGoogleTv(val serviceName: String, val host: String, val port: Int)

/**
 * A Fire TV (or anything answering ADB on port 5555). [name] is its own name when it announced
 * one ("Dad's Fire TV Stick"), else null.
 */
data class FoundFireTv(val host: String, val name: String?)

/** Finds devices on the home network. */
class Discovery(private val context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val resolveLock = Mutex() // older Android versions allow one resolve at a time

    /** Apple TVs advertise the Companion service over Bonjour. */
    suspend fun appleTvs(timeoutMs: Long = 4000): List<FoundAppleTv> = withMulticast {
        val found = mutableListOf<NsdServiceInfo>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) { synchronized(found) { found.add(info) } }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        }
        nsd.discoverServices("_companion-link._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
        try { delay(timeoutMs) } finally { runCatching { nsd.stopServiceDiscovery(listener) } }
        val services = synchronized(found) { found.distinctBy { it.serviceName } }
        services.mapNotNull { resolve(it) }
            .filter { isAppleTv(it) }
            .map { FoundAppleTv(it.serviceName, it.serviceName, it.host.hostAddress ?: "", it.port) }
            .filter { it.host.isNotEmpty() }
    }

    /** Google TVs advertise the Android TV Remote service (v2) over mDNS. */
    suspend fun googleTvs(timeoutMs: Long = 4000): List<FoundGoogleTv> = withMulticast {
        val found = mutableListOf<NsdServiceInfo>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) { synchronized(found) { found.add(info) } }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        }
        nsd.discoverServices("_androidtvremote2._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
        try { delay(timeoutMs) } finally { runCatching { nsd.stopServiceDiscovery(listener) } }
        val services = synchronized(found) { found.distinctBy { it.serviceName } }
        services.mapNotNull { resolve(it) }
            .map { FoundGoogleTv(it.serviceName, it.host?.hostAddress ?: "", it.port) }
            .filter { it.host.isNotEmpty() }
    }

    /**
     * Fire TVs: the ones that announce themselves (Amazon's "wplay" service, with the TV's
     * name), plus anything on this Wi-Fi with ADB debugging's port open. Merged by address.
     */
    suspend fun fireTvs(timeoutMs: Long = 4000): List<FoundFireTv> = coroutineScope {
        val announced = async { runCatching { amazonDevices(timeoutMs) }.getOrDefault(emptyMap()) }
        val open = async { runCatching { scanPort(5555) }.getOrDefault(emptyList()) }
        val names = announced.await()
        val hosts = open.await()
        // A Fire TV with ADB debugging off doesn't have the port open: it's not ready yet.
        hosts.map { FoundFireTv(it, names[it]) }.sortedWith(compareBy({ it.name == null }, { it.host }))
    }

    /** Address to name, for Amazon devices announcing themselves over mDNS. */
    private suspend fun amazonDevices(timeoutMs: Long): Map<String, String> = withMulticast {
        val found = mutableListOf<NsdServiceInfo>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) { synchronized(found) { found.add(info) } }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        }
        nsd.discoverServices("_amzn-wplay._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
        try { delay(timeoutMs) } finally { runCatching { nsd.stopServiceDiscovery(listener) } }
        val services = synchronized(found) { found.distinctBy { it.serviceName } }
        services.mapNotNull { resolve(it) }.mapNotNull { info ->
            val host = info.host?.hostAddress ?: return@mapNotNull null
            val name = info.attributes["n"]?.let { String(it) }?.takeIf { it.isNotBlank() } ?: info.serviceName
            host to name
        }.toMap()
    }

    /** Addresses on this Wi-Fi with [port] open. Quick: many addresses at once, short timeouts. */
    suspend fun scanPort(port: Int, timeoutMs: Int = 600): List<String> {
        val mine = myIpv4() ?: return emptyList()
        val hosts = ScanRange.hosts(mine.address.hostAddress ?: return emptyList(), mine.prefixLength)
        // A mesh router's wider network has four times the addresses: more at once keeps it to a few seconds.
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        val io = Dispatchers.IO.limitedParallelism(if (hosts.size > 254) 128 else 64)
        return coroutineScope {
            hosts.map { ip ->
                async(io) {
                    ip.takeIf { runCatching { java.net.Socket().use { s -> s.connect(java.net.InetSocketAddress(ip, port), timeoutMs) }; true }.getOrDefault(false) }
                }
            }.awaitAll().filterNotNull()
        }
    }

    /** This phone's IPv4 address on Wi-Fi, with its network's size. */
    private fun myIpv4(): android.net.LinkAddress? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val nets = cm.allNetworks.filter { n ->
            cm.getNetworkCapabilities(n)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
        }.ifEmpty { listOfNotNull(cm.activeNetwork) }
        return nets.asSequence().mapNotNull { cm.getLinkProperties(it) }.flatMap { it.linkAddresses.asSequence() }
            .firstOrNull { it.address is java.net.Inet4Address && !it.address.isLoopbackAddress }
    }

    /** Companion is also advertised by Macs, iPads and HomePods; keep Apple TVs (and unknowns). */
    private fun isAppleTv(info: NsdServiceInfo): Boolean {
        val model = info.attributes["rpMd"]?.let { String(it) } ?: return true
        return model.startsWith("AppleTV", ignoreCase = true)
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(info: NsdServiceInfo): NsdServiceInfo? = resolveLock.withLock {
        val result = CompletableDeferred<NsdServiceInfo?>()
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { result.complete(null) }
            override fun onServiceResolved(serviceInfo: NsdServiceInfo) { result.complete(serviceInfo) }
        })
        withTimeoutOrNull(3000) { result.await() }
    }

    suspend fun samsungTvs(): List<FoundTv> = withMulticast {
        coroutineScope {
            Ssdp.search(Ssdp.SAMSUNG_TV).map { dev ->
                async {
                    val info = SamsungTvInfoApi.fetch(dev.ip)
                    FoundTv(dev.ip, info?.name ?: "Samsung TV", info?.model ?: "", info?.wifiMac)
                }
            }.awaitAll()
        }
    }

    suspend fun sonos(): List<FoundSonos> = withMulticast {
        coroutineScope {
            Ssdp.search(Ssdp.SONOS).map { dev ->
                async {
                    val xml = withContext(Dispatchers.IO) {
                        runCatching {
                            LanHttp.client.newCall(Request.Builder().url("http://${dev.ip}:1400/xml/device_description.xml").build())
                                .execute().use { it.body?.string() }
                        }.getOrNull()
                    }.orEmpty()
                    fun tag(t: String) = Regex("<$t>([^<]*)</$t>").find(xml)?.groupValues?.get(1)
                    FoundSonos(dev.ip, tag("roomName") ?: SonosClient(dev.ip).roomName() ?: dev.ip, tag("modelName") ?: "Sonos")
                }
            }.awaitAll().sortedByDescending { it.model.contains(Regex("Arc|Beam|Ray|Playbar|Playbase", RegexOption.IGNORE_CASE)) }
        }
    }

    /**
     * LG webOS TVs answer SSDP for their second-screen service; their UPnP description gives the
     * name set on the TV and the model. Only TVs that are on (or in Quick Start+) answer.
     */
    suspend fun lgTvs(timeoutMs: Int = 2500): List<FoundLg> = withMulticast {
        coroutineScope {
            Ssdp.search(app.tvremote.core.lg.LgClient.SSDP_TARGET, timeoutMs).map { dev ->
                async {
                    val xml = dev.location?.let { loc ->
                        withContext(Dispatchers.IO) {
                            runCatching { LanHttp.client.newCall(Request.Builder().url(loc).build()).execute().use { it.body?.string() } }.getOrNull()
                        }
                    }.orEmpty()
                    fun tag(t: String) = Regex("<$t>([^<]*)</$t>").find(xml)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                    FoundLg(dev.ip, tag("friendlyName"), tag("modelName") ?: tag("modelNumber"))
                }
            }.awaitAll()
        }
    }

    /** For tests: the addresses the Roku search finds, instead of searching. */
    @Volatile internal var pretendRokus: List<String>? = null

    /** Roku players and TVs answer SSDP for "roku:ecp". */
    suspend fun rokus(timeoutMs: Int = 2500): List<FoundRoku> = pretendRokus?.map { FoundRoku(it, app.tvremote.core.roku.RokuClient(it).deviceInfo()) } ?: withMulticast {
        coroutineScope {
            Ssdp.search("roku:ecp", timeoutMs).map { dev ->
                async { runCatching { FoundRoku(dev.ip, app.tvremote.core.roku.RokuClient(dev.ip).deviceInfo()) }.getOrNull() }
            }.awaitAll().filterNotNull()
        }
    }

    /** Rokus found by asking every address on this Wi-Fi, for routers that don't pass the search above on. */
    suspend fun rokusByAddress(): List<FoundRoku> = coroutineScope {
        scanPort(8060).map { ip -> async { runCatching { FoundRoku(ip, app.tvremote.core.roku.RokuClient(ip).deviceInfo()) }.getOrNull() } }.awaitAll().filterNotNull()
    }

    private suspend fun <T> withMulticast(block: suspend () -> T): T {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("tvremote-discovery").apply { setReferenceCounted(false); acquire() }
        try {
            return block()
        } finally {
            runCatching { lock.release() }
        }
    }
}
