package app.tvremote.devices

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import app.tvremote.core.atv.AtvButton
import app.tvremote.core.atv.AtvMediaCommand
import app.tvremote.core.search.Ranking
import app.tvremote.core.search.SearchHit
import app.tvremote.core.search.TvMaze
import app.tvremote.core.search.toShow
import kotlinx.coroutines.sync.withPermit
import app.tvremote.core.search.Services
import app.tvremote.core.search.StreamingSearch
import app.tvremote.core.search.StreamingService
import app.tvremote.core.search.WatchOption
import app.tvremote.core.search.Tmdb
import app.tvremote.BuildConfig
import app.tvremote.data.Prefs
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
/** Services whose Apple TV app ignores links to a specific title. */
private val NO_TITLE_LINKS = setOf("paramount", "netflix") // Netflix stopped honoring title links on tvOS in 2025

class DeviceHub(context: Context, val prefs: Prefs) {
    private val app = context.applicationContext

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Short user-facing error messages. */
    val messages: SharedFlow<String> = _messages

    /** A message with a button, e.g. "Open again" after sending a title to the TV. */
    class Offer(val text: String, val actionLabel: String, val action: () -> Unit)
    private val _offers = MutableSharedFlow<Offer>(extraBufferCapacity = 4)
    val offers: SharedFlow<Offer> = _offers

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
        refreshPowerStates()
    }

    /** Re-reads whether the TV is on and the Apple TV is awake. */
    fun refreshPowerStates() {
        scope.launch { runCatching { tv.refreshPower() } }
        scope.launch { appleTv.refreshAwake() }
    }

    init {
        // Keep the on/off states current while anyone can see them (app open or notification running),
        // so a TV turned on with its own remote shows up as on here too.
        scope.launch {
            while (true) {
                delay(15_000)
                if (appleTv.keepAlive || appleTv.inForeground) refreshPowerStates()
            }
        }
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
            val atv = async { runCatching { wakeAppleTvPatiently() } }
            val tvOn = async { runCatching { tv.powerOn() } }
            atv.await()
            tvOn.await().getOrThrow()
            if (tv.waitUntilAwake()) {
                delay(1500) // the TV ignores input changes for a moment after waking
                tv.setInput(prefs.appleTvInput)
            }
            if (atv.await().isSuccess) appleTv.setAwake(true)
            atv.await().getOrThrow()
        }
        scope.launch { sonos.refresh() }
    }

    fun allOff() = act {
        val atv = runCatching { appleTv.withClient { it.sleep() } }
        if (atv.isSuccess) appleTv.setAwake(false)
        tv.powerOff()
        scope.launch { delay(4000); runCatching { tv.refreshPower() } }
        atv.getOrThrow()
    }

    /** Turns the TV on (if needed) and goes to [input]. Wakes the Apple TV too if that's its input. */
    fun tvOnTo(input: String) = act {
        val wasOn = tv.refreshPower() == true
        if (input == prefs.appleTvInput) scope.launch { if (runCatching { appleTv.withClient { it.wake() } }.isSuccess) appleTv.setAwake(true) }
        if (!wasOn) {
            tv.powerOn()
            if (!tv.waitUntilAwake()) throw IOException("The TV didn't turn on. Check that it's on the network.")
            delay(1500)
        }
        tv.setInput(input)
    }

    fun tvInput(input: String) = act { tv.setInput(input) }
    fun tvKey(key: String) = act { tv.key(key) }

    /** Volume from the TV remote page: the Sonos if there is one, otherwise the TV's own volume keys. */
    fun tvVolume(steps: Int) {
        volumePulse.value = System.currentTimeMillis() to steps
        act {
            if (prefs.sonosIp != null) sonos.change(steps)
            else repeat(kotlin.math.abs(steps)) { tv.key(if (steps > 0) "KEY_VOLUP" else "KEY_VOLDOWN") }
        }
    }
    fun tvPower(on: Boolean) = act { if (on) tv.powerOn() else tv.powerOff(); delay(3000); runCatching { tv.refreshPower() } }
    fun appleTvPower(on: Boolean) = act { appleTv.withClient { if (on) it.wake() else it.sleep() }; appleTv.setAwake(on) }

    // ---------------------------------------------------------- watching

    suspend fun installedApps(refresh: Boolean = false): Map<String, String> {
        if (!refresh && prefs.cachedApps.isNotEmpty()) return prefs.cachedApps
        return appleTv.withClient { it.appList() }.also { prefs.cachedApps = it }
    }

    /** Opens a streaming app on the Apple TV, making sure the TV is on the Apple TV first. */
    fun launchService(service: StreamingService) = act {
        ensureWatching()
        val bundle = Services.resolveBundle(service, installedApps())
            ?: Services.resolveBundle(service, installedApps(refresh = true))
            ?: throw IOException("${service.displayName} isn't installed on the Apple TV")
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
    fun watch(picked: WatchOption, title: String? = null) = act {
        val option = resolve(picked)
        ensureWatching()
        if (option.viaHulu) {
            // Hulu content lives inside Disney+ for this household; the Hulu link would open the Hulu app.
            val bundle = Services.resolveBundle(option.service!!, installedApps())
                ?: throw IOException("Disney+ isn't installed on the Apple TV")
            appleTv.withClient { it.launchApp(bundle) }
            _messages.tryEmit("Opened Disney+. ${title?.let { "Find \"$it\" in" } ?: "Open"} the Hulu section there.")
            return@act
        }
        if (option.serviceId in NO_TITLE_LINKS) {
            // These apps ignore links to a title. The Apple TV app's page for the same title does work
            // (it hands off to the service at the right episode), so go there when it has one.
            val bundle = option.service?.let { Services.resolveBundle(it, installedApps()) }
            val apple = option.appleTvUrl
            if (apple != null && runCatching { appleTv.withClient { it.openUrl(apple) } }.isSuccess) {
                if (bundle != null) _offers.tryEmit(Offer("Opened in the Apple TV app. Press Play there to watch in ${option.serviceName}.", "Open ${option.serviceName}") {
                    act { appleTv.withClient { it.launchApp(bundle) } }
                })
                return@act
            }
            bundle ?: throw IOException("${option.serviceName} isn't installed on the Apple TV")
            appleTv.withClient { it.launchApp(bundle) }
            if (title != null) {
                // Netflix isn't in the Apple TV app, so meet it halfway: once its search box is open,
                // type the title in for you.
                typeWhenSearchOpens(title, option.serviceName)
            } else {
                _messages.tryEmit("${option.serviceName} can't open titles directly, so it opened its home screen.")
            }
            return@act
        }
        val opened = runCatching { appleTv.withClient { it.openUrl(option.url) } }
        if (opened.isSuccess) {
            // Streaming apps drop a link when they start on the profile picker (Netflix especially)
            // or are still loading. Sending it again once the app is up goes straight to the title.
            _offers.tryEmit(Offer("Opening in ${option.serviceName}. Stuck on profiles or the home screen?", "Open again") {
                act { appleTv.withClient { it.openUrl(option.url) } }
            })
        } else {
            val bundle = option.service?.let { Services.resolveBundle(it, installedApps()) }
                ?: throw opened.exceptionOrNull()!!
            appleTv.withClient { it.launchApp(bundle) }
            _messages.tryEmit("Opened ${option.serviceName}; it didn't accept a direct link, so pick the title there.")
        }
    }

    /** The "find it in Netflix" helper shown over any screen while it's working. */
    data class SearchAssist(val text: String, val service: String, val stage: Stage) {
        enum class Stage { WAITING, NAVIGATING, TYPED, NOT_FOUND }
    }
    private val _assist = kotlinx.coroutines.flow.MutableStateFlow<SearchAssist?>(null)
    val assist: kotlinx.coroutines.flow.StateFlow<SearchAssist?> = _assist

    private var typingJob: kotlinx.coroutines.Job? = null
    private var navJob: kotlinx.coroutines.Job? = null

    private fun setStage(stage: SearchAssist.Stage) { _assist.value = _assist.value?.copy(stage = stage) }

    /** Tries to type into a focused text field; true when it did. */
    private suspend fun tryType(text: String) = runCatching { appleTv.withClient { it.typeText(text) } }.getOrDefault(false)

    /**
     * Shows the helper and watches for the service's search box: the moment one has focus on the
     * Apple TV (opened by "Search for me" or by hand), the title is typed into it.
     */
    private fun typeWhenSearchOpens(text: String, serviceName: String) {
        typingJob?.cancel(); navJob?.cancel()
        _assist.value = SearchAssist(text, serviceName, SearchAssist.Stage.WAITING)
        typingJob = scope.launch {
            val end = System.currentTimeMillis() + 180_000
            delay(2500)
            while (System.currentTimeMillis() < end && _assist.value?.text == text) {
                if (tryType(text)) { navJob?.cancel(); setStage(SearchAssist.Stage.TYPED); return@launch }
                delay(1200)
            }
        }
    }

    /**
     * Moves to the service's Search from its home screen with remote presses. Netflix's 2025 TV design
     * has Search at the left end of the top bar; older layouts have it at the top of a side menu.
     * Each route is checked by whether a search box actually got focus.
     */
    fun assistGoToSearch() {
        val a = _assist.value ?: return
        navJob?.cancel()
        setStage(SearchAssist.Stage.NAVIGATING)
        navJob = scope.launch {
            suspend fun keys(vararg b: AtvButton) = b.forEach { appleTv.withClient { c -> c.press(it) }; delay(280) }
            suspend fun landed(): Boolean {
                repeat(4) { if (tryType(a.text)) return true; delay(600) }
                return false
            }
            // Netflix's top bar (2025 TV design) runs: profile picture, Search, Home, Shows, ...
            // Up to the bar, all the way left onto the profile picture, one step right onto Search.
            // No Back/Menu presses here: on Netflix those leave the app.
            val routes: List<suspend () -> Unit> = listOf(
                {
                    keys(*Array(6) { AtvButton.UP }); keys(*Array(7) { AtvButton.LEFT }); keys(AtvButton.RIGHT, AtvButton.SELECT)
                    // Select opens the Search page with focus still on the bar; one step down
                    // reaches Netflix's letter row, which is where its text field takes typing.
                    delay(1200); keys(AtvButton.DOWN)
                },
            )
            for (route in routes) {
                if (tryType(a.text)) break
                runCatching { route() }
                if (landed()) { setStage(SearchAssist.Stage.TYPED); return@launch }
            }
            if (_assist.value?.stage != SearchAssist.Stage.TYPED) setStage(SearchAssist.Stage.NOT_FOUND)
        }
    }

    fun assistDismiss() { typingJob?.cancel(); navJob?.cancel(); _assist.value = null }

    /**
     * Gets everything ready to watch on the Apple TV: wakes it, and if the TV is off turns it
     * on and switches it to the Apple TV's input. Works the same whether things start on or off.
     */
    private suspend fun ensureWatching() {
        val tvWasOff = prefs.tvIp != null && runCatching { tv.refreshPower() }.getOrNull() != true
        // Turn the TV on first, without waiting on the Apple TV: when everything is off, the Apple TV
        // in deep sleep often doesn't answer on the network until the TV wakes it over HDMI.
        val tvJob = if (tvWasOff) scope.launch {
            runCatching {
                tv.powerOn()
                if (tv.waitUntilAwake()) { delay(1500); tv.setInput(prefs.appleTvInput) }
            }
        } else null
        if (tvWasOff) _messages.tryEmit("Turning on the TV and Apple TV…")
        wakeAppleTvPatiently()
        if (tvJob != null) delay(1500) // give the Apple TV a moment to finish waking before opening the app
    }

    /** Keeps trying to reach and wake the Apple TV for up to [timeoutMs], since it can take a while to come up from sleep. */
    private suspend fun wakeAppleTvPatiently(timeoutMs: Long = 40_000) {
        val end = System.currentTimeMillis() + timeoutMs
        var last: Throwable? = null
        while (System.currentTimeMillis() < end) {
            val r = runCatching { appleTv.withClient { it.wake() } }
            if (r.isSuccess) { appleTv.setAwake(true); return }
            last = r.exceptionOrNull()
            if (last is NotSetUpException) throw last
            delay(2000)
        }
        throw IOException("The Apple TV didn't come on. Check that it's plugged in and on the network.", last)
    }

    private fun searchClient(): StreamingSearch =
        StreamingSearch(prefs.searchApiKey ?: throw IOException("Add a search API key in Settings to search across services."))

    // ------------------------------------------------------------------ free catalog (TMDB)

    /**
     * TMDB is free with no monthly cap, so it does search, trending and where-to-watch. The
     * Streaming Availability API (monthly quota) is only asked for the link that opens a title
     * in its app, and every answer is kept on the phone.
     */
    private val tmdb: Tmdb? by lazy {
        BuildConfig.TMDB_TOKEN.takeIf { it.isNotBlank() }?.let { Tmdb(it) }
    }
    val hasFreeSearch: Boolean get() = tmdb != null

    private val providerCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<WatchOption>>>()
    private val tmdbLimit = kotlinx.coroutines.sync.Semaphore(4)

    /** Where a TMDB title streams, as options whose link is looked up when played. */
    private suspend fun tmdbOptions(showId: String): List<WatchOption> {
        val t = tmdb ?: return emptyList()
        providerCache[showId]?.takeIf { System.currentTimeMillis() - it.first < 6 * 3600_000L }?.let { return it.second }
        val mine = prefs.myServices
        val rank = mapOf("subscription" to 0, "free" to 0, "rent" to 3, "buy" to 4)
        // TMDB allows bursts of about 40 a second; back off and retry instead of treating a
        // throttled answer as "not streaming anywhere".
        var raw: List<Pair<app.tvremote.core.search.TmdbProvider, String>>? = null
        for (attempt in 0 until 4) {
            raw = tmdbLimit.withPermit { runCatching { t.providers(showId) }.getOrNull() }
            if (raw != null) break
            delay(400L * (attempt + 1))
        }
        val fetched = raw ?: return emptyList()
        val list = fetched
            .mapNotNull { (p, kind) ->
                val sid = Tmdb.serviceId(p.name) ?: return@mapNotNull null
                val huluInDisney = sid == "hulu" && kind == "subscription" && "disney" in mine && "hulu" !in mine
                val id = if (huluInDisney) "disney" else sid
                WatchOption(
                    serviceId = id, serviceName = Services.byApiId(id)?.displayName ?: p.name, service = Services.byApiId(id),
                    url = "", kind = kind, price = null,
                    included = kind == "free" || (kind == "subscription" && id in mine),
                    viaHulu = huluInDisney, showId = showId,
                )
            }
            .distinctBy { it.serviceId to it.kind }
            .sortedWith(compareBy<WatchOption> { if (it.included) 0 else 1 }.thenBy { rank[it.kind] ?: 9 })
        providerCache[showId] = System.currentTimeMillis() to list
        return list
    }

    /** The IMDb id for a TMDB title ("tv/1399"), for matching it on TVmaze. Null for other ids. */
    suspend fun tmdbImdb(showId: String): String? {
        val t = tmdb ?: return null
        if (!showId.startsWith("tv/") && !showId.startsWith("movie/")) return null
        return runCatching { t.imdbId(showId) }.getOrNull()
    }

    private val browseCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<SearchHit>>>()
    private var providerIdsFor: Pair<Set<String>, Map<String, List<Int>>>? = null

    /** TMDB's provider ids for each of your services (Hulu counts when you watch it inside Disney+). */
    private suspend fun myProviderIds(t: Tmdb): Map<String, List<Int>> {
        val mine = prefs.myServices
        providerIdsFor?.takeIf { it.first == mine }?.let { return it.second }
        val all = coroutineScope { listOf("tv", "movie").map { async { runCatching { t.allProviders(it) }.getOrDefault(emptyList()) } }.awaitAll() }
            .flatten().distinctBy { it.id }
        val ids = all.mapNotNull { p -> Tmdb.serviceId(p.name)?.let { it to p.id } }
            .filter { (sid, _) -> sid in mine || (sid == "hulu" && "disney" in mine && "hulu" !in mine) }
            .groupBy({ it.first }, { it.second })
        if (ids.isNotEmpty()) providerIdsFor = mine to ids
        return ids
    }

    private suspend fun <T> tmdbCall(block: suspend () -> T): T? {
        for (attempt in 0 until 4) {
            tmdbLimit.withPermit { runCatching { block() }.getOrNull() }?.let { return it }
            delay(400L * (attempt + 1))
        }
        return null
    }

    /**
     * Titles to browse on your apps. [mode] is "trending" (this week), "popular" or "new";
     * [type] is "all", "tv" or "movie"; [genre] narrows it. Only titles included with your apps.
     */
    suspend fun browse(mode: String, type: String, genre: app.tvremote.core.search.Genre?): List<SearchHit> {
        val t = tmdb ?: throw IOException("Browsing needs the free TMDB key.")
        val key = "$mode|$type|${genre?.label}"
        browseCache[key]?.takeIf { System.currentTimeMillis() - it.first < 3 * 3600_000L }?.let { return it.second }
        val types = if (type == "all") listOf("tv", "movie") else listOf(type)
        val mine = prefs.myServices
        val hits: List<SearchHit> = if (mode == "trending") {
            val pages = if (genre != null) 1..8 else 1..5
            val items = coroutineScope { pages.map { p -> async { tmdbCall { t.trending(type, p) }.orEmpty() } }.awaitAll() }.flatten()
                .filter { genre == null || genre.matches(it, it.mediaType ?: "tv") }
                .distinctBy { "${it.mediaType}/${it.id}" }.filter { it.posterPath != null }
            coroutineScope {
                items.map { item ->
                    async {
                        val show = item.toShow()
                        val opts = tmdbOptions(show.id)
                        if (opts.any { it.included }) SearchHit(show, opts) else null
                    }
                }.awaitAll().filterNotNull()
            }
        } else {
            // One query per service, so each result already says which of your apps has it.
            val byService = myProviderIds(t)
            val found = coroutineScope {
                byService.flatMap { (sid, ids) ->
                    types.flatMap { ty ->
                        val g = genre?.let { if (ty == "tv") it.tv else it.movie }
                        if (genre != null && g.isNullOrEmpty()) emptyList()
                        else (1..2).map { p -> async { sid to tmdbCall { t.discover(ty, ids, g.orEmpty(), mode, p) }.orEmpty() } }
                    }
                }.awaitAll()
            }
            val merged = LinkedHashMap<String, Pair<app.tvremote.core.search.TmdbItem, MutableList<WatchOption>>>()
            for ((sid, items) in found) for (item in items) {
                if (item.posterPath == null) continue
                val show = item.toShow()
                val viaHulu = sid == "hulu"
                val id = if (viaHulu) "disney" else sid
                val opt = WatchOption(
                    serviceId = id, serviceName = Services.byApiId(id)?.displayName ?: id, service = Services.byApiId(id),
                    url = "", kind = "subscription", price = null, included = id in mine || viaHulu, viaHulu = viaHulu, showId = show.id,
                )
                val entry = merged.getOrPut(show.id) { item to mutableListOf() }
                if (entry.second.none { it.serviceId == opt.serviceId }) entry.second += opt
            }
            merged.values
                .sortedByDescending { (item, _) -> if (mode == "new") (item.firstAirDate ?: item.releaseDate ?: "") else "%012.3f".format(item.popularity) }
                .map { (item, opts) -> SearchHit(item.toShow(), opts) }
        }
        if (hits.isNotEmpty()) browseCache[key] = System.currentTimeMillis() to hits
        return hits
    }

    // ------------------------------------------------------------- where-to-watch links (paid)

    private val linksDir by lazy { java.io.File(app.filesDir, "links").apply { mkdirs() } }
    private val linksMem = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, app.tvremote.core.search.Show>>()
    private fun linksFile(id: String) = java.io.File(linksDir, id.replace(Regex("[^A-Za-z0-9]"), "_") + ".json")

    /** Saved where-to-watch details for a title, any age, without asking the API. */
    fun cachedDetails(showId: String): app.tvremote.core.search.Show? {
        linksMem[showId]?.let { return it.second }
        val f = linksFile(showId)
        if (!f.exists()) return null
        return runCatching { searchClient().parseShow(f.readText()) }.getOrNull()?.also { linksMem[showId] = f.lastModified() to it }
    }

    /**
     * A title's seasons, episodes and links. Saved on the phone and reused for [maxAgeMs]
     * (a month by default: links rarely change); asks the API only when there's nothing newer.
     * If the API can't answer (no quota left), an older saved copy is used.
     */
    suspend fun seriesDetails(showId: String, maxAgeMs: Long = 30L * 24 * 3600_000): app.tvremote.core.search.Show {
        val now = System.currentTimeMillis()
        linksMem[showId]?.takeIf { now - it.first < maxAgeMs }?.let { return it.second }
        val f = linksFile(showId)
        if (f.exists() && now - f.lastModified() < maxAgeMs) cachedDetails(showId)?.let { return it }
        return try {
            val body = searchClient().detailsJson(showId)
            val show = searchClient().parseShow(body)
            runCatching { f.writeText(body) }
            linksMem[showId] = now to show
            show
        } catch (e: IOException) {
            cachedDetails(showId) ?: throw e
        }
    }

    /** Fills in the link of an option that came from TMDB's where-to-watch list. */
    private suspend fun resolve(option: WatchOption): WatchOption {
        if (option.url.isNotBlank()) return option
        val id = option.showId ?: throw IOException("Couldn't find a link for this title.")
        val opts = watchOptions(seriesDetails(id).streamingOptions)
        return opts.firstOrNull { it.serviceId == option.serviceId && it.kind == option.kind }
            ?: opts.firstOrNull { it.serviceId == option.serviceId }
            ?: throw IOException("Couldn't find this title's link on ${option.serviceName}.")
    }

    // -------------------------------------------------------------------------- search

    private val searchCache = object : LinkedHashMap<String, Pair<Long, List<SearchHit>>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<SearchHit>>>) = size > 40
    }

    /** A recent result for this query, if there is one (kept 30 minutes). */
    fun cachedSearch(query: String): List<SearchHit>? = synchronized(searchCache) {
        searchCache[query.lowercase()]?.takeIf { System.currentTimeMillis() - it.first < 30 * 60_000L }?.second
    }

    private val tvMaze = TvMaze()

    /**
     * Searches TMDB (free) and TVmaze together. TVmaze adds shows not out yet, so they can
     * still be saved to My Shows. Without a TMDB key it falls back to one paid title search.
     */
    suspend fun search(query: String): List<SearchHit> {
        cachedSearch(query)?.let { return it }
        val hits = coroutineScope {
            val t = tmdb
            val api = async {
                runCatching {
                    if (t != null) {
                        Tmdb.rank(query, t.search(query)).take(12)
                            .map { item -> async { item.toShow().let { s -> SearchHit(s, tmdbOptions(s.id)) } } }.awaitAll()
                    } else searchClient().searchTitle(query, prefs.myServices)
                }
            }
            val maze = async { runCatching { tvMaze.search(query) }.getOrDefault(emptyList()) }
            val fromApi = api.await()
            val apiHits = fromApi.getOrDefault(emptyList())
            val today = java.time.LocalDate.now()
            fun norm(t: String) = t.lowercase().filter { it.isLetterOrDigit() }
            val extras = maze.await().filter { m ->
                val premiered = m.premiered?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                val upcoming = premiered == null || premiered.isAfter(today.minusMonths(6))
                upcoming && Ranking.match(query, m.name) >= 55 && apiHits.none { h ->
                    (m.imdbId != null && h.show.imdbId == m.imdbId) || norm(h.show.title) == norm(m.name)
                }
            }.take(5).map { SearchHit(it.toShow(), emptyList()) }
            if (apiHits.isEmpty() && extras.isEmpty()) fromApi.getOrThrow()
            // Slot each extra in by how well its title matches, so an exact match isn't at the bottom.
            val merged = apiHits.toMutableList()
            extras.forEach { e ->
                val m = Ranking.match(query, e.show.title)
                val at = merged.indexOfFirst { Ranking.match(query, it.show.title) < m }.let { if (it < 0) merged.size else it }
                merged.add(at, e)
            }
            merged
        }
        synchronized(searchCache) { searchCache[query.lowercase()] = System.currentTimeMillis() to hits }
        return hits
    }

    private val posterCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val posterLimit = kotlinx.coroutines.sync.Semaphore(3)

    /**
     * The catalog's poster for some series is missing or belongs to another show; TVmaze's,
     * matched by IMDb id, is reliable. Movies and unmatched shows keep the catalog's poster.
     */
    suspend fun posterFor(show: app.tvremote.core.search.Show): String? {
        val imdb = show.imdbId
        if (!show.isSeries || imdb == null) return show.poster
        posterCache[imdb]?.let { return it }
        val url = posterLimit.withPermit { tvMaze.byImdb(imdb)?.poster }
        if (url != null) posterCache[imdb] = url
        return url ?: show.poster
    }

    fun watchOptions(byCountry: Map<String, List<app.tvremote.core.search.StreamingOption>>) =
        searchClient().options(byCountry, prefs.myServices)
}
