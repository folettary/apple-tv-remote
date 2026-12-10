package app.tvremote.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Guardrails against interrupting what's on by accident. An action that would take over the
 * screen (another input, another app, Play on something else, turning things off) runs at once
 * when nothing is playing, and asks first when something is playing or paused.
 */
object Guard {
    class Pending(val now: DeviceHub.NowPlaying, val action: String, val run: () -> Unit)

    val pending = mutableStateOf<Pending?>(null)

    /** Play pressed while the room's TV is off: say where it will turn on, and let you pick another room. */
    class PendingOff(val action: String, val run: () -> Unit)

    val pendingOff = mutableStateOf<PendingOff?>(null)

    /**
     * Play: asks first when something is playing (as [check] does), or when the room's TV is
     * known to be off, so a TV doesn't turn on in the wrong room. An unknown state (a Roku stick
     * can't tell) plays at once.
     */
    fun play(hub: DeviceHub, action: String, run: () -> Unit) {
        hub.scope.launch(Dispatchers.Main) {
            val now = runCatching { hub.playingNow() }.getOrNull()
            when {
                now != null -> { Haptics.tick(); pending.value = Pending(now, action, run) }
                hub.activeOn.value == false -> { Haptics.tick(); pendingOff.value = PendingOff(action, run) }
                else -> run()
            }
        }
    }

    /** Runs [run] now, or asks first if something is playing. [action] names it: "Switch to HDMI 2". */
    fun check(hub: DeviceHub, action: String, run: () -> Unit) {
        hub.scope.launch(Dispatchers.Main) {
            val now = runCatching { hub.playingNow() }.getOrNull()
            if (now == null) run() else { Haptics.tick(); pending.value = Pending(now, action, run) }
        }
    }
}

@Composable
fun GuardDialog(hub: DeviceHub) {
    Guard.pendingOff.value?.let { OffDialog(hub, it); return }
    val p = Guard.pending.value ?: return
    val n = p.now
    val what = n.title?.let { t -> if (n.app != null && n.app != t) "$t (${n.app})" else t } ?: n.app ?: "Something"
    val at = n.positionNow()?.let { pos ->
        " at ${clock(pos)}" + (n.durationMs?.takeIf { it > 0 }?.let { " of ${clock(it)}" } ?: "")
    }.orEmpty()
    AlertDialog(
        onDismissRequest = { Guard.pending.value = null },
        containerColor = Palette.SurfaceHigh,
        title = { Text(if (n.paused) "Leave what's paused?" else "Interrupt what's playing?") },
        text = { Text("$what is ${if (n.paused) "paused" else "playing"} on ${n.device}$at.", color = Palette.TextDim) },
        confirmButton = {
            TextButton(onClick = { Guard.pending.value = null; Haptics.click(); p.run() }) { Text(p.action, color = Palette.Accent) }
        },
        dismissButton = {
            TextButton(onClick = { Guard.pending.value = null }) { Text("Keep watching", color = Palette.Text) }
        },
    )
}

/** "Turn on Living Room?" with the room picker, so you can send it to another room instead. */
@Composable
private fun OffDialog(hub: DeviceHub, p: Guard.PendingOff) {
    val on by hub.activeOn.collectAsState()
    AlertDialog(
        onDismissRequest = { Guard.pendingOff.value = null },
        containerColor = Palette.SurfaceHigh,
        title = { Text(if (on == false) "The TV is off" else p.action) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (on == false) "Playing will turn it on here. Tap the room to play somewhere else."
                    else "Tap the room to play somewhere else.",
                    color = Palette.TextDim,
                )
                PlayTarget(hub)
            }
        },
        confirmButton = {
            TextButton(onClick = { Guard.pendingOff.value = null; Haptics.click(); p.run() }) {
                Text(if (on == false) "Turn on and play" else "Play", color = Palette.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = { Guard.pendingOff.value = null }) { Text("Cancel", color = Palette.Text) }
        },
    )
}

private fun clock(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
