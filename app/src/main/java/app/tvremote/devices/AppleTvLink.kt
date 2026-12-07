package app.tvremote.devices

import app.tvremote.core.atv.AppleTvClient
import app.tvremote.core.atv.HapCredentials
import app.tvremote.data.Prefs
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
    private val prefs: Prefs,
    private val discovery: Discovery,
    private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow(if (prefs.atvCredentials == null) LinkStatus.NOT_SET_UP else LinkStatus.OFFLINE)
    val status: StateFlow<LinkStatus> = _status

    private val mutex = Mutex()
    private var client: AppleTvClient? = null
    private var watcher: Job? = null

    /** While true, a dropped connection is re-opened in the background. */
    @Volatile var keepAlive = false

    /** Runs [block] on a connected client, reconnecting and retrying once if the link was dead. */
    suspend fun <T> withClient(block: suspend (AppleTvClient) -> T): T {
        val first = ensure()
        return try {
            block(first)
        } catch (e: IOException) {
            if (e is NotSetUpException) throw e
            drop(first)
            block(ensure())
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
        _status.value = LinkStatus.CONNECTING
        val c = try {
            tryConnect(prefs.atvHost, prefs.atvPort, creds)
                ?: rediscover()?.let { tryConnect(it.host, it.port, creds) }
                ?: throw IOException("Can't reach the Apple TV. Is your phone on home Wi-Fi?")
        } catch (e: IOException) {
            _status.value = LinkStatus.OFFLINE
            scheduleReconnect()
            throw e
        }
        client = c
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
        watcher?.cancel()
        watcher = scope.launch {
            c.closed.await()
            if (client === c) {
                client = null
                _status.value = LinkStatus.OFFLINE
                scheduleReconnect()
            }
        }
    }

    private var reconnectJob: Job? = null
    private var backoffMs = 1000L

    private fun scheduleReconnect() {
        if (!keepAlive || reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            while (keepAlive && client == null && prefs.atvCredentials != null) {
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(60_000)
                if (runCatching { ensure() }.isSuccess) break
            }
            backoffMs = 1000L
        }
    }

    /** Network came back or the app was opened: reconnect right away instead of waiting for backoff. */
    fun nudge() {
        backoffMs = 1000L
        reconnectJob?.cancel()
        warmUp()
    }
}
