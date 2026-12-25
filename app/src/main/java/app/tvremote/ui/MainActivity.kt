package app.tvremote.ui

import androidx.compose.foundation.gestures.detectTapGestures
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.key
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import kotlinx.coroutines.launch
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import app.tvremote.TvRemoteApp
import app.tvremote.service.RemoteService
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_MY_SHOWS = 4
        const val TAB_REMOTE = 0
        /** A saved title's id: open its page (from a new-episode notification). */
        const val EXTRA_TITLE = "title"
        /** From the notification's Move: open the room sheet to move what's playing. */
        const val EXTRA_MOVE = "move"
        /** A home screen shortcut: go to this room's remote. */
        const val EXTRA_ROOM = "room"
        /** The Play next shortcut: this saved show's episode, played on the current room. */
        const val EXTRA_PLAY_SHOW = "playShow"
        const val EXTRA_PLAY_EPISODE = "playEpisode"
    }

    /** A title page asked for by a notification, opened once the screen is up. */
    private val pendingTitle = androidx.compose.runtime.mutableStateOf<String?>(null)

    /** A tab asked for by a notification, applied once the screen is up. */
    private val pendingTab = androidx.compose.runtime.mutableIntStateOf(-1)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getIntExtra(EXTRA_TAB, -1).takeIf { it >= 0 }?.let { pendingTab.intValue = it }
        intent.getStringExtra(EXTRA_TITLE)?.let { pendingTitle.value = it }
        if (intent.getBooleanExtra(EXTRA_MOVE, false)) MoveSheet.request.value = true
        fromShortcut(intent)
    }

    /** A home screen shortcut: switch to its room, or play the next episode (the Remote tab follows it). */
    private fun fromShortcut(intent: android.content.Intent?) {
        intent ?: return
        intent.getStringExtra(EXTRA_ROOM)?.let { id ->
            if (hub.allTvs().any { it.first == id }) hub.switchTo(id)
            pendingTab.intValue = TAB_REMOTE
        }
        val show = intent.getStringExtra(EXTRA_PLAY_SHOW)
        val ep = intent.getStringExtra(EXTRA_PLAY_EPISODE)
        if (show != null && ep != null) {
            sendBroadcast(
                android.content.Intent(this, app.tvremote.service.ActionReceiver::class.java)
                    .setAction(app.tvremote.service.ActionReceiver.PLAY_EPISODE)
                    .putExtra(app.tvremote.service.ActionReceiver.EXTRA_SHOW, show)
                    .putExtra(app.tvremote.service.ActionReceiver.EXTRA_EPISODE, ep),
            )
            pendingTab.intValue = TAB_REMOTE
        }
        // Handled once: rotating or coming back must not do it again.
        intent.removeExtra(EXTRA_ROOM); intent.removeExtra(EXTRA_PLAY_SHOW); intent.removeExtra(EXTRA_PLAY_EPISODE)
    }

    private val hub get() = (application as TvRemoteApp).hub
    private val prefs get() = (application as TvRemoteApp).prefs

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        app.tvremote.service.HomeNetwork.check(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestPermissions()
        intent?.getIntExtra(EXTRA_TAB, -1)?.takeIf { it >= 0 }?.let { pendingTab.intValue = it }
        intent?.getStringExtra(EXTRA_TITLE)?.let { pendingTitle.value = it }
        if (intent?.getBooleanExtra(EXTRA_MOVE, false) == true) MoveSheet.request.value = true
        if (savedInstanceState == null) fromShortcut(intent)
        if (prefs.setupDone && !prefs.batteryAsked) { prefs.batteryAsked = true; askToRunInBackground(this) }
        app.tvremote.service.HomeNetwork.check(this)

        setContent {
            TvRemoteTheme {
                val changes by prefs.changes.collectAsState()
                // Declared before the wizard so re-running setup from Settings returns to Settings.
                var tab by rememberSaveable { mutableIntStateOf(0) }
                // Pages open over the tabs (title pages and actor pages), newest last; Back pops one.
                var pages by remember { mutableStateOf<List<Page>>(emptyList()) }
                val detail = pages.lastOrNull()
                val rootView = androidx.compose.ui.platform.LocalView.current
                val motionOn = rememberMotionOn()
                fun openTitle(ref: TitleRef) {
                    // The poster that was tapped grows into the page's poster (TitleFlight).
                    if (motionOn && pages.isEmpty()) TitleFlight.open(ref.poster, androidx.compose.ui.geometry.Size(rootView.width.toFloat(), rootView.height.toFloat()))
                    pages = listOf(Page.Title(ref))
                }
                // Back from a title page to the list: its poster flies home to its slot.
                // (Not when the page closed because Play went to the Remote tab.)
                var lastTitle by remember { mutableStateOf<Pair<TitleRef, Int>?>(null) }
                LaunchedEffect(detail) {
                    val d = detail
                    val last = lastTitle
                    if (d == null && last != null && last.second == tab && motionOn) TitleFlight.close(last.first.poster)
                    lastTitle = if (d is Page.Title && pages.size == 1) d.ref to tab else if (d == null) null else lastTitle
                }
                fun openActor(person: app.tvremote.core.search.Person) {
                    // The face that was tapped flies to its place on their page (FaceFlight).
                    FaceFlight.open(person, motionOn)
                    TitleFlight.origin = androidx.compose.ui.graphics.TransformOrigin.Center
                    pages = listOf(Page.Actor(person))
                }
                fun push(page: Page) {
                    when (page) {
                        is Page.Actor -> FaceFlight.open(page.person, motionOn)
                        is Page.Title -> if (motionOn) TitleFlight.open(page.ref.poster, androidx.compose.ui.geometry.Size(rootView.width.toFloat(), rootView.height.toFloat()))
                    }
                    pages = pages + page
                }
                // Where Play was pressed, so Back on the Remote tab goes back there.
                var returnTo by remember { mutableStateOf<Pair<Int, List<Page>>?>(null) }
                // The page Settings was opened from, so its Back goes there.
                var settingsFrom by remember { mutableStateOf<Pair<Int, List<Page>>?>(null) }
                fun leaveSettings() {
                    val (t, p) = settingsFrom ?: (0 to emptyList())
                    settingsFrom = null
                    tab = t; pages = p
                }
                val askedSettings = OpenSettings.request.value
                LaunchedEffect(askedSettings) {
                    if (!askedSettings) return@LaunchedEffect
                    OpenSettings.request.value = false
                    if (tab != 3) settingsFrom = tab to pages
                    tab = 3; pages = emptyList()
                }
                // Each open page keeps its scroll place while another sits on top of it.
                val pageStates = rememberSaveableStateHolder()
                // Changing tabs or opening/closing a title puts the keyboard away.
                val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
                val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
                LaunchedEffect(tab, detail?.key) { focusManager.clearFocus(true); keyboard?.hide() }
                val askedTab = pendingTab.intValue
                LaunchedEffect(askedTab) { if (askedTab >= 0) { tab = askedTab; pages = emptyList(); pendingTab.intValue = -1 } }
                // A new-episode notification: straight to that title's page, over My List.
                val askedTitle = pendingTitle.value
                LaunchedEffect(askedTitle) {
                    val id = askedTitle ?: return@LaunchedEffect
                    pendingTitle.value = null
                    hub.library.byId(id)?.let { tab = 4; openTitle(it.toRef()) }
                }
                // Keeps each tab's saved state (search text, scroll position) while you're on another tab.
                val tabStates = rememberSaveableStateHolder()
                // Setup, and adding a device, rise over the app and drop away again when they're done.
                val adding = AddTv.request.value
                val lastAdding = remember { arrayOf(adding) }
                if (adding != null) lastAdding[0] = adding
                val stage = if (changes >= 0 && !prefs.setupDone) 2 else if (adding != null) 1 else 0
                androidx.compose.animation.AnimatedContent(
                    stage, Modifier.fillMaxSize().background(Palette.Background), transitionSpec = { overApp() }, label = "stage",
                ) { over -> Box(Modifier.fillMaxSize()) {
                if (over == 2) {
                    // Re-run from Settings (devices already set up): back on the first step returns to the app.
                    val canLeave = prefs.atvCredentials != null || prefs.tvIp != null
                    SetupWizard(hub, onCancel = if (canLeave) ({ prefs.setupDone = true }) else null) { prefs.setupDone = true }
                } else if (over == 1) {
                    lastAdding[0]?.let { req -> key(req) { AddDeviceFlow(hub, req) { AddTv.close(); tab = 0 } } }
                } else {
                // Back on My List or Discover goes to the Remote, and from Settings to where you were; back on Remote leaves the app as usual.
                // (A show page and anything open inside a tab handle back first.)
                BackHandler(enabled = detail == null && tab != 0) { if (tab == 3) leaveSettings() else tab = 0 }
                BackHandler(enabled = detail == null && tab == 0 && returnTo != null) {
                    returnTo?.let { (t, d) -> tab = t; pages = d }
                    returnTo = null
                }
                // After Play, go to the remote: the Starting card there follows the launch.
                LaunchedEffect(Unit) {
                    hub.launches.started.collect {
                        if (prefs.remoteAfterPlay && (tab != 0 || detail != null)) {
                            returnTo = tab to pages
                            tab = 0; pages = emptyList()
                        }
                    }
                }
                // Play that reached the TV is felt as a rising double pulse; one that didn't open, as two taps.
                LaunchedEffect(Unit) {
                    var felt = -1L
                    hub.launches.launch.collect { l ->
                        if (l == null || l.id == felt) return@collect
                        when (l.stage) {
                            app.tvremote.devices.Launches.Stage.PLAYING -> { felt = l.id; Haptics.success() }
                            app.tvremote.devices.Launches.Stage.NOT_OPENED -> { felt = l.id; Haptics.fail() }
                            else -> Unit
                        }
                    }
                }
                CrashReportDialog()
                // The app's two halves, the remote and what to watch, and how far it is between them (OtherHalf.kt).
                val halves = remember { Halves(tab != 0) }
                LaunchedEffect(tab != 0) { halves.settle(tab != 0) }
                // What the browsing half shows: it stays put as it sinks away behind the remote.
                var browse by remember { mutableIntStateOf(MY_LIST_TAB) }
                if (tab != 0) browse = tab
                val house = rememberHouseView(hub)
                val padPort = rememberPadPort(halves, house)
                val frost = rememberFrost()
                Scaffold(containerColor = Palette.Background) { padding ->
                    val foot = padding.calculateBottomPadding()
                    // Pages run on under the floating bar, and pad their foot by LocalUnderBar.
                    val under = foot + BarRoom
                    val away by remember(halves) { derivedStateOf { halves.at.value > 0f } }
                    val arrived by remember(halves) { derivedStateOf { halves.at.value >= 1f } }
                    val head = padding.calculateTopPadding()
                    Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().padding(top = head)) {
                    Box(
                        Modifier.fillMaxSize().frostSource(frost).pointerInput(Unit) {
                            // A tap on empty space (not on a button or field) closes the keyboard.
                            detectTapGestures(onTap = { focusManager.clearFocus(); keyboard?.hide() })
                        },
                    ) {
                        // Under the other half as it rises, over it as it sinks back.
                        if (tab == 0 || !arrived || halves.pullingBar) Box(
                            Modifier.fillMaxSize().zIndex(if (halves.rising) 0f else 2f).remoteHalf(halves).padding(bottom = foot + PeekHeight),
                        ) { tabStates.SaveableStateProvider(0) { RemotePager(hub, padPort, house) } }
                        if (tab != 0 || away || halves.pullingPosters) Box(
                            Modifier.fillMaxSize().zIndex(1f).browseHalf(halves, foot).background(Palette.Background),
                        ) {
                        // The tab stays underneath a show page, so going back lands exactly where you were
                        // (same search results, same scroll position).
                        // The new page slides in a little from the side you're heading to, while the old one
                        // drifts the other way and fades.
                        androidx.compose.animation.AnimatedContent(
                            browse,
                            transitionSpec = {
                                val dir = if (tabOrder(targetState) >= tabOrder(initialState)) 1 else -1
                                val glide = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(320, easing = Motion.Glide)
                                (androidx.compose.animation.slideInHorizontally(glide) { w -> dir * w / 6 } +
                                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 40))) togetherWith
                                    (androidx.compose.animation.slideOutHorizontally(glide) { w -> -dir * w / 10 } +
                                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)))
                            },
                            label = "tabs",
                        ) { t ->
                            tabStates.SaveableStateProvider(t) {
                                androidx.compose.runtime.CompositionLocalProvider(LocalUnderBar provides under) {
                                    when (t) {
                                        1 -> WatchScreen(hub, onPerson = { if (tab != 0) openActor(it) }) { if (tab != 0) openTitle(it) }
                                        4 -> LibraryScreen(hub, onDiscover = { tab = 1 }) { if (tab != 0) openTitle(it) }
                                        else -> SettingsScreen(hub, onClose = { leaveSettings() })
                                    }
                                }
                            }
                        }
                        // A title page grows up out of the list (and shrinks back on Back) instead of cutting in.
                        var shownPages by remember { mutableStateOf(pages) }
                        if (pages.isNotEmpty()) shownPages = pages
                        androidx.compose.animation.AnimatedVisibility(
                            visible = detail != null,
                            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)) +
                                // Grows out of the poster that was tapped.
                                androidx.compose.animation.scaleIn(
                                    androidx.compose.animation.core.tween(300, easing = Motion.Glide), initialScale = 0.9f, transformOrigin = TitleFlight.origin,
                                ) +
                                androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it / 14 },
                            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(170)) +
                                androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(200), targetScale = 0.94f) +
                                androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(200)) { it / 18 },
                        ) {
                            val d = shownPages.lastOrNull()
                            if (d != null) Box(
                                Modifier.fillMaxSize().background(Palette.Background)
                                    // Taps on the page must never reach the list underneath.
                                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
                            ) {
                                // A page on top of another (actor from a title, title from an actor) slides over
                                // it, with the face or poster that was tapped flying along; Back slides it off.
                                val depth = shownPages.size
                                androidx.compose.animation.AnimatedContent(
                                    depth to d,
                                    transitionSpec = { stepMotion { it.first } },
                                    contentKey = { (n, p) -> "$n:${p.key}" },
                                    label = "pages",
                                ) { (n, p) ->
                                    val pop: () -> Unit = {
                                        pageStates.removeState("$n:${p.key}")
                                        if (p is Page.Actor) FaceFlight.close(p.person, motionOn)
                                        else if (p is Page.Title && n > 1 && motionOn) TitleFlight.close(p.ref.poster)
                                        pages = pages.dropLast(1)
                                    }
                                    pageStates.SaveableStateProvider("$n:${p.key}") {
                                        androidx.compose.runtime.CompositionLocalProvider(LocalUnderBar provides under) {
                                            when (p) {
                                                is Page.Title -> ShowDetail(hub, p.ref, onPerson = { push(Page.Actor(it)) }, onTitle = { push(Page.Title(it)) }, onClose = pop)
                                                is Page.Actor -> PersonPage(hub, p.person, onOpen = { push(Page.Title(it)) }, onClose = pop)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        }
                    }
                        OtherHalf(
                            hub, halves, padPort, frost, foot, tab, browse, aside = BarAside.on && tab == DISCOVER_TAB && pages.isEmpty(),
                            // The posters are My List's, whatever you last browsed.
                            onReach = { if (tab == 0) browse = MY_LIST_TAB },
                            onBrowse = { tab = MY_LIST_TAB; pages = emptyList(); returnTo = null },
                            onRemote = { tab = 0; pages = emptyList(); returnTo = null; settingsFrom = null },
                            onTab = { tab = it; pages = emptyList(); returnTo = null; settingsFrom = null },
                        )
                    }
                    // Every room at once, over the Remote (RoomHouse.kt).
                    if (tab == 0 || house.visible) RoomHouse(house, padPort, head, foot, onSettings = { OpenSettings.request.value = true; house.leave() })
                    Box(Modifier.fillMaxSize().padding(top = head)) {
                        NoticeHost(hub, Modifier.align(Alignment.TopCenter))
                        // On the Remote tab the Starting card shows the search steps instead.
                        if (tab != 0) SearchAssistSheet(hub, Modifier.align(Alignment.BottomCenter).padding(bottom = under))
                    }
                    }
                }
                // The Apps button's wall of neon signs, over the remote (NeonApps.kt).
                NeonAppsLayer(hub, padPort)
                // Every room, from the round button on the browsing pages (RoomDrawer.kt).
                RoomDrawerLayer(hub)
                // "TV is off", "something's playing": asked by the house, over the page that asked (HouseDrawer.kt).
                HouseDrawerLayer(hub, padPort) { tab == 0 && pages.isEmpty() && !house.visible }
                } } }
                // The dice in My List: the wheel, over the whole app (SpinTonight.kt).
                TonightLayer()
                // Making a shuffle mix, over the whole app (MixMaker.kt).
                MixMakerLayer(hub)
                // The volume, as light beside the phone's volume keys, over every screen (EdgeLight.kt).
                EdgeLight(hub)
                // A poster added to My List flies down into its button, over everything.
                FlightLayer()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hub.wake()
        hub.pickRoomOnOpen()
        // The round button is a window into the next room: what's on there now, not last time.
        hub.nextRoom()?.let { hub.glances.look(listOf(it)) }
        app.tvremote.service.HomeScreen.refresh(this)
    }

    override fun onPause() {
        super.onPause()
        // What you just watched or marked shows on the home screen shortcuts and widget.
        app.tvremote.service.HomeScreen.refresh(this)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        VolumeKeys.handle(hub, event) || super.dispatchKeyEvent(event)

    private fun requestPermissions() {
        val wanted = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        // Newer Android versions gate local-network access behind a runtime permission.
        val localNetwork = "android.permission.ACCESS_LOCAL_NETWORK"
        if (runCatching { packageManager.getPermissionInfo(localNetwork, 0) }.isSuccess) wanted += localNetwork
        val missing = wanted.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }
}

/**
 * Asks Android (and Samsung's battery manager) to let the app run unrestricted, so the
 * notification remote and its connections aren't put to sleep.
 */
fun askToRunInBackground(context: android.content.Context) {
    val pm = context.getSystemService(android.os.PowerManager::class.java)
    if (pm.isIgnoringBatteryOptimizations(context.packageName)) return
    runCatching {
        context.startActivity(
            android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(android.net.Uri.parse("package:" + context.packageName)),
        )
    }
}

/** After a crash: the exact error, once, with Copy, so it can be sent and fixed at the root. */
@androidx.compose.runtime.Composable
private fun CrashReportDialog() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var report by remember { mutableStateOf(app.tvremote.CrashLog.pending(context)) }
    Leaving(report) { text ->
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val close = { app.tvremote.CrashLog.markSeen(context); report = null }
    AppDialog(
        onDismissRequest = close,
        title = { Text("The app closed unexpectedly") },
        text = {
            androidx.compose.foundation.layout.Column {
                Text("Copy this and send it to Claude so the cause can be fixed. It's also kept in Settings.")
                androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 10.dp))
                Text(
                    text.take(4000),
                    Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    color = Palette.TextDim,
                )
            }
        },
        confirmButton = { AppButton("Copy") { clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)); close() } },
        dismissButton = { AppButton("Close", style = ButtonStyle.Quiet) { close() } },
    )
    }
}

/** Which way a page slides in when it takes another's place (Discover, My List, Settings). */
internal fun tabOrder(tab: Int): Int = when (tab) {
    0 -> 0
    1 -> 1
    4 -> 2
    else -> 3
}
