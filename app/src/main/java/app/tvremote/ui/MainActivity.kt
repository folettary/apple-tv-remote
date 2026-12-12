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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.launch
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    }

    /** A tab asked for by a notification, applied once the screen is up. */
    private val pendingTab = androidx.compose.runtime.mutableIntStateOf(-1)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getIntExtra(EXTRA_TAB, -1).takeIf { it >= 0 }?.let { pendingTab.intValue = it }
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
        if (prefs.setupDone && !prefs.batteryAsked) { prefs.batteryAsked = true; askToRunInBackground(this) }
        app.tvremote.service.HomeNetwork.check(this)

        setContent {
            TvRemoteTheme {
                val changes by prefs.changes.collectAsState()
                // Declared before the wizard so re-running setup from Settings returns to Settings.
                var tab by rememberSaveable { mutableIntStateOf(0) }
                var detail by remember { mutableStateOf<TitleRef?>(null) }
                // Where Play was pressed, so Back on the Remote tab goes back there.
                var returnTo by remember { mutableStateOf<Pair<Int, TitleRef?>?>(null) }
                // Changing tabs or opening/closing a title puts the keyboard away.
                val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
                val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
                LaunchedEffect(tab, detail?.id) { focusManager.clearFocus(true); keyboard?.hide() }
                val askedTab = pendingTab.intValue
                LaunchedEffect(askedTab) { if (askedTab >= 0) { tab = askedTab; detail = null; pendingTab.intValue = -1 } }
                // Keeps each tab's saved state (search text, scroll position) while you're on another tab.
                val tabStates = rememberSaveableStateHolder()
                if (changes >= 0 && !prefs.setupDone) {
                    // Re-run from Settings (devices already set up): back on the first step returns to the app.
                    val canLeave = prefs.atvCredentials != null || prefs.tvIp != null
                    SetupWizard(hub, onCancel = if (canLeave) ({ prefs.setupDone = true }) else null) { prefs.setupDone = true }
                    return@TvRemoteTheme
                }
                AddTv.request.value?.let { req ->
                    androidx.compose.runtime.key(req) { AddDeviceFlow(hub, req) { AddTv.close(); tab = 0 } }
                    return@TvRemoteTheme
                }
                // Back on any tab but Remote goes to Remote; back on Remote leaves the app as usual.
                // (A show page and anything open inside a tab handle back first.)
                BackHandler(enabled = detail == null && tab != 0) { tab = 0 }
                BackHandler(enabled = detail == null && tab == 0 && returnTo != null) {
                    returnTo?.let { (t, d) -> tab = t; detail = d }
                    returnTo = null
                }
                // After Play, go to the remote: the Starting card there follows the launch.
                LaunchedEffect(Unit) {
                    hub.launches.started.collect {
                        if (prefs.remoteAfterPlay && (tab != 0 || detail != null)) {
                            returnTo = tab to detail
                            tab = 0; detail = null
                        }
                    }
                }
                CrashReportDialog()
                val snackbar = remember { SnackbarHostState() }
                LaunchedEffect(Unit) { hub.messages.collect { snackbar.showSnackbar(it) } }
                LaunchedEffect(Unit) {
                    hub.offers.collect { offer ->
                        launch {
                            val r = snackbar.showSnackbar(offer.text, actionLabel = offer.actionLabel, duration = SnackbarDuration.Long)
                            if (r == SnackbarResult.ActionPerformed) offer.action()
                        }
                    }
                }

                Scaffold(
                    snackbarHost = { SnackbarHost(snackbar) },
                    containerColor = Palette.Background,
                    bottomBar = {
                        NavigationBar(containerColor = Palette.Surface) {
                            listOf(
                                Triple("Remote", Icons.Filled.SettingsRemote, 0),
                                Triple("Discover", Icons.Filled.Movie, 1),
                                Triple("My List", Icons.Filled.VideoLibrary, 4),
                                Triple("Settings", Icons.Filled.Settings, 3),
                            ).forEach { (label, icon, index) ->
                                NavigationBarItem(
                                    selected = tab == index,
                                    onClick = { tab = index; detail = null; returnTo = null },
                                    icon = { Icon(icon, null) },
                                    label = { Text(label) },
                                )
                            }
                        }
                    },
                ) { padding ->
                    Box(
                        Modifier.padding(padding).pointerInput(Unit) {
                            // A tap on empty space (not on a button or field) closes the keyboard.
                            detectTapGestures(onTap = { focusManager.clearFocus(); keyboard?.hide() })
                        },
                    ) {
                        // The tab stays underneath a show page, so going back lands exactly where you were
                        // (same search results, same scroll position).
                        tabStates.SaveableStateProvider(tab) {
                            when (tab) {
                                0 -> RemotePager(hub)
                                1 -> WatchScreen(hub) { detail = it }
                                4 -> LibraryScreen(hub) { detail = it }
                                else -> SettingsScreen(hub)
                            }
                        }
                        val d = detail
                        if (d != null) {
                            Box(
                                Modifier.fillMaxSize().background(Palette.Background)
                                    // Taps on the page must never reach the list underneath.
                                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
                            ) {
                                key(d.id) { ShowDetail(hub, d) { detail = null } }
                            }
                        }
                        VolumeHud(hub, Modifier.align(Alignment.TopCenter))
                        GuardDialog(hub)
                        // On the Remote tab the Starting card shows the search steps instead.
                        if (tab != 0) SearchAssistSheet(hub, Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hub.wake()
        hub.pickRoomOnOpen()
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
    val text = report ?: return
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val close = { app.tvremote.CrashLog.markSeen(context); report = null }
    AppDialog(
        onDismissRequest = close,
        title = { Text("The app closed unexpectedly") },
        text = {
            androidx.compose.foundation.layout.Column {
                Text("Copy this and send it to Claude so the cause can be fixed. It's also kept under Settings.")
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

private fun Modifier.heightIn(max = 320.dp) = this.then(Modifier.heightIn(max = 320.dp))
