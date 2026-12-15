package app.tvremote.service

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.tvremote.TvRemoteApp
import app.tvremote.ui.QuickRemoteActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Quick Settings tile that pops the remote up over whatever is on screen. */
class RemoteTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply { state = Tile.STATE_ACTIVE; updateTile() }
        (application as TvRemoteApp).hub.wake() // connect while the shade is open
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(RemoteService.quickRemoteIntent(this))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(Intent(this, QuickRemoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/** Quick Settings tile: one tap turns the TV + Apple TV on (or everything off). */
class PowerTileService : TileService() {
    private var scope: CoroutineScope? = null
    private var job: Job? = null
    private val hub get() = (application as TvRemoteApp).hub

    override fun onStartListening() {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = s
        job = s.launch { hub.activeOn.collect { render(it) } }
        hub.act { refreshActivePower() }
    }

    override fun onStopListening() {
        scope?.cancel()
        scope = null
    }

    private fun render(on: Boolean?) {
        val tile = qsTile ?: return
        tile.state = when (on) {
            true -> Tile.STATE_ACTIVE
            false -> Tile.STATE_INACTIVE
            null -> Tile.STATE_INACTIVE
        }
        // The same word as the remote's status chip ("Asleep", "Standby", "On · Netflix").
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = app.tvremote.ui.roomStateNow(hub)?.text ?: ""
        tile.updateTile()
    }

    override fun onClick() {
        val turnOn = hub.activeOn.value != true
        render(turnOn)
        if (turnOn) hub.allOn() else hub.allOff()
    }
}
