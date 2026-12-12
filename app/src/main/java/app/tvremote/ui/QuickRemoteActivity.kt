package app.tvremote.ui

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.tvremote.TvRemoteApp

/** Compact remote that slides up over whatever app is open. Tap outside to close. */
class QuickRemoteActivity : ComponentActivity() {
    private val hub get() = (application as TvRemoteApp).hub

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TvRemoteTheme {
                val snackbar = remember { SnackbarHostState() }
                LaunchedEffect(Unit) { hub.messages.collect { snackbar.showSnackbar(it) } }
                Box(
                    Modifier.fillMaxSize().clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { finish() },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Box(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                            .background(MaterialTheme.colorScheme.background)
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                            .navigationBarsPadding()
                            .padding(bottom = 8.dp),
                    ) {
                        RemoteScreen(hub, compact = true)
                        SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter))
                        VolumeHud(hub, Modifier.align(Alignment.TopCenter))
                        GuardDialog(hub)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hub.wake()
    }

    override fun onStop() {
        super.onStop()
        // Opened over the lock screen, or the phone was locked with it up: close it, so it
        // doesn't come back over the lock screen the next time the screen turns on.
        if (getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true) finish()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        VolumeKeys.handle(hub, event) || super.dispatchKeyEvent(event)
}
