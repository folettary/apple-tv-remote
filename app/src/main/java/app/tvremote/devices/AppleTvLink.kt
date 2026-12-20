package app.tvremote.devices

import app.tvremote.core.atv.AppleTvClient
import app.tvremote.core.atv.HapCredentials
import app.tvremote.data.DevicePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.io.IOException

enum class LinkStatus { NOT_SET_UP, CONNECTING, CONNECTED, OFFLINE }

class NotSetUpException(what: String) : IOException("$what isn't set up yet. Open Settings in the app.")

/**
 * Keeps one live connection to the Apple TV and hides every drop from the rest of the app:
 * each command checks the link first, reconnects if needed, and retries once on a fresh
 * connection if it fails. If the Apple TV's address or port changed (they do after a reboot),
 * it is found again on the network by name.
 */
class AppleTvLink(
    private val prefs: DevicePrefs,
    private val discovery: Discovery,
    private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow(if (prefs.atvCredentials == null) LinkStatus.NOT_SET_UP else LinkStatus.OFFLINE)
    val status: StateFlow<LinkStatus> = _status

    private val mutex = Mutex()
    private var client: AppleTvClient? = null
    private var watcher: Job? = null

    /** While true (the background service is running), a dropped connection is re-opened in the background. */
    @Volatile var keepAlive = false
        set(v) { field = v; if (v) startHeartbeat() }

    /** While true (the app is on screen), same as [keepAlive]. */
    @Volatile var inForeground = false
        set(v) { field = v; if (v) startHeartbeat() }

    private val wanted get() = keepAlive || inForeground

    /** Whether the Apple TV is awake (true), asleep (false) or unknown (null). */
    private val _awake = MutableStateFlow<Boolean?>(null)
    val awake: StateFlow<Boolean?> = _awake

    fun setAwake(v: Boolean?) { _awake.value = v }

    /** The live connection's media flags (see [AppleTvClient.mediaFlags]); null when unknown. */
    private val _mediaFlags = MutableStateFlow<Long?>(null)
    val mediaFlags: StateFlow<Long?> = _mediaFlags

    /** A search box's keyboard is up on the Apple TV right now (see [AppleTvClient.keyboardOpen]). */
    private val _keyboardOpen = MutableStateFlow(false)
    val keyboardOpen: StateFlow<Boolean> = _keyboardOpen
    private var flagsWatcher: Job? = null

    /**
     * Last time this app took the Apple TV somewhere else (opened an app or a link, pressed TV),
     * and the app it opened (null: a link, or Home). A paused item older than this is left over.
     */
    @Volatile var leftAt = 0L; private set
    @Volatile var leftFor: String? = null; private set

    fun noteLeft(bundle: String?) { leftFor = bundle; leftAt = System.currentTimeMillis() }

    /** Opens [bundle] and notes it (see [leftAt]). */
    suspend fun launchApp(bundle: String) { withClient { it.launchApp(bundle) }; noteLeft(bundle) }

    /** Opens [url] and notes it (see [leftAt]). */
    suspend fun openUrl(url: String) { withClient { it.openUrl(url) }; noteLeft(null) }

    /** Asks the Apple TV whether it's awake; keeps the last answer if it can't be reached. */
    suspend fun refreshAwake() {
        if (prefs.atvCredentials == null) return
        runCatching { withClient { it.isAwake() } }.getOrNull()?.let { _awake.value = it }
    }

    /** Last time the Apple TV answered us; a link quiet for long gets checked before use. */
    @Volatile private var lastOk = 0L

    /** Runs [block] on a connected client, reconnecting and retrying once if the link was dead. */
    suspend fun <T> withClient(block: suspend (AppleTvClient) -> T): T {
        val first = ensure()
        return try {
            block(first).also { lastOk = System.currentTimeMillis() }
        } catch (e: IOException) {
            if (e is NotSetUpException) throw e
            drop(first)
            block(ensure()).also { lastOk = System.currentTimeMillis() }
        }
    }

    suspend fun ensure(): AppleTvClient = mutex.withLock {
        client?.takeIf { it.isOpen }?.let { return it }
        connectLocked()
    }

    /** Opens the connection in the background so the first button press is instant. */
    fun warmUp() {
        if (prefs.atvCredentials == null) return
        scope.launch { runCatching { ensure() } }
    }

    fun disconnect() {
        keepAlive = false
        client?.close()
        client = null
        if (_status.value != LinkStatus.NOT_SET_UP) _status.value = LinkStatus.OFFLINE
    }

    /** Call after pairing or forgetting the device. */
    fun reset() {
        client?.close()
        client = null
        _status.value = if (prefs.atvCredentials == null) LinkStatus.NOT_SET_UP else LinkStatus.OFFLINE
        warmUp()
    }

    private fun drop(c: AppleTvClient) {
        c.close()
        if (client === c) client = null
    }

    private suspend fun connectLocked(): AppleTvClient {
        val credsText = prefs.atvCredentials ?: run {
            _status.value = LinkStatus.NOT_SET_UP
            throw NotSetUpException("Apple TV")
        }
        val creds = HapCredentials.parse(credsText)
        // A link that was just working is usually back within a second or two: keep showing
        // Connected meanwhile, and say Connecting only if it takes longer than that.
        val shown = if (_status.value == LinkStatus.CONNECTED || recentlyUp()) null
            else LinkStatus.CONNECTING.also { _status.value = it }
        val slow = if (shown == null) scope.launch { delay(QUIET_RECONNECT_MS); if (client == null) _status.value = LinkStatus.CONNECTING } else null
        val c = try {
            tryConnect(prefs.atvHost, prefs.atvPort, creds)
                ?: rediscover()?.let { tryConnect(it.host, it.port, creds) }
                ?: throw IOException("Can't reach the Apple TV. Is your phone on home Wi-Fi?")
        } catch (e: IOException) {
            slow?.cancel()
            _status.value = LinkStatus.OFFLINE
            scheduleReconnect()
            throw e
        } finally {
            slow?.cancel()
        }
        client = c
        lastOk = System.currentTimeMillis()
        _status.value = LinkStatus.CONNECTED
        watch(c)
        return c
    }

    private suspend fun tryConnect(host: String?, port: Int, creds: HapCredentials): AppleTvClient? {
        if (host.isNullOrBlank() || port <= 0) return null
        val c = AppleTvClient(host, port, prefs.identity, scope)
        return try {
            withTimeout(7000) { c.connect(creds) }
            c
        } catch (e: Exception) {
            c.close()
            null
        }
    }

    private suspend fun rediscover(): FoundAppleTv? {
        val all = runCatching { discovery.appleTvs(3500) }.getOrDefault(emptyList())
        val match = all.firstOrNull { it.serviceName == prefs.atvServiceName }
            ?: all.firstOrNull { it.name == prefs.atvName }
            ?: all.singleOrNull()
            ?: return null
        prefs.atvHost = match.host
        prefs.atvPort = match.port
        return match
    }

    private fun watch(c: AppleTvClient) {
        flagsWatcher?.cancel()
        flagsWatcher = scope.launch {
            launch { c.keyboardOpen.collect { _keyboardOpen.value = it } }
            c.mediaFlags.collect { _mediaFlags.value = it }
        }
        watcher?.cancel()
        watcher = scope.launch {
            c.closed.await()
            if (client === c) {
                _mediaFlags.value = null
                _keyboardOpen.value = false
                client = null
                droppedAt = System.currentTimeMillis()
                // Not "Can't reach" yet when we reconnect right away: that decides (see connectLocked).
                if (!wanted) _status.value = LinkStatus.OFFLINE
                scheduleReconnect()
            }
        }
    }

    /** When a working link last went away; a reconnect soon after it shows no Connecting flicker. */
    @Volatile private var droppedAt = 0L
    private fun recentlyUp() = System.currentTimeMillis() - droppedAt < 10_000L

    private var reconnectJob: Job? = null
    private var backoffMs = 1000L

    private fun scheduleReconnect() {
        if (!wanted || reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            while (wanted && client == null && prefs.atvCredentials != null) {
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(60_000)
                if (runCatching { ensure() }.isSuccess) break
            }
            backoffMs = 1000L
        }
    }

    /**
     * Network came back or the app was opened: make sure the link really works right now.
     * After the phone sleeps, a connection can look open while it's dead, so one that's been
     * quiet is pinged and replaced if the Apple TV doesn't answer. That way the first tap
     * after opening the app goes through instead of hanging.
     */
    fun nudge() {
        backoffMs = 1000L
        reconnectJob?.cancel()
        if (prefs.atvCredentials == null) return
        scope.launch { checkLink(maxQuietMs = 5_000) }
    }

    private suspend fun checkLink(maxQuietMs: Long) {
        val c = client
        if (c == null || !c.isOpen) { runCatching { ensure() }; return }
        if (System.currentTimeMillis() - lastOk < maxQuietMs) return
        if (c.ping()) {
            lastOk = System.currentTimeMillis()
        } else {
            drop(c)
            droppedAt = System.currentTimeMillis()
            runCatching { ensure() }
        }
    }

    private var heartbeat: Job? = null

    /** While wanted, checks a quiet link every 40 s so a dead one is replaced before you need it. */
    private fun startHeartbeat() {
        if (heartbeat?.isActive == true) return
        heartbeat = scope.launch {
            while (wanted) {
                delay(40_000)
                if (wanted && prefs.atvCredentials != null && client != null) checkLink(maxQuietMs = 35_000)
            }
        }
    }

    /** Wi-Fi went away: drop the link now rather than letting it die slowly. */
    fun networkLost() {
        client?.close()
        client = null
        if (_status.value != LinkStatus.NOT_SET_UP) _status.value = LinkStatus.OFFLINE
    }
}

/** How long a quick reconnect of a working link may take before the chip says Connecting. */
private const val QUIET_RECONNECT_MS = 4_000L
