package app.tvremote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.tvremote.core.vizio.VizioPairing
import app.tvremote.core.vizio.VizioWrongPinException
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.FoundVizio
import kotlinx.coroutines.launch

/**
 * Adding a Vizio TV to a room with a Roku or Fire TV stick: find it, type the PIN it shows,
 * then try power and volume. From then on the app turns the Vizio on and off and changes its
 * volume over the network, and the stick does the rest.
 */
@Composable
internal fun VizioStep(hub: DeviceHub, onDone: (added: Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<List<FoundVizio>?>(null) }
    var tv by remember { mutableStateOf<FoundVizio?>(null) }
    var pairing by remember { mutableStateOf<VizioPairing?>(null) }
    var pin by remember { mutableStateOf("") }
    var ip by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var paired by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { found = runCatching { hub.vizio.find() }.getOrDefault(emptyList()) }
    // Backing out with a PIN up takes it off the TV's screen.
    DisposableEffect(Unit) {
        onDispose { val t = tv; if (!paired && pairing != null && t != null) hub.scope.launch { hub.vizio.cancelPairing(t) } }
    }

    fun pick(t: FoundVizio) {
        tv = t; error = null; busy = true
        scope.launch {
            // A PIN already up has to go before the TV shows a new one.
            if (pairing != null) { runCatching { hub.vizio.cancelPairing(t) }; pairing = null }
            runCatching { hub.vizio.startPairing(t) }
                .onSuccess { pairing = it }
                .onFailure { error = "The TV didn't show a PIN (${it.message}). Make sure it's on, then try again." }
            busy = false
        }
    }

    if (paired) {
        Title("Vizio TV paired", "Try it. Power and volume in this room now go to the TV itself.")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppButton(onClick = { hub.volume(-1) }, modifier = Modifier.weight(1f)) { Text("Volume −") }
            AppButton(onClick = { hub.volume(+1) }, modifier = Modifier.weight(1f)) { Text("Volume +") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppButton(style = ButtonStyle.Secondary, onClick = { hub.allOff() }, modifier = Modifier.weight(1f)) { Text("Turn off") }
            AppButton(style = ButtonStyle.Secondary, onClick = { hub.allOn() }, modifier = Modifier.weight(1f)) { Text("Turn on") }
        }
        Numbered(
            "To turn the TV on from off, it has to stay on the network while off: on the TV, Settings > System > Power Mode > Quick Start.",
            "If Turn on doesn't work, check that setting first.",
        )
        Primary("Done") { onDone(true) }
        return
    }

    Title("Vizio TV", "For a Roku or Fire TV stick plugged into a Vizio. The app turns the TV on and off and changes its volume directly, which the stick can't always do.")
    if (!hub.isSmart) Problem("Add the Roku or Fire TV stick to this room first. The Vizio takes power and volume for it.")
    error?.let { Problem(it) }
    val t = tv
    val p = pairing
    when {
        t != null && p != null -> {
            Text("A PIN is on ${t.info.name ?: "the TV"}'s screen. Type it here.")
            TextInput(pin, { v -> pin = v.filter { it.isDigit() }.take(8) }, "PIN", KeyboardType.NumberPassword)
            Primary(if (busy) "Checking…" else "Pair", enabled = pin.length >= 4 && !busy) {
                busy = true; error = null
                scope.launch {
                    runCatching { hub.vizio.finishPairing(t, p, pin) }
                        .onSuccess { paired = true; hub.refreshPowerStates() }
                        .onFailure { e ->
                            // If the PIN is gone from the TV, "Show a new PIN" asks for another.
                            error = if (e is VizioWrongPinException) "${e.message} If the PIN is gone from the TV, tap Show a new PIN." else "Pairing didn't work (${e.message})."
                            pin = ""
                        }
                    busy = false
                }
            }
            Secondary("Show a new PIN") { pin = ""; pick(t) }
        }
        busy -> Working("Asking the TV for a PIN…")
        found == null -> Working("Looking for Vizio TVs…")
        else -> {
            if (found!!.isEmpty()) Problem("No Vizio that can be paired on this Wi-Fi. Turn the TV on, or type its address below. Vizios from before about 2016 (no SmartCast) can't be paired.")
            found!!.forEachIndexed { i, f -> Choice(f.info.name ?: "Vizio TV", listOfNotNull(f.info.model, f.ip).joinToString(" · "), order = i) { pick(f) } }
            Spacer(Modifier.height(4.dp))
            Text("Or type its address (on the TV: Settings > Network > Network Information)")
            TextInput(ip, { ip = it.trim() }, "TV IP address", KeyboardType.Decimal)
            Primary("Connect", enabled = ip.count { it == '.' } == 3) {
                busy = true; error = null
                scope.launch {
                    val f = hub.vizio.at(ip)
                    busy = false
                    if (f == null) error = "$ip can't be paired. If the address is right and the TV is on, it's most likely a Vizio from before SmartCast (about 2016). Its power can still follow the stick: on the TV, turn on Menu > System > CEC. For volume, use the TV's own remote."
                    else pick(f)
                }
            }
            Secondary("Cancel") { onDone(false) }
        }
    }
}
