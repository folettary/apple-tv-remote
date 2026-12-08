package app.tvremote.ui

import app.tvremote.devices.LinkStatus
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Input
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub

val INPUTS = listOf("HDMI1", "HDMI2", "HDMI3", "HDMI4")

/** TV power and inputs. Picking an input turns the TV on first if it's off. */
@Composable
fun TvScreen(hub: DeviceHub) {
    val activeId by hub.activeTvId.collectAsState()
    if (activeId != app.tvremote.data.LIVING_ROOM && hub.activeRoku != null) { RokuTvScreen(hub); return }
    val prefs = hub.prefs
    val changes by prefs.changes.collectAsState()
    val isOn by hub.tv.isOn.collectAsState()
    val awake by hub.appleTv.awake.collectAsState()
    val atvStatus by hub.appleTv.status.collectAsState()
    var current by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        hub.refreshPowerStates()
        current = runCatching { hub.tv.currentInput() }.getOrNull()
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Devices", style = MaterialTheme.typography.titleMedium)
        PowerCard(
            name = prefs.tvName ?: "TV",
            state = when (isOn) { true -> "On"; false -> "Off"; null -> "Checking…" },
            on = isOn == true,
        ) { hub.tvPower(isOn != true) }
        if (prefs.atvCredentials != null) PowerCard(
            name = prefs.atvName ?: "Apple TV",
            state = when {
                atvStatus == LinkStatus.OFFLINE -> "Can't reach"
                atvStatus == LinkStatus.CONNECTING -> "Connecting…"
                awake == true -> "On"
                awake == false -> "Asleep"
                else -> "Connected"
            },
            on = awake == true,
        ) { hub.appleTvPower(awake != true) }

        Spacer(Modifier.height(4.dp))
        Text("Inputs", style = MaterialTheme.typography.titleMedium)
        Text(
            "Tap an input to switch to it. If the TV is off, it turns on first.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        key(changes) {
            INPUTS.forEach { input ->
                val isAppleTv = input == prefs.appleTvInput
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(if (current == input) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Palette.Surface)
                        .clickable { current = input; hub.tvOnTo(input) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Input, null)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(prefs.inputLabel(input), style = MaterialTheme.typography.titleSmall)
                        Text(
                            input + if (isAppleTv) " · Apple TV" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { renaming = input }) { Text("Rename") }
                }
            }
        }

        OutlinedButton(onClick = { hub.tvKey("KEY_SOURCE") }, Modifier.fillMaxWidth()) {
            Text("Open the TV's input menu")
        }
        Text(
            "TV menu keys",
            style = MaterialTheme.typography.titleSmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("KEY_HOME" to "Home", "KEY_MENU" to "Settings", "KEY_RETURN" to "Back", "KEY_ENTER" to "OK").forEach { (k, l) ->
                OutlinedButton(onClick = { hub.tvKey(k) }, Modifier.weight(1f)) { Text(l, maxLines = 1) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("KEY_LEFT" to "◀", "KEY_UP" to "▲", "KEY_DOWN" to "▼", "KEY_RIGHT" to "▶").forEach { (k, l) ->
                OutlinedButton(onClick = { hub.tvKey(k) }, Modifier.weight(1f)) { Text(l) }
            }
        }
    }

    renaming?.let { input ->
        var name by remember(input) { mutableStateOf(prefs.inputLabel(input)) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Name for $input") },
            text = {
                OutlinedTextField(
                    name, { name = it }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { prefs.setInputLabel(input, name.trim()); renaming = null }),
                )
            },
            confirmButton = { TextButton(onClick = { prefs.setInputLabel(input, name.trim()); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
}

/** Power and inputs for a Roku TV. */
@Composable
private fun RokuTvScreen(hub: DeviceHub) {
    val changes by hub.prefs.changes.collectAsState()
    val isOn by hub.activeOn.collectAsState()
    val control by hub.roku.controlAllowed.collectAsState()
    var current by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    val roku = remember(changes) { hub.activeRoku } ?: return
    LaunchedEffect(Unit) { hub.refreshPowerStates() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Devices", style = MaterialTheme.typography.titleMedium)
        PowerCard(
            name = roku.name,
            state = when (isOn) { true -> "On"; false -> "Off"; null -> "Checking…" },
            on = isOn == true,
        ) { hub.tvPower(isOn != true) }
        if (!control) Text(
            "The TV is blocking the app's button presses. On the TV: Settings > System > Advanced system settings > Control by mobile apps > Network access > Enabled.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Red,
        )

        Spacer(Modifier.height(4.dp))
        Text("Inputs", style = MaterialTheme.typography.titleMedium)
        Text(
            "Tap an input to switch to it. If the TV is off, it turns on first.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        (listOf(app.tvremote.devices.ROKU_HOME) + app.tvremote.devices.RokuLink.INPUTS).forEach { input ->
            val home = input == app.tvremote.devices.ROKU_HOME
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (current == input) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Palette.Surface)
                    .clickable { current = input; hub.tvOnTo(input) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Input, null)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(if (home) "Roku home" else roku.inputLabel(input), style = MaterialTheme.typography.titleSmall)
                    if (!home) Text(input.removePrefix("Input"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!home) TextButton(onClick = { renaming = input }) { Text("Rename") }
            }
        }
        Text("TV menu keys", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("KEY_HOME" to "Home", "KEY_MENU" to "Options", "KEY_RETURN" to "Back", "KEY_ENTER" to "OK").forEach { (k, l) ->
                OutlinedButton(onClick = { hub.tvKey(k) }, Modifier.weight(1f)) { Text(l, maxLines = 1) }
            }
        }
    }

    renaming?.let { input ->
        var name by remember(input) { mutableStateOf(roku.inputLabel(input)) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Name for ${input.removePrefix("Input")}") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { hub.setRokuInputLabel(input, name); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun key(k: Any, content: @Composable () -> Unit) = androidx.compose.runtime.key(k) { content() }

/** A device with its on/off state in color and one button to flip it. */
@Composable
private fun PowerCard(name: String, state: String, on: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Palette.Surface).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(if (on) Palette.Green else Palette.TextDim))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Text(state, color = if (on) Palette.Green else Palette.TextDim, style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = onToggle,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (on) Palette.SurfaceHighest else Palette.Text,
                contentColor = if (on) Palette.Text else Palette.Background,
            ),
        ) { Text(if (on) "Turn off" else "Turn on") }
    }
}
