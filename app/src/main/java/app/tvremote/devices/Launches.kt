package app.tvremote.devices

import app.tvremote.core.atv.AtvButton
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * What happens after Play, the same on every device: the app moves to the Remote tab, and the
 * Starting card there follows the launch until the title plays. Each device only answers two
 * questions ([probe]): is the app on screen, and has something started playing since the link
 * was sent. The card shows the one action that fits what the device reports:
 *  - playing: the card goes away and the Now Playing strip takes over;
 *  - the app is open but nothing plays: Press Play (pressed for you where it has learned that
 *    this app lands on its title page on this device);
 *  - a profile picker dropped the link: after you pick a profile, the link is sent once more;
 *  - search help (apps that can't take links): its steps, with the remote right below;
 *  - the app never opened: Try again.
 * Which link each app gets stays in the device's own play path (DeviceHub.watch*).
 */
class Launches(private val hub: DeviceHub) {

    /** Where the launch is supposed to land. */
    enum class Landing {
        /** The title's own page or its playback (a title link, the Apple TV app's page). */
        TITLE,
        /** Just the app: the link didn't work, so you find the title yourself. */
        APP,
        /** The app, with the search helper typing the title. */
        SEARCH,
    }

    enum class Stage { STARTING, WATCHING, TITLE_PAGE, AUTO_PLAY, CHECKING, PLAYING, NOT_OPENED }

    /** What to look for on the device to tell the app opened: the app's id there. */
    data class Target(
        /** Roku channel id, Fire TV package, or the app's name as the Google TV reports it. */
        val appId: String? = null,
    )

    data class Launch(
        val id: Long,
        val title: String,
        val service: String,
        val stage: Stage,
        val status: String,
        val landing: Landing = Landing.TITLE,
        val poster: String? = null,
        /** Seconds left before Play is pressed for you. */
        val countdown: Int? = null,
        /** True when this device can't see playback start (Google TV): the card can only offer Play. */
        val blind: Boolean = false,
        val canOpenAgain: Boolean = false,
        val canSearch: Boolean = false,
    )

    private val _launch = MutableStateFlow<Launch?>(null)
    val launch: StateFlow<Launch?> = _launch

    private val _started = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    /** A launch just began: the app moves to the Remote tab (if that's turned on). */
    val started: SharedFlow<Unit> = _started

    private var watcher: Job? = null
    private var countdownJob: Job? = null
    private var nextId = 1L

    // The launch in progress (only touched for the current id).
    @Volatile private var serviceId = ""
    @Volatile private var deviceKey = ""
    @Volatile private var target = Target()
    @Volatile private var sentAt = 0L
    @Volatile private var again: (suspend () -> Unit)? = null
    @Volatile private var search: (() -> Unit)? = null
    @Volatile private var lastSelectAt = 0L
    @Volatile private var handsOff = false
    @Volatile private var mayPress = true
    @Volatile private var selectStage: Stage? = null
    @Volatile private var touchedAt = 0L
    @Volatile private var resent = false
    @Volatile private var autoPressedAt = 0L
    @Volatile private var coldStart = false
    @Volatile private var coldResent = false
    /** When the link first went (a resend doesn't reset it): launch times are measured from here. */
    @Volatile private var firstSentAt = 0L

    private fun update(id: Long, change: (Launch) -> Launch) {
        val cur = _launch.value ?: return
        if (cur.id == id) _launch.value = change(cur)
    }

    private val current: Long get() = _launch.value?.id ?: -1

    /** The last thing Play sent, and where: Now Playing's stand-in for apps that name nothing. */
    data class Recent(
        val title: String, val service: String, val room: String, val at: Long, val poster: String?,
        /** The app's id on the device it went to (Roku channel id), once the link is sent. */
        val appId: String? = null,
        /** Exactly what Play sent (the app and its link), so a move to another room can send it again. */
        val option: app.tvremote.core.search.WatchOption? = null,
        /** The episode's season and number, when Play sent one episode of a show. */
        val ep: Pair<Int, Int>? = null,
        val series: Boolean? = null,
    )

    @Volatile var recent: Recent? = null
        private set

    /** Play was tapped (or, [quiet], a shuffle moved on by itself: you stay on the page you're on): the card appears right away while the devices wake and the link is found. */
    fun begin(title: String, service: String, serviceId: String, poster: String?, quiet: Boolean = false): Long {
        watcher?.cancel(); countdownJob?.cancel()
        val id = nextId++
        this.serviceId = serviceId
        deviceKey = hub.launchDeviceKey()
        target = Target(); sentAt = 0; again = null; search = null
        lastSelectAt = 0; selectStage = null; touchedAt = 0; resent = false; autoPressedAt = 0
        coldStart = false; coldResent = false
        _launch.value = Launch(id, title, service, Stage.STARTING, "Opening $service…", poster = poster)
        recent = Recent(title, service, hub.activeTvId.value, System.currentTimeMillis(), poster)
        if (!quiet) _started.tryEmit(Unit)
        return id
    }

    /** Shows [l] as the card as it is (tests: a launch at any stage without a TV). */
    internal fun showForTest(l: Launch?) { _launch.value = l }

    /** What [begin]'s launch is sending, for [Recent]: noted by [DeviceHub.watch]. */
    fun noteSent(id: Long, option: app.tvremote.core.search.WatchOption, series: Boolean?, ep: Pair<Int, Int>?) {
        if (id != current) return
        recent = recent?.copy(option = option, series = series, ep = ep)
    }

    /** A step before the app opens ("Turning on the TV…"). False when no launch is showing. */
    fun status(text: String): Boolean {
        val l = _launch.value ?: return false
        if (l.stage != Stage.STARTING) return false
        _launch.value = l.copy(status = text)
        return true
    }

    /** The launch failed before reaching the TV: the error shows as a message, the card goes. */
    fun failed(id: Long) { if (current == id) dismiss() }

    /**
     * The link (or the app) went to the TV. [again] sends the same link once more; [search] starts
     * the search helper for links that may not land on the title. [coldStart]: the app wasn't on
     * screen when the link went, and this device's apps can drop a link while starting up, so once
     * the app is up and nothing plays, the link is sent once more by itself. [handsOff]: the link
     * went to the Apple TV app's page, whose Play button starts the title in its own app: Play is
     * pressed there for you from the first time. [mayPress]: false for a title you'd pay for, where
     * a press could be on a Buy or Subscribe button, so it's always yours.
     */
    fun sent(
        id: Long, landing: Landing, target: Target = Target(), serviceKey: String = serviceId,
        again: (suspend () -> Unit)? = null, search: (() -> Unit)? = null, sentAtMs: Long = System.currentTimeMillis(),
        coldStart: Boolean = false, handsOff: Boolean = false, mayPress: Boolean = true,
    ) {
        if (current != id) return
        target.appId?.let { app -> recent = recent?.copy(appId = app) }
        this.coldStart = coldStart && again != null && landing == Landing.TITLE
        this.target = target; this.again = again; this.search = search; sentAt = sentAtMs; firstSentAt = sentAtMs
        serviceId = serviceKey
        this.handsOff = handsOff; this.mayPress = mayPress
        val blind = !hub.launchCanSeePlaying()
        update(id) {
            it.copy(
                stage = Stage.WATCHING, landing = landing, blind = blind,
                status = when (landing) {
                    Landing.TITLE -> "Opening in ${it.service}…"
                    Landing.APP -> "Opened ${it.service}. Find the title with the remote."
                    Landing.SEARCH -> "Opened ${it.service}."
                },
                canOpenAgain = false, canSearch = false,
            )
        }
        watcher?.cancel()
        watcher = hub.scope.launch { watch(id, landing, blind) }
    }

    fun dismiss() {
        watcher?.cancel(); countdownJob?.cancel()
        _launch.value = null
    }

    /** The card's Press Play: Select on the device, which starts the title from its page. */
    fun pressPlay() {
        val l = _launch.value ?: return
        countdownJob?.cancel()
        noteSelect(l.stage.let { if (it == Stage.AUTO_PLAY) Stage.TITLE_PAGE else it })
        update(l.id) { it.copy(stage = Stage.CHECKING, countdown = null, status = "Pressing Play…") }
        hub.press(AtvButton.SELECT, fromLaunch = true)
        // A device that can't see playback can't confirm it either: the card steps aside.
        if (l.blind) hub.scope.launch { delay(2500); if (current == l.id) dismiss() }
    }

    fun openAgain() {
        val l = _launch.value ?: return
        val a = again ?: return
        resent = true
        sentAt = System.currentTimeMillis()
        update(l.id) { it.copy(stage = Stage.WATCHING, status = "Opening in ${it.service} again…", canOpenAgain = false) }
        hub.act { runCatching { a() }.onFailure { hub.report(it) } }
    }

    fun startSearch() {
        val l = _launch.value ?: return
        val s = search ?: return
        update(l.id) { it.copy(landing = Landing.SEARCH, stage = Stage.WATCHING, status = "Opened ${it.service}.", canSearch = false, canOpenAgain = false) }
        s()
        watcher?.cancel()
        watcher = hub.scope.launch { watch(l.id, Landing.SEARCH, l.blind) }
    }

    /** Any button pressed on the remote while a launch is showing. */
    fun onPress(button: AtvButton) {
        val l = _launch.value ?: return
        touchedAt = System.currentTimeMillis()
        if (l.stage == Stage.AUTO_PLAY) {
            // You took over: no automatic press this time.
            countdownJob?.cancel()
            update(l.id) { it.copy(stage = Stage.TITLE_PAGE, countdown = null, status = titlePageText(it)) }
        }
        if (button == AtvButton.SELECT || button == AtvButton.PLAY_PAUSE) noteSelect(_launch.value?.stage ?: l.stage)
    }

    private fun noteSelect(stage: Stage) {
        lastSelectAt = System.currentTimeMillis()
        selectStage = stage
    }

    private fun titlePageText(l: Launch) =
        if (l.blind) "If it didn't start, press Play." else "Not playing yet. Press Play, or pick your profile if ${l.service} asks."

    /** Stops the Play countdown; you'll press it yourself. */
    fun cancelAuto() {
        val l = _launch.value ?: return
        if (l.stage != Stage.AUTO_PLAY) return
        touchedAt = System.currentTimeMillis()
        countdownJob?.cancel()
        update(l.id) { it.copy(stage = Stage.TITLE_PAGE, countdown = null, status = titlePageText(it)) }
    }

    private val learnKey get() = "$deviceKey|$serviceId"

    /** Netflix (and any app on its profile screen) must never get a blind Select. */
    private val mayAutoPress get() = serviceId != "netflix" && mayPress

    /** How long a press may take to start the title: longer when it has to open another app first. */
    private val pressMs get() = if (handsOff) 60_000L else 15_000L

    /**
     * How long to wait before deciding nothing will start by itself: what this app has taken to
     * start on this device before, with room to spare. Null until it has been seen once.
     */
    private fun patienceMs(): Long? = hub.prefs.launchMs(learnKey)?.let { (it * 1.4).toLong() + 3_000 }?.coerceAtMost(60_000)

    /** Playback started with nothing pressed: remember how long it took, or that a resend did it. */
    private fun learnSelfStart(now: Long) {
        if (lastSelectAt >= firstSentAt || autoPressedAt > 0 || resent) return
        if (coldResent) { hub.prefs.setResendNeeded(learnKey, true); return }
        val took = (now - firstSentAt).toInt()
        val old = hub.prefs.launchMs(learnKey)
        // Leans on the slower runs, so one quick start doesn't make the card impatient again.
        hub.prefs.setLaunchMs(learnKey, if (old == null) took else maxOf((old * 2 + took) / 3, (old + took) / 2))
        if (coldStart) hub.prefs.setResendNeeded(learnKey, false)
    }

    private suspend fun watch(id: Long, landing: Landing, blind: Boolean) {
        val deadline = sentAt + if (landing == Landing.SEARCH) 180_000 else 120_000
        val patience = if (blind) null else patienceMs()
        val resendFast = hub.prefs.resendNeeded(learnKey)
        if (patience != null && landing == Landing.TITLE) update(id) {
            it.copy(status = "Starting ${it.service}. It usually takes about ${(patience - 3_000) / 1400 } s here.")
        }
        var openedAt = 0L
        var settledAt = 0L
        delay(1500)
        while (current == id && System.currentTimeMillis() < deadline) {
            val now = System.currentTimeMillis()
            val p = runCatching { hub.launchProbe(target, sentAt) }.getOrDefault(Probe(null, null)).let {
                // The last episode still playing isn't this one starting (and mustn't get a Select).
                if (it.playing == true && hub.shuffle.oldStillOn()) it.copy(playing = null) else it
            }
            val l = _launch.value ?: return
            if (p.playing == true) {
                if (landing == Landing.TITLE) learnSelfStart(now)
                // A press from the title page started it: next time Play is pressed for you.
                if (selectStage == Stage.TITLE_PAGE && now - lastSelectAt < pressMs && mayAutoPress && landing == Landing.TITLE) {
                    hub.prefs.setPressPlayLearned(learnKey, true)
                }
                // The search helper opened a result for you: if Now Playing names another title,
                // the helper stays to say so (with Back to results) and this card steps aside.
                if (landing == Landing.SEARCH && !hub.checkSearchPick(hub.assist.value?.text ?: l.title)) { _launch.value = null; return }
                hub.assistDismiss()
                update(id) { it.copy(stage = Stage.PLAYING, status = "Playing", countdown = null, canOpenAgain = false, canSearch = false) }
                delay(1800)
                if (current == id) _launch.value = null
                return
            }
            if (p.opened == true && openedAt == 0L) openedAt = now
            val sinceSent = now - sentAt
            val sinceSelect = now - lastSelectAt

            // Pressed Play for you and nothing started: forget it for this app and device.
            if (autoPressedAt > 0 && now - autoPressedAt > (if (handsOff) pressMs else 12_000L) && p.playing == false) {
                hub.prefs.setPressPlayLearned(learnKey, false)
                autoPressedAt = 0
            }

            // The app had to start up and may have dropped the link on the way (Disney+ on Fire TV
            // lands on its home screen): send it again once the app is up. Never while a slow app
            // may still be loading the title (Netflix on a slow stick takes 20 s or more): wait
            // as long as it usually takes, or 12 s the first time, unless this app is known to
            // need the resend.
            val coldWait = when {
                resendFast -> now - openedAt > 6_000
                patience != null -> now - openedAt > 6_000 && now - firstSentAt > patience
                else -> now - openedAt > 12_000
            }
            if (coldStart && !coldResent && p.opened == true && p.playing == false && coldWait && lastSelectAt < sentAt) {
                coldResent = true
                openAgain()
                resent = false // a profile pick afterwards still gets its one resend
                openedAt = 0
                delay(1500); continue
            }

            // You picked a profile (or pressed Select) and still nothing plays: the app dropped
            // the link while starting up, so send it once more.
            if (landing == Landing.TITLE && again != null && !resent && !blind && lastSelectAt > sentAt &&
                sinceSelect in 9_000L..30_000L && p.playing == false && autoPressedAt == 0L
            ) {
                openAgain()
                lastSelectAt = 0; selectStage = null; openedAt = 0; settledAt = 0
                delay(1500); continue
            }

            when (l.stage) {
                Stage.WATCHING -> {
                    // Search helper closed (Done or X): nothing left for the card to say.
                    if (landing == Landing.SEARCH && hub.assist.value == null) { _launch.value = null; return }
                    if (landing == Landing.TITLE) {
                        // A slow app gets as long as it usually takes before Play is offered.
                        val patient = patience == null || now - firstSentAt > patience
                        val settled = patient && when {
                            blind -> p.opened == true || sinceSent > 8_000
                            p.opened == true -> now - openedAt > 6_000
                            p.opened == false -> false
                            else -> sinceSent > 9_000
                        }
                        // A cold start that may still need its resend waits for it first.
                        val resendDue = coldStart && !coldResent && p.opened == true && lastSelectAt < sentAt
                        if (settled && !resendDue) {
                            settledAt = now
                            toTitlePage(id, p)
                        } else if (p.opened == false && sinceSent > 25_000) {
                            update(id) { it.copy(stage = Stage.NOT_OPENED, status = "${it.service} didn't open.", canOpenAgain = again != null) }
                        }
                    } else if (landing == Landing.APP && blind && sinceSent > 20_000) {
                        _launch.value = null; return
                    }
                }
                Stage.NOT_OPENED -> {
                    // It came up after all.
                    if (p.opened == true) { openedAt = now; update(id) { it.copy(stage = Stage.WATCHING, status = "Opening in ${it.service}…") } }
                }
                Stage.CHECKING -> {
                    // After a press: give it time to start, then go back to offering Play.
                    if (sinceSelect > (if (handsOff) 25_000L else 10_000L)) update(id) { it.copy(stage = Stage.TITLE_PAGE, status = titlePageText(it)) }
                }
                Stage.TITLE_PAGE -> {
                    // Offer the search fallback when a link may not have landed on the title.
                    if (search != null && !l.canSearch && now - settledAt > 4_000) update(id) { it.copy(canSearch = true) }
                    // A device that can't see playback: the offer stays a while, then the card goes.
                    if (blind && now - settledAt > 25_000 && now - touchedAt > 15_000) { _launch.value = null; return }
                }
                else -> Unit
            }
            delay(1500)
        }
        if (current == id && _launch.value?.stage != Stage.PLAYING) {
            // Left alone: the card steps aside. The search helper keeps its own timer.
            if (_launch.value?.landing != Landing.SEARCH || hub.assist.value == null) _launch.value = null
        }
    }

    private fun toTitlePage(id: Long, p: Probe) {
        val learned = hub.prefs.pressPlayLearned(learnKey, default = handsOff)
        val auto = learned && mayAutoPress && p.playing == false && touchedAt < sentAt
        update(id) { it.copy(stage = Stage.TITLE_PAGE, status = titlePageText(it), canOpenAgain = again != null) }
        if (!auto) return
        countdownJob?.cancel()
        countdownJob = hub.scope.launch {
            for (n in 3 downTo 1) {
                if (current != id) return@launch
                update(id) { it.copy(stage = Stage.AUTO_PLAY, countdown = n, status = "Pressing Play in $n…") }
                delay(1000)
            }
            if (current != id || _launch.value?.stage != Stage.AUTO_PLAY) return@launch
            autoPressedAt = System.currentTimeMillis()
            lastSelectAt = autoPressedAt; selectStage = null
            update(id) { it.copy(stage = Stage.CHECKING, countdown = null, status = "Pressing Play…") }
            hub.press(AtvButton.SELECT, fromLaunch = true)
        }
    }

    /** What the device says right now: null where it can't tell. */
    data class Probe(val opened: Boolean?, val playing: Boolean?)
}
