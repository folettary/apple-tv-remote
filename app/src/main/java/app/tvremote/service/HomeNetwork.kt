package app.tvremote.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import app.tvremote.R
import app.tvremote.TvRemoteApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * The notification remote shows only while the phone is on a Wi-Fi network with one of your
 * devices on it (any room, any kind), and goes away when you leave. Arriving brings a short
 * heads-up "Remote ready" note.
 *
 * "On a network with your devices": one of them answers on its usual port over Wi-Fi, or this
 * is a network where one has answered before and your devices' addresses belong to it (so a
 * home where everything is switched off still counts).
 */
object HomeNetwork {
    private const val TAG = "HomeNetwork"
    private const val READY_CHANNEL = "remote_ready"
    private const val READY_ID = 4
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    @Volatile private var pending: Job? = null
    @Volatile private var lastReadyAt = 0L

    /** Watches Wi-Fi from now on, including while the app isn't running (it's woken for it). */
    fun watch(app: TvRemoteApp) {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        val wifi = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        runCatching {
            cm.registerNetworkCallback(wifi, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { check(app, arrived = true) }
                override fun onLost(network: Network) { check(app, arrived = false) }
                override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) { check(app, arrived = true) }
            })
        }.onFailure { Log.w(TAG, "Wi-Fi watch failed", it) }
        // Joining Wi-Fi while the app isn't running wakes it through this (same request replaces the old one).
        runCatching {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            cm.registerNetworkCallback(wifi, PendingIntent.getBroadcast(app, 7, Intent(app, HomeNetworkReceiver::class.java), flags))
        }.onFailure { Log.w(TAG, "Wi-Fi wake-up failed", it) }
    }

    /**
     * Shows or hides the notification remote for the network the phone is on now. [arrived] is
     * true when a network change caused this (it waits a moment for the connection to settle).
     */
    fun check(context: Context, arrived: Boolean = false): Job {
        val app = context.applicationContext as TvRemoteApp
        pending?.cancel()
        return scope.launch {
            // Let a new connection settle (address, routes) before looking at it.
            if (arrived) delay(1500)
            lock.withLock {
                if (!app.prefs.keepRunning) return@withLock
                val home = runCatching { atHome(app) }.getOrDefault(false)
                val running = RemoteService.running
                // Away before and home now: you just arrived, so say the remote is ready.
                val wasHome = app.prefs.wasHome
                app.prefs.wasHome = home
                Log.i(TAG, "home=$home wasHome=$wasHome running=$running")
                when {
                    home && !running -> {
                        val started = RemoteService.start(app)
                        if (!wasHome || !started) ready(app, started, houseName(app))
                    }
                    home && !wasHome -> ready(app, true, houseName(app))
                    !home && running -> RemoteService.stopNow()
                }
            }
        }.also { pending = it }
    }

    /** The Wi-Fi the phone is on now, as a fingerprint (subnet, gateway, DNS), or null off Wi-Fi. */
    fun currentFingerprint(context: Context): String? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val net = wifiNetwork(cm) ?: return null
        return fingerprint(cm.getLinkProperties(net))
    }

    private fun wifiNetwork(cm: ConnectivityManager): Network? =
        @Suppress("DEPRECATION") cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }

    private suspend fun atHome(app: TvRemoteApp): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        val net = wifiNetwork(cm) ?: return false
        val lp = cm.getLinkProperties(net)
        val targets = app.hub.probeTargets()
        if (targets.isEmpty()) return false
        val print = fingerprint(lp)
        repeat(3) { attempt ->
            if (anyAnswers(net, targets)) {
                print?.let { app.prefs.homeNetworks = (app.prefs.homeNetworks + it).toList().takeLast(10).toSet() }
                return true
            }
            if (attempt < 2) delay(2000)
        }
        // Nothing answered (everything off?): still home if it's a network a device answered on
        // before and your devices' addresses are on it.
        val sameSubnet = lp?.let { l -> targets.any { (h, _) -> inSubnet(l, h) } } == true
        return print != null && print in app.prefs.homeNetworks && sameSubnet
    }

    /** Tries each device's port over the Wi-Fi network itself (not mobile data). */
    private suspend fun anyAnswers(net: Network, targets: List<Pair<String, Int>>): Boolean = coroutineScope {
        targets.map { (h, p) ->
            async(Dispatchers.IO) {
                runCatching {
                    net.socketFactory.createSocket().use { it.connect(InetSocketAddress(InetAddress.getByName(h), p), 1200) }
                    true
                }.getOrDefault(false)
            }
        }.awaitAll().any { it }
    }

    /** The network as seen from the phone: its subnet, gateway and DNS servers. */
    private fun fingerprint(lp: LinkProperties?): String? {
        lp ?: return null
        val v4 = lp.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return null
        val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress ?: ""
        val dns = lp.dnsServers.mapNotNull { it.hostAddress }.sorted().joinToString(",")
        return "${subnet(v4.address, v4.prefixLength)}/${v4.prefixLength}|$gw|$dns"
    }

    private fun subnet(a: InetAddress, prefix: Int): String {
        val b = a.address
        val mask = if (prefix == 0) 0 else (-1 shl (32 - prefix))
        val ip = ((b[0].toInt() and 255) shl 24) or ((b[1].toInt() and 255) shl 16) or ((b[2].toInt() and 255) shl 8) or (b[3].toInt() and 255)
        val n = ip and mask
        return "${(n ushr 24) and 255}.${(n ushr 16) and 255}.${(n ushr 8) and 255}.${n and 255}"
    }

    private fun inSubnet(lp: LinkProperties, host: String): Boolean {
        val v4 = lp.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return false
        val addr = runCatching { InetAddress.getByName(host) }.getOrNull() as? Inet4Address ?: return false
        return subnet(addr, v4.prefixLength) == subnet(v4.address, v4.prefixLength)
    }

    /** With more than one house: the one you just arrived at (it also moves the remote there). */
    private suspend fun houseName(app: TvRemoteApp): String? {
        if (app.prefs.houses.size < 2) return null
        val id = runCatching { app.hub.findHouseHere() }.getOrNull() ?: return null
        app.hub.pickRoomOnOpen()
        return app.prefs.houses.firstOrNull { it.id == id }?.name
    }

    /** A short heads-up note that the remote is ready (or, if Android didn't let it start, a tap away). */
    private fun ready(app: TvRemoteApp, started: Boolean, house: String? = null) {
        val now = System.currentTimeMillis()
        if (started && now - lastReadyAt < 15 * 60_000L) return
        lastReadyAt = now
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(READY_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(READY_CHANNEL, "Remote ready", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "A short note when you're home and the remote is ready"
                    setShowBadge(false)
                },
            )
        }
        val n = NotificationCompat.Builder(app, READY_CHANNEL)
            .setSmallIcon(R.drawable.ic_tv_off)
            .setContentTitle(if (house != null) "Remote ready at $house" else "Remote ready")
            .setContentText(if (started) "Your devices are on this Wi-Fi. The remote is in your notifications." else "Your devices are on this Wi-Fi. Tap to turn on the remote.")
            .setContentIntent(RemoteService.fullRemoteIntent(app))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(10_000)
            .build()
        runCatching { nm.notify(READY_ID, n) }
    }
}

/** Woken by Android when the phone joins Wi-Fi, even if the app wasn't running. */
class HomeNetworkReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        val job = HomeNetwork.check(context, arrived = true)
        Thread {
            runCatching { runBlocking { withTimeoutOrNull(9_000) { job.join() } } }
            result.finish()
        }.start()
    }
}
