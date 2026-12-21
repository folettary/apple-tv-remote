package app.tvremote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.tvremote.core.lg.LgDeclinedException
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.FoundLg
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Adding an LG TV to a room with a Roku or Fire TV stick: find it, press Allow on the TV, then
 * try power and volume. From then on the app turns the LG on and off and changes its volume
 * over the network, sees when it's turned off with its own remote, and the stick does the rest.
 */
@Composable
internal fun LgStep(hub: DeviceHub, onDone: (added: Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<List<FoundLg>?>(null) }
    var tv by remember { mutableStateOf<FoundLg?>(null) }
    var asking by remember { mutableStateOf(false) }
    var ip by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var paired by remember { mutableStateOf(false) }
    var pairing by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(Unit) { found = hub.lg.find() }

    fun pick(t: FoundLg) {
        tv = t; error = null; busy = true; asking = false
        pairing?.cancel()
        pairing = scope.launch {
            runCatching { hub.lg.pair(t) { asking = true } }
                .onSuccess { paired = true; hub.refreshPowerStates() }
                .onFailure { e ->
                    error = if (e is LgDeclinedException) e.message
                    else "The TV didn't let the app in (${e.message}). Make sure it's on, then try again."
                }
            busy = false; asking = false
        }
    }

    if (paired) {
        Title("LG TV paired", "Try it. Power and volume in this room now go to the TV itself.")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppButton(onClick = { hub.volume(-1) }, modifier = Modifier.weight(1f)) { Text("Volume −") }
            AppButton(onClick = { hub.volume(+1) }, modifier = Modifier.weight(1f)) { Text("Volume +") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppButton(style = ButtonStyle.Secondary, onClick = { hub.allOff() }, modifier = Modifier.weight(1f)) { Text("Turn off") }
            AppButton(style = ButtonStyle.Secondary, onClick = { hub.allOn() }, modifier = Modifier.weight(1f)) { Text("Turn on") }
        }
        Numbered(
            "To turn the TV on from off, turn on Turn on via Wi-Fi: on the TV, Settings > General > Devices > External Devices (on older TVs, Connection > Mobile TV On).",
            "Also turn on Quick Start+ (Settings > General > Additional Settings), so the TV stays on the network while it's off.",
            "If Turn on doesn't work, check those two settings first.",
        )
        Primary("Done") { onDone(true) }
        return
    }

    Title("LG TV", "For a Roku or Fire TV stick plugged into an LG. The app turns the TV on and off and changes its volume directly, which the stick can't always do.")
    if (!hub.isSmart) Problem("Add the Roku or Fire TV stick to this room first. The LG takes power and volume for it.")
    if (hub.hasVizio) Problem("This room has a Vizio TV paired, which takes power and volume first. Remove it in Settings to use the LG.")
    error?.let { Problem(it) }
    val t = tv
    when {
        t != null && asking -> {
            Title("Press Allow on the TV", "A question is on ${t.name ?: "the TV"}'s screen. Use the TV remote to pick Allow (or Yes).")
            Working("Waiting for the TV…")
            Secondary("Cancel") { pairing?.cancel(); busy = false; asking = false; tv = null }
        }
        busy -> Working("Asking the TV…")
        found == null -> Working("Looking for LG TVs…")
        else -> {
            if (found!!.isEmpty()) Problem("No LG TV found on this Wi-Fi. Turn the TV on, or type its address below.")
            found!!.forEachIndexed { i, f -> Choice(f.name ?: "LG TV", listOfNotNull(f.model, f.ip).joinToString(" · "), order = i) { pick(f) } }
            Spacer(Modifier.height(4.dp))
            Text("Or type its address (on the TV: Settings > General > Network > Wi-Fi or Wired connection > Advanced)")
            TextInput(ip, { ip = it.trim() }, "TV IP address", KeyboardType.Decimal)
            Primary("Connect", enabled = ip.count { it == '.' } == 3) {
                busy = true; error = null
                scope.launch {
                    val f = hub.lg.at(ip)
                    busy = false
                    if (f == null) error = "Nothing at $ip answers like an LG TV. Check the address and that the TV is on."
                    else pick(f)
                }
            }
            Secondary("Cancel") { onDone(false) }
        }
    }
}
