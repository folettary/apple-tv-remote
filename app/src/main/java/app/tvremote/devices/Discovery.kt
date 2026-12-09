package app.tvremote.devices

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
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

    /** Roku players and TVs answer SSDP for "roku:ecp". */
    suspend fun rokus(timeoutMs: Int = 2500): List<FoundRoku> = withMulticast {
        coroutineScope {
            Ssdp.search("roku:ecp", timeoutMs).map { dev ->
                async { runCatching { FoundRoku(dev.ip, app.tvremote.core.roku.RokuClient(dev.ip).deviceInfo()) }.getOrNull() }
            }.awaitAll().filterNotNull()
        }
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
