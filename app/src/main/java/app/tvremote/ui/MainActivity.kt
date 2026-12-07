package app.tvremote.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.SnackbarHost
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
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import app.tvremote.TvRemoteApp
import app.tvremote.service.RemoteService

class MainActivity : ComponentActivity() {
    private val hub get() = (application as TvRemoteApp).hub
    private val prefs get() = (application as TvRemoteApp).prefs

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (prefs.keepRunning) RemoteService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestPermissions()
        if (prefs.keepRunning) RemoteService.start(this)

        setContent {
            TvRemoteTheme {
                val changes by prefs.changes.collectAsState()
                if (changes >= 0 && !prefs.setupDone) {
                    SetupWizard(hub) { prefs.setupDone = true }
                    return@TvRemoteTheme
                }
                var tab by rememberSaveable { mutableIntStateOf(0) }
                var detail by remember { mutableStateOf<TitleRef?>(null) }
                val snackbar = remember { SnackbarHostState() }
                LaunchedEffect(Unit) { hub.messages.collect { snackbar.showSnackbar(it) } }

                Scaffold(
                    snackbarHost = { SnackbarHost(snackbar) },
                    containerColor = Palette.Background,
                    bottomBar = {
                        NavigationBar(containerColor = Palette.Surface) {
                            listOf(
                                Triple("Remote", Icons.Filled.SettingsRemote, 0),
                                Triple("Watch", Icons.Filled.Movie, 1),
                                Triple("My Shows", Icons.Filled.VideoLibrary, 4),
                                Triple("TV", Icons.Filled.Tv, 2),
                                Triple("Settings", Icons.Filled.Settings, 3),
                            ).forEach { (label, icon, index) ->
                                NavigationBarItem(
                                    selected = tab == index,
                                    onClick = { tab = index; detail = null },
                                    icon = { Icon(icon, null) },
                                    label = { Text(label) },
                                )
                            }
                        }
                    },
                ) { padding ->
                    Box(Modifier.padding(padding)) {
                        val d = detail
                        if (d != null) {
                            ShowDetail(hub, d) { detail = null }
                        } else when (tab) {
                            0 -> RemoteScreen(hub)
                            1 -> WatchScreen(hub) { detail = it }
                            4 -> LibraryScreen(hub) { detail = it }
                            2 -> TvScreen(hub)
                            else -> SettingsScreen(hub)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hub.wake()
    }

    /** Phone volume buttons change the Sonos volume while the app is open. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (prefs.volumeKeys && (prefs.sonosIp != null || prefs.atvCredentials != null)) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> { hub.volume(+1); return true }
                KeyEvent.KEYCODE_VOLUME_DOWN -> { hub.volume(-1); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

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
