package app.tvremote.devices

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import app.tvremote.core.atv.AtvButton
import app.tvremote.core.atv.AtvMediaCommand
import app.tvremote.core.search.SearchHit
import app.tvremote.core.search.Services
import app.tvremote.core.search.StreamingSearch
import app.tvremote.core.search.StreamingService
import app.tvremote.core.search.WatchOption
import app.tvremote.data.Prefs
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * The single owner of every device connection. Lives as long as the app process, so
 * leaving the app and coming back never loses the link; the foreground service keeps the
 * process alive while the notification remote is showing.
 */
class DeviceHub(context: Context, val prefs: Prefs) {
    private val app = context.applicationContext

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Short user-facing error messages. */
    val messages: SharedFlow<String> = _messages

    private val errors = CoroutineExceptionHandler { _, e -> report(e) }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + errors)

    val discovery = Discovery(app)
    val appleTv = AppleTvLink(prefs, discovery, scope)
    val tv = SamsungLink(prefs, scope)
    val sonos = SonosLink(prefs, discovery, scope)
    val library = Library(app, this)

    init {
        watchNetwork()
    }

    fun report(e: Throwable) {
        val msg = when (e) {
            is IOException -> e.message ?: "Couldn't reach the device"
            else -> "Something went wrong: ${e.message ?: e::class.simpleName}"
        }
        _messages.tryEmit(msg)
    }

    /** Fire-and-forget helper for button handlers; errors become a short message. */
    fun act(block: suspend DeviceHub.() -> Unit) {
        scope.launch { block() }
    }

    /** Called when the app or notification becomes visible. */
    fun wake() {
        appleTv.nudge()
        tv.warmUp()
        scope.launch { sonos.refresh() }
        scope.launch { runCatching { tv.refreshPower() } }
    }

    private fun watchNetwork() {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    delay(500) // let routes settle
                    wake()
                }
            }

            override fun onLost(network: Network) {
                tv.disconnect()
                appleTv.networkLost()
            }
        })
    }

    // -------------------------------------------------------------- remote

    fun press(button: AtvButton) = act { appleTv.withClient { it.press(button) } }
    fun longPress(button: AtvButton) = act { appleTv.withClient { it.longPress(button) } }
    fun playPause() = act { appleTv.withClient { it.press(AtvButton.PLAY_PAUSE) } }
    fun skip(seconds: Int) = act {
        appleTv.withClient { if (seconds > 0) it.media(AtvMediaCommand.NEXT) else it.media(AtvMediaCommand.PREVIOUS) }
    }
    fun swipe(dx: Int, dy: Int) = act { appleTv.withClient { it.swipe(500, 500, 500 + dx, 500 + dy, 150) } }

    /**
     * Volume goes straight to the Sonos when it's set up (works on any TV input, even with the
     * Apple TV asleep). Otherwise it goes through the Apple TV, the same way the Siri remote and
     * the iPhone remote do: the Apple TV passes it on over HDMI to the TV and the soundbar.
     */
    /** Last volume change made from the app: when and which way. Drives the on-screen indicator. */
    val volumePulse = kotlinx.coroutines.flow.MutableStateFlow(0L to 0)

    fun volume(steps: Int) = volumePulse.run { value = System.currentTimeMillis() to steps }.let { volumeNow(steps) }

    private fun volumeNow(steps: Int) = act {
        if (prefs.sonosIp != null) sonos.change(steps)
        else appleTv.withClient { atv -> repeat(kotlin.math.abs(steps)) { atv.press(if (steps > 0) AtvButton.VOLUME_UP else AtvButton.VOLUME_DOWN) } }
    }

    fun toggleMute() = act {
        if (prefs.sonosIp != null) sonos.toggleMute() else tv.key("KEY_MUTE")
    }

    // --------------------------------------------------------------- power

    /** Apple TV on and the TV on, switched to the Apple TV's input. */
    fun allOn() = act {
        coroutineScope {
            val atv = async { runCatching { appleTv.withClient { it.wake() } } }
            val tvOn = async { runCatching { tv.powerOn() } }
            atv.await()
            tvOn.await().getOrThrow()
            if (tv.waitUntilAwake()) {
                delay(1500) // the TV ignores input changes for a moment after waking
                tv.setInput(prefs.appleTvInput)
            }
            atv.await().getOrThrow()
        }
        scope.launch { sonos.refresh() }
    }

    fun allOff() = act {
        val atv = runCatching { appleTv.withClient { it.sleep() } }
        tv.powerOff()
        atv.getOrThrow()
    }

    /** Turns the TV on (if needed) and goes to [input]. Wakes the Apple TV too if that's its input. */
    fun tvOnTo(input: String) = act {
        val wasOn = tv.refreshPower() == true
        if (input == prefs.appleTvInput) scope.launch { runCatching { appleTv.withClient { it.wake() } } }
        if (!wasOn) {
            tv.powerOn()
            if (!tv.waitUntilAwake()) throw IOException("The TV didn't turn on. Check that it's on the network.")
            delay(1500)
        }
        tv.setInput(input)
    }

    fun tvInput(input: String) = act { tv.setInput(input) }
    fun tvKey(key: String) = act { tv.key(key) }
    fun tvPower(on: Boolean) = act { if (on) tv.powerOn() else tv.powerOff() }
    fun appleTvPower(on: Boolean) = act { appleTv.withClient { if (on) it.wake() else it.sleep() } }

    // ---------------------------------------------------------- watching

    suspend fun installedApps(refresh: Boolean = false): Map<String, String> {
        if (!refresh && prefs.cachedApps.isNotEmpty()) return prefs.cachedApps
        return appleTv.withClient { it.appList() }.also { prefs.cachedApps = it }
    }

    /** Opens a streaming app on the Apple TV, making sure the TV is on the Apple TV first. */
    fun launchService(service: StreamingService) = act {
        val bundle = Services.resolveBundle(service, installedApps())
            ?: Services.resolveBundle(service, installedApps(refresh = true))
            ?: throw IOException("${service.displayName} isn't installed on the Apple TV")
        ensureWatching()
        appleTv.withClient { it.launchApp(bundle) }
    }

    fun launchBundle(bundleId: String) = act {
        ensureWatching()
        appleTv.withClient { it.launchApp(bundleId) }
    }

    /**
     * Opens a show/movie link on the Apple TV. tvOS hands the link to the service's app.
     * If the app can't handle links, opening the app itself is the fallback.
     */
    fun watch(option: WatchOption, title: String? = null) = act {
        ensureWatching()
        if (option.viaHulu) {
            // Hulu content lives inside Disney+ for this household; the Hulu link would open the Hulu app.
            val bundle = Services.resolveBundle(option.service!!, installedApps())
                ?: throw IOException("Disney+ isn't installed on the Apple TV")
            appleTv.withClient { it.launchApp(bundle) }
            _messages.tryEmit("Opened Disney+. ${title?.let { "Find \"$it\" in" } ?: "Open"} the Hulu section there.")
            return@act
        }
        val opened = runCatching { appleTv.withClient { it.openUrl(option.url) } }
        if (opened.isFailure) {
            val bundle = option.service?.let { Services.resolveBundle(it, installedApps()) }
                ?: throw opened.exceptionOrNull()!!
            appleTv.withClient { it.launchApp(bundle) }
            _messages.tryEmit("Opened ${option.serviceName}; it didn't accept a direct link, so pick the title there.")
        }
    }

    /**
     * Gets everything ready to watch on the Apple TV: wakes it, and if the TV is off turns it
     * on and switches it to the Apple TV's input. Works the same whether things start on or off.
     */
    private suspend fun ensureWatching() {
        val tvWasOff = prefs.tvIp != null && runCatching { tv.refreshPower() }.getOrNull() != true
        appleTv.withClient { it.wake() }
        if (tvWasOff) {
            scope.launch {
                runCatching {
                    tv.powerOn()
                    if (tv.waitUntilAwake()) { delay(1500); tv.setInput(prefs.appleTvInput) }
                }
            }
            delay(1500) // give the Apple TV a moment to wake before opening the app
        }
    }

    private fun searchClient(): StreamingSearch =
        StreamingSearch(prefs.searchApiKey ?: throw IOException("Add a search API key in Settings to search across services."))

    private val searchCache = object : LinkedHashMap<String, Pair<Long, List<SearchHit>>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<SearchHit>>>) = size > 40
    }

    /** A recent result for this query, if there is one (kept 30 minutes). */
    fun cachedSearch(query: String): List<SearchHit>? = synchronized(searchCache) {
        searchCache[query.lowercase()]?.takeIf { System.currentTimeMillis() - it.first < 30 * 60_000L }?.second
    }

    suspend fun search(query: String): List<SearchHit> {
        cachedSearch(query)?.let { return it }
        val hits = searchClient().search(query, prefs.myServices)
        synchronized(searchCache) { searchCache[query.lowercase()] = System.currentTimeMillis() to hits }
        return hits
    }

    /** Seasons and episodes of a series, each with where it streams. */
    suspend fun seriesDetails(showId: String): app.tvremote.core.search.Show = searchClient().details(showId)

    fun watchOptions(byCountry: Map<String, List<app.tvremote.core.search.StreamingOption>>) =
        searchClient().options(byCountry, prefs.myServices)
}
