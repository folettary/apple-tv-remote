package app.tvremote.devices

import app.tvremote.BuildConfig
import app.tvremote.core.adb.AdbConnection
import app.tvremote.core.adb.AdbFault
import app.tvremote.core.adb.AdbNotAllowedException
import app.tvremote.core.atv.AtvButton
import app.tvremote.core.firetv.FireRemoteClient
import app.tvremote.core.firetv.FireRemoteNotPairedException
import app.tvremote.core.firetv.FireRemoteNotSentException
import app.tvremote.core.firetv.FireTv
import app.tvremote.core.firetv.FireTvPlaying
import app.tvremote.core.firetv.FtvKey
import app.tvremote.data.Prefs
import app.tvremote.data.TvEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * The room's Fire TV, over ADB debugging on the network (port 5555). One connection stays open
 * while the room is in use; if it drops it comes back on its own, and a command that hits a dead
 * connection is sent again on a fresh one. The TV itself (power, volume) is reached through the
 * Fire TV over HDMI-CEC.
 */
class FireTvLink(
    private val prefs: Prefs,
    private val discovery: Discovery,
    private val scope: CoroutineScope,
    /** Whether to keep the connection open (the app or the notification is in use). */
    private val wanted: () -> Boolean,
) : SmartTv {
    override val kindName = "Fire TV"
    override val homeLabel = "Fire TV"

    private val _isOn = MutableStateFlow<Boolean?>(null)
    override val isOn: StateFlow<Boolean?> = _isOn

    private val _status = MutableStateFlow(LinkStatus.NOT_SET_UP)
    override val status: StateFlow<LinkStatus> = _status

    /** The app in front, by name ("Netflix"). */
    private val _app = MutableStateFlow<String?>(null)
    val app: StateFlow<String?> = _app
    override val frontApp: StateFlow<String?> get() = _app
    private val _screensaver = MutableStateFlow(false)
    override val screensaver: StateFlow<Boolean> = _screensaver
    override val needsYou: String? get() = if (notAllowed) "Needs approval" else null
    @Volatile private var frontPackage: String? = null
    @Volatile private var frontActivity: String? = null

    /**
     * The last commands sent to open apps and links, what the Fire TV answered, and what was on
     * screen after: shown (and copyable) in Settings, so a launch that fails can be seen exactly.
     */
    private val diag = java.util.ArrayDeque<String>()
    /** Notes what Play is about to send (for Settings > Diagnostics). */
    fun noteLink(line: String) = note(line)

    private fun note(line: String) = synchronized(diag) {
        diag.addLast(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "  " + line)
        while (diag.size > 120) diag.removeFirst()
    }
    fun diagnostics(): String = "Build ${BuildConfig.VERSION_CODE}\n" + synchronized(diag) { diag.joinToString("\n") }

    /** Runs a command for opening something, noting it and the Fire TV's answer. */
    private suspend fun tracked(cmd: String): String? {
        val r = runCatching { shell(cmd) }
        val out = r.getOrNull()
        note("$ $cmd\n    -> " + (out ?: "ERROR ${r.exceptionOrNull()?.message}").trim().replace("\n", " | ").take(400))
        return out
    }
    /** The package on screen, as of the last [refresh]. */
    val frontPackageName: String? get() = frontPackage

    /** Last connection problem, for Settings. */
    @Volatile var lastError: String? = null; private set
    /** What to do about it, in plain words, while it can't be reached (null: nothing known). */
    @Volatile var whyOffline: String? = null; private set
    /** The Fire TV no longer accepts this phone (approve it again from Settings). */
    @Volatile var notAllowed = false; private set

    @Volatile private var conn: AdbConnection? = null
    private val lock = Mutex()
    private var retry: Job? = null
    private var backoffMs = 3000L

    @Volatile override var entry: TvEntry? = null
        set(v) {
            val changed = field?.id != v?.id || field?.ip != v?.ip
            field = v
            if (changed) {
                conn?.close(); conn = null
                _isOn.value = null; _app.value = null; frontPackage = null; installed = null
                notAllowed = false; whyOffline = null; lastError = null; lastSearch = null
            }
            if (v == null) _status.value = LinkStatus.NOT_SET_UP
            else if (changed) _status.value = LinkStatus.OFFLINE
        }

    /** Opens the connection if it isn't open (called when the app or notification shows). */
    fun ensure() {
        if (entry == null || conn?.alive == true || notAllowed) return
        scope.launch { runCatching { connection() } }
    }

    fun disconnect() {
        retry?.cancel()
        conn?.close(); conn = null
        if (entry != null) _status.value = LinkStatus.OFFLINE
    }

    private suspend fun connection(): AdbConnection = lock.withLock {
        conn?.takeIf { it.alive }?.let { return it }
        val e = entry ?: throw NotSetUpException("The Fire TV")
        _status.value = LinkStatus.CONNECTING
        val c = try {
            open(e.ip)
        } catch (na: AdbNotAllowedException) {
            // The router may have given this address to another Fire TV: look for ours before asking you to approve.
            val moved = relocate().ip
            if (moved != null) try { open(moved) } catch (io: IOException) { _isOn.value = false; fail(io.message); throw io }
            else {
                notAllowed = true
                fail("It no longer allows this phone")
                throw IOException("${e.name}'s Fire TV no longer allows this phone. In Settings > Rooms > ${e.name}, tap Approve again.", na)
            }
        } catch (io: IOException) {
            // The router may have given it a new address: look for it by its serial number.
            val search = relocate()
            val moved = search.ip
            if (moved == null) {
                _isOn.value = false
                val why = whyUnreachable(AdbFault.of(io), e.ip, search.refusedBy)
                note("can't reach it at ${e.ip}: ${io.message}; others with ADB that don't know this phone: ${search.refusedBy.ifEmpty { listOf("none") }}")
                whyOffline = why
                fail(io.message)
                throw IOException(why, io)
            }
            try { open(moved) } catch (io2: IOException) { _isOn.value = false; fail(io2.message); throw io2 }
        }
        conn = c
        note("connected to ${entry?.ip}")
        notAllowed = false
        backoffMs = 3000L
        lastError = null
        whyOffline = null
        lastSearch = null
        _status.value = LinkStatus.CONNECTED
        c
    }

    private suspend fun open(ip: String): AdbConnection {
        val c = AdbConnection(ip, prefs.adbKey)
        c.onClosed = { onClosed(c) }
        try {
            // Never prompt here: an "Allow" box popping up on a TV out of nowhere is only for setup.
            withContext(Dispatchers.IO) { c.connect(timeoutMs = 3500, allowPrompt = false) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Whoever asked stopped waiting: don't leave a connection open on the Fire TV that nobody uses.
            c.close()
            throw e
        }
        return c
    }

    private fun fail(why: String?) {
        lastError = why
        _status.value = LinkStatus.OFFLINE
    }

    private fun onClosed(c: AdbConnection) {
        if (c !== conn) return
        conn = null
        fail(c.lastError ?: "Connection closed")
        note("connection dropped: ${c.lastError ?: "closed by the Fire TV"}")
        // Come back on our own while someone is using the app; never hammer the device.
        if (wanted() && entry != null && !notAllowed && retry?.isActive != true) retry = scope.launch {
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
            runCatching { connection() }
        }
    }

    /**
     * Finds the Fire TV again after the router hands it a new address: anything on the Wi-Fi with
     * ADB open that already knows this phone's key (no prompt is ever shown) and has the same serial.
     */
    private suspend fun relocate(): Search {
        val e = entry ?: return Search(null)
        val serial = e.serial ?: return Search(null)
        // Retries come every few seconds while it's away; looking through the whole Wi-Fi that often is too much.
        lastSearch?.takeIf { System.currentTimeMillis() - searchedAt < 45_000 }?.let { return it }
        val refusedBy = mutableListOf<String>()
        val hosts = runCatching { discovery.scanPort(5555) }.getOrDefault(emptyList()).filter { it != e.ip }
        for (h in hosts) {
            val s = withContext(Dispatchers.IO) {
                runCatching { AdbConnection(h, prefs.adbKey).use { c -> c.connect(2500, allowPrompt = false); c.shell("getprop ro.serialno", 3000).trim() } }
                    .onFailure { if (it is AdbNotAllowedException) refusedBy += h }.getOrNull()
            }
            if (s == serial) {
                prefs.updateTv(e.id) { it.copy(ip = h) }
                entry = e.copy(ip = h)
                return Search(h)
            }
        }
        return Search(null, refusedBy).also { lastSearch = it; searchedAt = System.currentTimeMillis() }
    }

    /** The last search that didn't find it, and when (see [relocate]). */
    @Volatile private var lastSearch: Search? = null
    @Volatile private var searchedAt = 0L

    /** Where the Fire TV was found ([ip]), or else the addresses with ADB on that don't know this phone. */
    private class Search(val ip: String?, val refusedBy: List<String> = emptyList())

    /**
     * Runs [command] on the connection; if that connection turns out dead, once more on a fresh one.
     * A connection can die without closing (the Fire TV dozing behind its screensaver, or the Wi-Fi
     * dropping it): then every command just times out. So when one doesn't answer, a quick echo
     * tells a slow device from a dead link, and a dead link is dropped for a fresh one.
     */
    suspend fun shell(command: String, timeoutMs: Long = 10_000): String {
        val c = connection()
        return try {
            withContext(Dispatchers.IO) { c.shell(command, timeoutMs) }
        } catch (e: IOException) {
            if (c.alive) {
                val answers = withContext(Dispatchers.IO) { runCatching { c.shell("echo ok", 2500) }.isSuccess }
                if (answers) throw e // the device answered badly; the connection itself is fine
                note("connection stopped answering; opening a fresh one")
                drop(c)
            }
            val fresh = connection()
            withContext(Dispatchers.IO) { fresh.shell(command, timeoutMs) }
        }
    }

    /** Forgets a connection that has gone quiet, so the next command opens a fresh one. */
    private fun drop(c: AdbConnection) {
        if (conn === c) conn = null
        c.close()
    }

    // ------------------------------------------------------------------ keys

    /**
     * Key presses wait in line and go out together: each `input` call takes the Fire TV a
     * moment, so presses made meanwhile are sent as one batch, in order.
     */
    private class KeyPress(val code: Int, val done: CompletableDeferred<Unit> = CompletableDeferred())
    private val keys = Channel<KeyPress>(Channel.UNLIMITED)

    /** When keys last went through, to know whether the screensaver may have come on since. */
    @Volatile private var lastKeysAt = 0L
    /** The last look at the Fire TV ([refresh]) found its screensaver up. */
    @Volatile private var sawScreensaver = false

    /**
     * The screensaver may be up: the last look saw it, or nothing has been pressed for a while
     * (the Fire TV's shortest screensaver wait is 5 minutes; checking after 45 seconds keeps a
     * burst of presses fast while never missing it).
     */
    private fun mayBeDreaming() = sawScreensaver || System.currentTimeMillis() - lastKeysAt > 45_000

    init {
        scope.launch {
            for (first in keys) {
                if (pressFast(first.code)) { first.done.complete(Unit); continue }
                val batch = mutableListOf(first)
                while (batch.size < 12) batch += keys.tryReceive().getOrNull() ?: break
                val codes = batch.map { it.code }
                // The screensaver swallows the first key, so a press would seem to do nothing: wake it first.
                val wake = codes.any { it !in FireTv.passThroughKeys } && mayBeDreaming()
                val cmd = (if (wake) FireTv.wakeIfDreamingCommand() else "") + FireTv.keyCommand(codes)
                val r = runCatching { shell(cmd) }
                r.getOrNull()?.let { out ->
                    lastKeysAt = System.currentTimeMillis()
                    if (wake) { sawScreensaver = false; _screensaver.value = false }
                    if (out.contains(FireTv.WOKE_MARK)) note("screensaver was on: woke the Fire TV, then sent keys $codes")
                }
                batch.forEach { p -> r.exceptionOrNull()?.let { p.done.completeExceptionally(it) } ?: p.done.complete(Unit) }
            }
        }
    }

    /**
     * Wakes the Fire TV if its screensaver is up. An app opened under the screensaver stays
     * hidden behind it, so this runs before launches (after a [refresh]).
     */
    private suspend fun wakeFromScreensaver() {
        if (!sawScreensaver) return
        val out = runCatching { shell(FireTv.wakeIfDreamingCommand().trimEnd().removeSuffix(";"), 5000) }.getOrNull() ?: return
        sawScreensaver = false
        lastKeysAt = System.currentTimeMillis()
        if (out.contains(FireTv.WOKE_MARK)) note("screensaver was on: woke the Fire TV before opening")
    }

    // ---------------------------------------------------------- fast presses

    /** The Fire TV's own remote service, once paired with a PIN: far quicker than ADB for the keys it has. */
    private class Fast(val ip: String, val token: String) {
        val client = FireRemoteClient(ip, token)
        /** Not worth trying before this (it's starting up, or just failed): presses go over ADB meanwhile. */
        @Volatile var restUntil = 0L
        @Volatile var checkedAt = 0L
        /** How long until the next check: longer each time the service doesn't come up, so a Fire TV without it isn't asked over and over. */
        @Volatile var waitMs = 10_000L
    }
    @Volatile private var fastNow: Fast? = null
    private fun fast(): Fast? {
        val e = entry ?: return null
        val token = e.remoteToken ?: return null
        return fastNow?.takeIf { it.ip == e.ip && it.token == token } ?: Fast(e.ip, token).also { fastNow = it }
    }

    /** When [refresh] last read the Fire TV's state, screensaver included. */
    @Volatile private var lookedAt = 0L

    /**
     * Presses [code] through the Fire TV's own remote service. False when it has to go over ADB:
     * not paired, a key the service doesn't have, the Fire TV asleep or on its screensaver (which
     * swallows a key, so ADB wakes it first), or the service didn't take the press.
     */
    private suspend fun pressFast(code: Int): Boolean {
        val action = FireRemoteClient.actionFor(code) ?: return false
        val f = fast() ?: return false
        val now = System.currentTimeMillis()
        if (_isOn.value != true || now < f.restUntil) return false
        if (sawScreensaver || (now - lastKeysAt > 45_000 && now - lookedAt > 20_000)) return false
        return try {
            f.client.press(action)
            lastKeysAt = System.currentTimeMillis()
            true
        } catch (e: FireRemoteNotPairedException) {
            note("remote service: wants a new PIN; pressing over ADB")
            f.restUntil = now + 10 * 60_000L
            false
        } catch (e: FireRemoteNotSentException) {
            note("remote service: ${e.message} Pressing over ADB")
            f.restUntil = System.currentTimeMillis() + 2000
            if (f.waitMs <= 20_000L) f.checkedAt = 0L
            warmFast()
            false
        } catch (e: IOException) {
            // It may have taken the press: sending it again could press twice.
            note("remote service: no answer to $action (${e.message})")
            f.restUntil = System.currentTimeMillis() + 2000
            true
        }
    }

    /** Keeps the remote service started and connected while the Fire TV is on, so a press goes straight out. */
    private fun warmFast() {
        val f = fast() ?: return
        val now = System.currentTimeMillis()
        // Starting the service could turn on a sleeping Fire TV, so only when it's known to be on.
        if (_isOn.value != true || now - f.checkedAt < f.waitMs) return
        f.checkedAt = now
        scope.launch {
            if (f.client.ready()) f.waitMs = 10_000L
            else { f.waitMs = (f.waitMs * 2).coerceAtMost(10 * 60_000L); f.client.start() }
        }
    }

    /** Shows a PIN on the Fire TV at [ip], for its own remote service. */
    suspend fun showRemotePin(ip: String) {
        val c = FireRemoteClient(ip)
        if (!c.ready()) {
            c.start()
            // The service takes a moment to come up.
            for (i in 1..8) { delay(700); if (c.ready()) break }
        }
        c.showPin("TV Remote")
    }

    /** Checks the PIN typed; returns the token to save. */
    suspend fun checkRemotePin(ip: String, pin: String): String = FireRemoteClient(ip).verifyPin(pin)

    suspend fun key(code: Int) {
        val p = KeyPress(code)
        keys.send(p)
        p.done.await()
    }

    // ---------------------------------------------------------------- state

    /** Reads whether it's awake and the app in front. */
    suspend fun refresh(): Boolean? {
        if (entry == null) return null
        val st = runCatching { FireTv.parseState(shell(FireTv.STATE_COMMAND, 5000)) }.getOrElse {
            return _isOn.value
        }
        st.awake?.let { _isOn.value = it }
        if (st.awake != null) { lookedAt = System.currentTimeMillis(); sawScreensaver = st.dreaming; _screensaver.value = st.awake == true && st.dreaming }
        warmFast()
        frontPackage = st.app
        frontActivity = st.activity
        _app.value = st.app?.let { FireTv.appName(it) }
        return _isOn.value
    }

    /** What's playing or paused, from the Fire TV's media sessions. */
    suspend fun playing(): FireTvPlaying? {
        if (entry == null || _isOn.value == false || conn?.alive != true) return null
        val out = runCatching { shell(FireTv.PLAYING_COMMAND, 4000) }.getOrNull() ?: return null
        return FireTv.parsePlaying(out, frontPackage)
    }

    @Volatile private var installed: Set<String>? = null
    @Volatile private var installedAt = 0L

    /** Installed packages (cached for 10 minutes). */
    suspend fun packages(refresh: Boolean = false): Set<String> {
        installed?.takeIf { !refresh && System.currentTimeMillis() - installedAt < 600_000 }?.let { return it }
        val out = shell("pm list packages")
        return out.lineSequence().map { it.trim().removePrefix("package:") }.filter { it.isNotBlank() }.toSet()
            .also { installed = it; installedAt = System.currentTimeMillis() }
    }

    /** Apps someone would open (not system parts), as package to name. */
    suspend fun userApps(): Map<String, String> {
        val out = runCatching { shell("pm list packages -3") }.getOrDefault("")
        val third = out.lineSequence().map { it.trim().removePrefix("package:") }.filter { it.isNotBlank() }.toSet()
        val known = packages().filter { it in FireTv.names && !it.startsWith("com.amazon.tv.") }
        return (third + known).associateWith { FireTv.appName(it) }
    }

    /**
     * The installed packages for a service ("netflix"), most likely first. Hulu is Disney+.
     * Prime Video is found by asking the Fire TV what it has, since its package differs
     * between Fire OS versions.
     */
    suspend fun packagesFor(serviceId: String): List<String> {
        val id = if (serviceId == "hulu") "disney" else serviceId
        val candidates = FireTv.packages[id] ?: return emptyList()
        suspend fun pick(have: Set<String>): List<String> {
            val known = candidates.filter { it in have }
            val found = if (id == "prime") have.filter { FireTv.looksLikePrime(it) && it !in known }.sorted() else emptyList()
            return known + found
        }
        val have = runCatching { packages() }.getOrNull() ?: return candidates
        return pick(have).ifEmpty { runCatching { packages(refresh = true) }.getOrNull()?.let { pick(it) }.orEmpty() }
    }

    /** The installed package for a service, if any (the first of [packagesFor]). */
    suspend fun packageFor(serviceId: String): String? = packagesFor(serviceId).firstOrNull()

    /** Opens a service's app, trying each of its packages ([packagesFor]) until one comes on screen. Returns that package. */
    suspend fun launchService(serviceId: String): String {
        val pkgs = packagesFor(serviceId)
        note("open service $serviceId: packages ${pkgs.ifEmpty { listOf("none installed") }}")
        if (pkgs.isEmpty()) throw IOException("It isn't installed on the Fire TV")
        for (p in pkgs) if (tryLaunch(p)) return p
        throw IOException("${FireTv.appName(pkgs.first())} didn't open on the Fire TV. Settings > Rooms > Fire TV > Diagnostics shows what it answered.")
    }

    /**
     * Opens [pkg], trying each way to start it until something new comes on screen: its own
     * known entry points, then the launcher screens the Fire TV itself names for it, then monkey.
     */
    suspend fun launch(pkg: String) {
        if (!tryLaunch(pkg)) throw IOException("${FireTv.appName(pkg)} didn't open on the Fire TV. Settings > Rooms > Fire TV > Diagnostics shows what it answered.")
    }

    private suspend fun tryLaunch(pkg: String): Boolean {
        runCatching { refresh() }
        wakeFromScreensaver()
        val before = frontActivity
        val resolved = tracked(FireTv.resolveLauncherCommand(pkg))?.let { FireTv.parseComponents(it) }.orEmpty()
        val cmds = (if (pkg == FireTv.PRIME) FireTv.PRIME_ACTIVITIES.map { "am start -n $it" } else emptyList()) +
            resolved.map { "am start -n $it" } + FireTv.launchCommands(pkg).filterNot { it.startsWith("am start -n ") }
        for (cmd in cmds.distinct()) {
            val out = tracked(cmd) ?: continue
            if (FireTv.failed(out)) continue
            if (cameToFront(pkg, before)) return true
        }
        return false
    }

    /** Opens [url] in [pkg]; false if the app wouldn't take it (then the caller opens the app instead). */
    suspend fun openLink(url: String, pkg: String?): Boolean {
        runCatching { refresh() }
        wakeFromScreensaver()
        val before = frontActivity
        if (pkg == null) {
            val out = tracked(FireTv.viewCommand(url, null)) ?: return false
            return !FireTv.failed(out)
        }
        // Ask the Fire TV which screen of the app takes each form of the link, and send it there;
        // then the app's own handling (-p), then known entry points.
        for (u in FireTv.linkVariants(url)) {
            val handlers = tracked(FireTv.resolveViewCommand(u, pkg))?.let { FireTv.parseComponents(it) }.orEmpty()
                .filter { it.startsWith("$pkg/") }
            val cmds = handlers.map { "am start -a android.intent.action.VIEW -d ${AdbConnection.quote(u)} -n $it" } +
                (if (handlers.isEmpty()) emptyList() else FireTv.viewCommands(u, pkg))
            for (cmd in cmds.distinct()) {
                val out = tracked(cmd) ?: continue
                if (FireTv.failed(out)) continue
                if (cameToFront(pkg, before)) return true
            }
        }
        // No screen claims any form: hand each form to the app and let it decide.
        for (cmd in FireTv.linkVariants(url).flatMap { FireTv.viewCommands(it, pkg) }.distinct()) {
            val out = tracked(cmd) ?: continue
            if (FireTv.failed(out)) continue
            if (cameToFront(pkg, before)) return true
        }
        return false
    }

    /**
     * Waits up to [timeoutMs] for [pkg] to be on screen, or for any other new screen than
     * [before] (some apps, like Prime Video on older Fire OS, show under another package).
     */
    private suspend fun cameToFront(pkg: String, before: String? = null, timeoutMs: Long = 6000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            delay(600)
            refresh()
            if (frontPackage == pkg) { note("on screen: $frontActivity"); return true }
            val now = frontActivity
            if (before != null && now != null && now != before && !now.startsWith("com.amazon.tv.launcher/")) { note("on screen: $now"); return true }
        }
        note("nothing new on screen (still $frontActivity)")
        return false
    }

    /** Asks the Fire TV everything relevant to opening Prime Video (for Settings > Diagnostics). */
    suspend fun primeCheck(): String {
        note("--- Prime Video check ---")
        tracked("getprop ro.build.version.release; getprop ro.product.model; getprop ro.build.version.name")
        val all = runCatching { packages(refresh = true) }.getOrDefault(emptySet())
        note("prime-like packages: " + all.filter { FireTv.looksLikePrime(it) }.sorted())
        for (p in all.filter { FireTv.looksLikePrime(it) }.sorted()) {
            tracked(FireTv.resolveLauncherCommand(p))
            tracked("dumpsys package ${AdbConnection.quote(p)} | grep -E -B3 -A12 'android.intent.action.VIEW' | grep -E 'Activity|Scheme|Authority|Path|VIEW' | head -60")
        }
        tracked(FireTv.STATE_COMMAND)
        // What's on screen now, as text, to see whether a title page opened or just Prime's home.
        tracked("uiautomator dump /sdcard/tvremote-ui.xml >/dev/null 2>&1; grep -o 'text=\"[^\"]\\+\"' /sdcard/tvremote-ui.xml | head -25; rm -f /sdcard/tvremote-ui.xml")
        return diagnostics()
    }

    // ------------------------------------------------------------------ SmartTv

    override suspend fun press(button: AtvButton) = key(keyFor(button))

    override suspend fun longPress(button: AtvButton) {
        if (button == AtvButton.HOME) { key(FtvKey.SETTINGS); return }
        shell(FireTv.longPressCommand(keyFor(button)))
    }

    override suspend fun tvKey(samsungKey: String) {
        when (samsungKey) {
            "KEY_VOLUP" -> volumeStep(true)
            "KEY_VOLDOWN" -> volumeStep(false)
            "KEY_MUTE" -> mute()
            "KEY_POWER" -> if (refresh() == false) powerOn() else powerOff()
            else -> keyForSamsung(samsungKey)?.let { key(it) }
        }
    }

    override suspend fun volumeStep(up: Boolean) {
        if (entry?.cecVolume == false) throw IOException(VOLUME_OFF)
        key(if (up) FtvKey.VOLUME_UP else FtvKey.VOLUME_DOWN)
    }

    override suspend fun mute() {
        if (entry?.cecVolume == false) throw IOException(VOLUME_OFF)
        key(FtvKey.VOLUME_MUTE)
    }

    /** The Fire TV can't change the TV's input; its home screen is the only place to go. */
    override suspend fun goTo(input: String) { if (input == ROKU_HOME) key(FtvKey.HOME) }

    override suspend fun powerOn() {
        val e = entry ?: throw NotSetUpException("The Fire TV")
        try { connection() } catch (io: IOException) {
            if (notAllowed) throw io
            throw IOException(whyOffline ?: "The Fire TV in ${e.name} isn't answering. Check that it's plugged in (not into the TV's USB port) and on Wi-Fi.", io)
        }
        // Waking the Fire TV turns the TV on and switches it to the Fire TV over HDMI-CEC.
        key(FtvKey.WAKEUP)
    }

    /** A Fire TV Stick or Cube sees only itself; a TV with Fire TV built in is its own screen. */
    override val cantSeeTv: Boolean get() = entry?.model.let { m -> m.isNullOrBlank() || FireTv.modelName(m).let { "Stick" in it || "Cube" in it } }

    /** Awake already, waking it does nothing: by hand it's put to sleep first, so it calls the TV again. */
    override suspend fun wakeAgain(byHand: Boolean) {
        if (byHand) { key(FtvKey.SLEEP); delay(2000) }
        powerOn()
    }

    /** Opening the connection searches by itself; the last search doesn't stand in for this one. */
    override suspend fun look(thorough: Boolean): Boolean {
        lastSearch = null
        if (conn?.alive != true) runCatching { connection() }
        refresh()
        return _status.value == LinkStatus.CONNECTED
    }

    override suspend fun powerOff() {
        // Some Fire TVs only tell the TV to turn off when the power key is used; the setup test finds out.
        key(entry?.offKey ?: FtvKey.SLEEP)
    }

    override suspend fun refreshPower(): Boolean? = refresh()

    override suspend fun waitUntilOn(timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (refresh() == true) return true
            delay(700)
        }
        return false
    }

    override suspend fun typeText(text: String) {
        val cmd = FireTv.textCommand(text) ?: return
        shell(cmd)
    }

    override suspend fun playPause() = key(FtvKey.MEDIA_PLAY_PAUSE)
    override suspend fun skip(forward: Boolean) = key(if (forward) FtvKey.MEDIA_FAST_FORWARD else FtvKey.MEDIA_REWIND)
    override suspend fun refreshState() { refresh() }

    companion object {
        /** Why the Fire TV at [ip] can't be reached, and what to do about it. The pad shows at most 4 lines: keep each under 150 characters. */
        internal fun whyUnreachable(fault: AdbFault, ip: String, refusedBy: List<String>): String = when {
            refusedBy.isNotEmpty() -> "A Fire TV at ${refusedBy.first()} doesn't know this phone. If it's this one, run Setup guide in Settings > Rooms > Advanced."
            fault == AdbFault.REFUSED -> "ADB debugging is off at $ip. On the Fire TV: Settings > My Fire TV > Developer options, then turn on ADB debugging."
            fault == AdbFault.STUCK -> "It's on the Wi-Fi, but it isn't taking the connection. Restart it: Settings > My Fire TV > Restart."
            else -> "Nothing answered at $ip. Check that the Fire TV is on this phone's Wi-Fi, then restart it: Settings > My Fire TV > Restart."
        }

        const val VOLUME_OFF = "This TV doesn't take volume from the Fire TV, so use the TV's own remote for volume. " +
            "You can test it again in Settings > Rooms."

        /** The Fire TV key that does what [button] does on the Siri remote. */
        fun keyFor(button: AtvButton): Int = when (button) {
            AtvButton.UP -> FtvKey.DPAD_UP
            AtvButton.DOWN -> FtvKey.DPAD_DOWN
            AtvButton.LEFT -> FtvKey.DPAD_LEFT
            AtvButton.RIGHT -> FtvKey.DPAD_RIGHT
            AtvButton.SELECT -> FtvKey.DPAD_CENTER
            AtvButton.MENU -> FtvKey.BACK
            AtvButton.HOME, AtvButton.SCREENSAVER -> FtvKey.HOME
            AtvButton.PLAY_PAUSE -> FtvKey.MEDIA_PLAY_PAUSE
            AtvButton.VOLUME_UP -> FtvKey.VOLUME_UP
            AtvButton.VOLUME_DOWN -> FtvKey.VOLUME_DOWN
            AtvButton.CHANNEL_UP -> FtvKey.MEDIA_NEXT
            AtvButton.CHANNEL_DOWN -> FtvKey.MEDIA_PREVIOUS
            AtvButton.SIRI -> FtvKey.SEARCH
            AtvButton.SLEEP -> FtvKey.SLEEP
            AtvButton.WAKE -> FtvKey.WAKEUP
            AtvButton.GUIDE -> FtvKey.MENU
            AtvButton.PAGE_UP -> FtvKey.MEDIA_REWIND
            AtvButton.PAGE_DOWN -> FtvKey.MEDIA_FAST_FORWARD
        }

        /** Samsung remote key names (used by the TV remote page) to Fire TV keys. */
        fun keyForSamsung(key: String): Int? = when (key) {
            "KEY_UP" -> FtvKey.DPAD_UP; "KEY_DOWN" -> FtvKey.DPAD_DOWN
            "KEY_LEFT" -> FtvKey.DPAD_LEFT; "KEY_RIGHT" -> FtvKey.DPAD_RIGHT
            "KEY_ENTER" -> FtvKey.DPAD_CENTER; "KEY_RETURN" -> FtvKey.BACK
            "KEY_EXIT", "KEY_HOME" -> FtvKey.HOME; "KEY_MENU" -> FtvKey.MENU
            "KEY_PLAY", "KEY_PAUSE" -> FtvKey.MEDIA_PLAY_PAUSE
            "KEY_REWIND" -> FtvKey.MEDIA_REWIND; "KEY_FF" -> FtvKey.MEDIA_FAST_FORWARD
            "KEY_VOLUP" -> FtvKey.VOLUME_UP; "KEY_VOLDOWN" -> FtvKey.VOLUME_DOWN; "KEY_MUTE" -> FtvKey.VOLUME_MUTE
            "KEY_POWER" -> FtvKey.SLEEP
            else -> null
        }
    }
}
