package app.tvremote.ui

import app.tvremote.BuildConfig
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import app.tvremote.core.atv.AppleTvClient
import app.tvremote.core.atv.WrongPinException
import app.tvremote.core.samsung.SamsungTvInfoApi
import app.tvremote.core.search.Services
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.FoundAppleTv
import app.tvremote.devices.FoundSonos
import app.tvremote.devices.FoundTv
import app.tvremote.service.RemoteService
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(hub: DeviceHub) {
    val prefs = hub.prefs
    val changes by prefs.changes.collectAsState()
    val activeId by hub.activeTvId.collectAsState()
    val context = LocalContext.current
    // A room's own page opens over the list; back returns to the list.
    var openRoom by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    openRoom?.let { id ->
        androidx.activity.compose.BackHandler { openRoom = null }
        if (changes >= 0) RoomPage(hub, id) { openRoom = null }
        return
    }

    // Reading `changes` re-runs this screen whenever a setting is saved.
    if (changes >= 0) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Settings", style = MaterialTheme.typography.headlineMedium, fontSize = 28.sp, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))

            Label("ROOMS")
            Group {
                hub.allTvs().forEach { (id, name) ->
                    val devices = hub.devicesIn(id).map { deviceName(it) }.ifEmpty { listOf("No devices yet") }
                    NavRow(
                        title = name,
                        subtitle = devices.joinToString(" · ") + if (id == activeId) " · Remote is here" else "",
                    ) { openRoom = id }
                }
                ActionRow("Add a room", Palette.Accent, Icons.Rounded.Add) { AddTv.open(hub) }
            }

            Label("MY APPS")
            Group(padded = true) {
                Text(
                    "The apps you have. They decide what's watchable in Discover and My List, and where Play goes.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Services.all.filter { it.apiId != "hulu" }.forEach { svc ->
                        val on = svc.apiId in prefs.myServices
                        Pill(svc.displayName, on) { prefs.myServices = if (on) prefs.myServices - svc.apiId else prefs.myServices + svc.apiId }
                    }
                }
            }

            Label("REMOTE")
            Group {
                Toggle("Remote in the notification shade", prefs.keepRunning) {
                    prefs.keepRunning = it
                    if (it) RemoteService.start(context) else RemoteService.stop(context)
                }
                Toggle("Phone volume buttons control the TV", prefs.volumeKeys, "While the app is open") { prefs.volumeKeys = it }
                Toggle("Vibrate on button press", prefs.haptics) { prefs.haptics = it }
                Toggle("Go to the remote after Play", prefs.remoteAfterPlay, "Shows what's happening on the TV, with Press Play when needed") { prefs.remoteAfterPlay = it }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Volume step", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1, 2, 3, 5).forEach { s -> Pill("$s", prefs.volumeStep == s) { prefs.volumeStep = s } }
                    }
                }
                NavRow("Keep the remote running", "Lets it stay connected in the background, with no battery limits") { askToRunInBackground(context) }
            }

            Label("ALERTS")
            Group {
                Toggle("New episodes and movie arrivals", prefs.episodeAlerts, "For everything in My List") { prefs.episodeAlerts = it }
            }
            Text(
                "Build ${BuildConfig.VERSION_CODE}",
                style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                modifier = Modifier.fillMaxWidth().padding(top = 18.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.height(28.dp))
        }
    }
}

// ------------------------------------------------------------------------ rooms

/**
 * One room's page: its inputs, its devices and how to set them up, and renaming or removing it.
 * Input names belong to the room, so both of its remotes show the same names.
 */
internal fun deviceName(kind: String) = when (kind) {
    "appletv" -> "Apple TV"; "samsung" -> "Samsung TV"; "roku" -> "Roku TV"; "googletv" -> "Google TV"; "firetv" -> "Fire TV"; "sonos" -> "Sonos"; else -> kind
}

@Composable
private fun RoomPage(hub: DeviceHub, id: String, onBack: () -> Unit) {
    val prefs = hub.prefs
    val dp = prefs.devices(id)
    val living = id == app.tvremote.data.LIVING_ROOM
    val entry = prefs.extraTvs.firstOrNull { it.id == id }
    if (!living && entry == null) { onBack(); return }
    val name = if (living) prefs.livingRoomName else entry!!.name
    val devices = hub.devicesIn(id)
    val rokuTv = entry?.takeIf { it.kind == "roku" || it.kind == "googletv" }
    var renamingRoom by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var removingDevice by remember { mutableStateOf<String?>(null) }
    var renamingInput by remember { mutableStateOf<String?>(null) }
    // The room's TV inputs: a Roku TV's or a Samsung's (none without a TV).
    val inputs: List<Pair<String, String>> = when {
        rokuTv != null -> app.tvremote.devices.SmartTv.INPUTS.map { it to rokuTv.inputLabel(it) }
        dp.tvIp != null -> INPUTS.map { it to dp.inputLabel(it) }
        else -> emptyList()
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp)) {
                androidx.compose.material3.Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
            }
            Text(name, style = MaterialTheme.typography.headlineMedium, fontSize = 28.sp, maxLines = 1, modifier = Modifier.weight(1f))
            androidx.compose.material3.IconButton(onClick = { renamingRoom = true }) {
                androidx.compose.material3.Icon(Icons.Rounded.Edit, "Rename room", tint = Palette.TextDim)
            }
        }
        if (hub.activeTvId.value != id) Text(
            "Use this room's remote",
            color = Palette.Accent, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { hub.switchTo(id) }.padding(vertical = 4.dp),
        )

        if (inputs.isNotEmpty()) {
            Label("INPUTS")
            Group {
                inputs.forEach { (input, label) ->
                    val atv = dp.atvCredentials != null && input == dp.appleTvInput
                    NavRow(label, input.removePrefix("Input").replace("HDMI", "HDMI ") + if (atv) " · Apple TV" else "", trailing = "Rename") { renamingInput = input }
                }
            }
            if (dp.atvCredentials != null) {
                Text("Apple TV is plugged into", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    inputs.forEach { (input, _) -> Pill(input.removePrefix("Input").replace("HDMI", "HDMI "), dp.appleTvInput == input) { dp.appleTvInput = input } }
                }
            }
        }

        // Each device in the room, with its own setup and a way to take it out of the room.
        if ("appletv" in devices || living) AppleTvSetup(hub, id)
        if ("samsung" in devices || living) TvSetup(hub, id)
        if (rokuTv?.kind == "googletv") GoogleTvSetup(hub, id, rokuTv)
        if (entry?.kind == "firetv") FireTvSetup(hub, id, entry)
        if (rokuTv?.kind == "roku") {
            val player = rokuTv.isTv == false
            Label(if (player) "ROKU" else "ROKU TV")
            Group(padded = true) {
                Text("${if (player) "Roku player" else "Roku TV"} at ${rokuTv.ip}", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Buttons need the Roku to allow them: Settings > System > Advanced system settings > Control by mobile apps > Network access > Enabled.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                )
                Text(
                    when (rokuTv.cecVolume) {
                        true -> "Volume: works from the app."
                        false -> "Volume: use the TV's own remote (the TV didn't take volume from the Roku)."
                        null -> "Volume: not tested yet."
                    },
                    style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                )
                if (player && (rokuTv.cecPowerOn == false || rokuTv.cecPowerOff == false)) Text(
                    "Power: the TV doesn't follow the Roku " + (if (rokuTv.cecPowerOn == false) "on" else "off") +
                        " yet. Check SimpLink and Auto Power Sync on the TV, and the Roku's CEC settings, then test again.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        "Test power & volume",
                        color = Palette.Accent, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { AddTv.openRoku(hub, id, "tests") }.padding(vertical = 4.dp),
                    )
                    Text(
                        "Setup guide",
                        color = Palette.Accent, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { AddTv.openRoku(hub, id, "setup") }.padding(vertical = 4.dp),
                    )
                }
            }
        }
        if ("sonos" in devices || living) SonosSetup(hub, id)

        Group {
            ActionRow("Add a device", Palette.Accent, Icons.Rounded.Add) { AddTv.open(hub, id) }
            if (!living) devices.forEach { d ->
                ActionRow("Remove ${deviceName(d)}", Palette.Red, Icons.Rounded.Delete) { removingDevice = d }
            }
            if (living) ActionRow("Run the guided setup again", Palette.Accent, Icons.Rounded.Refresh) { hub.switchTo(id); prefs.setupDone = false }
            else ActionRow("Remove this room", Palette.Red, Icons.Rounded.Delete) { removing = true }
        }
        Spacer(Modifier.height(28.dp))
    }

    if (renamingRoom) {
        var text by remember { mutableStateOf(name) }
        AlertDialog(
            onDismissRequest = { renamingRoom = false },
            title = { Text("Rename room") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { hub.renameTv(id, text); renamingRoom = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renamingRoom = false }) { Text("Cancel") } },
        )
    }
    renamingInput?.let { input ->
        var text by remember(input) { mutableStateOf(inputs.first { it.first == input }.second) }
        AlertDialog(
            onDismissRequest = { renamingInput = null },
            title = { Text("Name for ${input.removePrefix("Input").replace("HDMI", "HDMI ")}") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (rokuTv != null) hub.setRokuInputLabel(id, input, text) else dp.setInputLabel(input, text.trim())
                    renamingInput = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renamingInput = null }) { Text("Cancel") } },
        )
    }
    removingDevice?.let { d ->
        AlertDialog(
            onDismissRequest = { removingDevice = null },
            title = { Text("Remove ${deviceName(d)} from $name?") },
            text = { Text("The app stops controlling it. You can add it again any time.") },
            confirmButton = { TextButton(onClick = { hub.removeDevice(id, d); removingDevice = null }) { Text("Remove", color = Palette.Red) } },
            dismissButton = { TextButton(onClick = { removingDevice = null }) { Text("Cancel") } },
        )
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("Remove $name?") },
        text = { Text("The app stops controlling its devices. My List and everything else stay. You can add it again any time.") },
        confirmButton = { TextButton(onClick = { removing = false; hub.removeTv(id); onBack() }) { Text("Remove", color = Palette.Red) } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancel") } },
    )
}

// -------------------------------------------------------------------- Google TV

/** A room's Google TV: where it is, whether it's connected, and pairing it again. */
@Composable
private fun GoogleTvSetup(hub: DeviceHub, roomId: String, entry: app.tvremote.data.TvEntry) {
    val active = hub.activeTvId.collectAsState().value == roomId
    val status by hub.googleTv.status.collectAsState()
    Label("GOOGLE TV")
    Group(padded = true) {
        Text("${entry.serial ?: "Google TV"} at ${entry.ip}", style = MaterialTheme.typography.bodyMedium)
        if (active) Text(
            when (status) {
                app.tvremote.devices.LinkStatus.CONNECTED -> "Connected"
                app.tvremote.devices.LinkStatus.CONNECTING -> "Connecting…"
                else -> hub.googleTv.lastError?.let { "Can't reach it: $it" } ?: "Not connected"
            },
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
        Text(
            "To turn it on from the app, the TV needs network standby on (in its power settings; some brands call it Wake on Wi-Fi or Quick start).",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
        Text(
            "Pair again",
            color = Palette.Accent, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { AddTv.openGoogleTv(hub, roomId) }.padding(vertical = 4.dp),
        )
    }
}

// ---------------------------------------------------------------------- Fire TV

/** A room's Fire TV: where it is, whether it's connected, what reaches the TV, and setting parts up again. */
@Composable
private fun FireTvSetup(hub: DeviceHub, roomId: String, entry: app.tvremote.data.TvEntry) {
    val active = hub.activeTvId.collectAsState().value == roomId
    val status by hub.fireTv.status.collectAsState()
    Label("FIRE TV")
    Group(padded = true) {
        Text("${fireTvModel(entry.model)} at ${entry.ip}", style = MaterialTheme.typography.bodyMedium)
        if (active) Text(
            when {
                hub.fireTv.notAllowed -> "It no longer allows this phone. Tap Approve again."
                status == app.tvremote.devices.LinkStatus.CONNECTED -> "Connected"
                status == app.tvremote.devices.LinkStatus.CONNECTING -> "Connecting…"
                else -> hub.fireTv.lastError?.let { "Can't reach it: $it" } ?: "Not connected"
            },
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
        Text(
            when (entry.cecVolume) {
                true -> "Volume: goes to the TV through the Fire TV."
                false -> "Volume: use the TV's own remote (this TV doesn't take volume from the Fire TV)."
                null -> "Volume: not tested yet."
            },
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
        if (entry.cecPowerOff == false) Text(
            "Power: the TV doesn't turn off with the Fire TV. Turn on Anynet+ Auto Turn Off on the TV, then test again.",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                "Test power & volume",
                color = Palette.Accent, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { AddTv.openFireTv(hub, roomId, "cec") }.padding(vertical = 4.dp),
            )
            Text(
                "Approve again",
                color = Palette.Accent, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { AddTv.openFireTv(hub, roomId, "allow") }.padding(vertical = 4.dp),
            )
        }
        Text(
            "Setup guide",
            color = Palette.Accent, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { AddTv.openFireTv(hub, roomId, "setup") }.padding(vertical = 4.dp),
        )
        FireTvDiagnostics(hub, active)
    }
}

/**
 * What the app sent the Fire TV to open apps and links, and what it answered. "Check Prime Video"
 * asks the Fire TV about Prime directly. Copy sends it all to the clipboard to share.
 */
@Composable
private fun FireTvDiagnostics(hub: DeviceHub, active: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Text(
        if (open) "Hide diagnostics" else "Diagnostics",
        color = Palette.Accent, style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = !open; text = hub.fireTv.diagnostics() }.padding(vertical = 4.dp),
    )
    if (!open) return
    if (!active) {
        Text("Use this room's remote first, so the app is connected to its Fire TV.", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            if (busy) "Checking…" else "Check Prime Video",
            color = Palette.Accent, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !busy) {
                busy = true
                scope.launch {
                    text = runCatching { hub.fireTv.primeCheck() }.getOrElse { "Check failed: ${it.message}\n" + hub.fireTv.diagnostics() }
                    busy = false
                }
            }.padding(vertical = 4.dp),
        )
        Text(
            "Copy",
            color = Palette.Accent, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Fire TV diagnostics", text))
                hub.say("Copied")
            }.padding(vertical = 4.dp),
        )
    }
    Text(
        text.ifBlank { "Nothing yet. Open an app on the Fire TV from Apps, or tap Check Prime Video." },
        style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
    )
}

// --------------------------------------------------------------------- Apple TV

@Composable
private fun AppleTvSetup(hub: DeviceHub, roomId: String) {
    val focusMgr = androidx.compose.ui.platform.LocalFocusManager.current
    val prefs = hub.prefs.devices(roomId)
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<FoundAppleTv>?>(null) }
    var pairing by remember { mutableStateOf<Pair<FoundAppleTv, AppleTvClient.Pairing>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Section("Apple TV") {
        Text(
            if (prefs.atvCredentials != null) "Paired with ${prefs.atvName ?: "Apple TV"} (${prefs.atvHost})" else "Not paired yet",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                searching = true; error = null
                scope.launch {
                    found = runCatching { hub.discovery.appleTvs() }.onFailure { error = it.message }.getOrNull()
                    searching = false
                    if (found?.isEmpty() == true) error = "No Apple TV found. Make sure your phone is on the same Wi-Fi."
                }
            }) { Text(if (prefs.atvCredentials == null) "Find & pair" else "Pair again") }
            if (prefs.atvCredentials != null) OutlinedButton(onClick = {
                prefs.atvCredentials = null
                hub.links(roomId).appleTv.reset()
            }) { Text("Forget") }
        }
        if (searching) CircularProgressIndicator()
        found?.forEach { atv ->
            SettingsChoice(atv.name, "${atv.host}:${atv.port}") {
                error = null
                scope.launch {
                    try {
                        val client = AppleTvClient(atv.host, atv.port, prefs.identity, hub.scope)
                        pairing = atv to client.startPairing()
                    } catch (e: Exception) {
                        error = "Couldn't start pairing: ${e.message}"
                    }
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (prefs.atvCredentials != null) AirPlaySetup(hub, roomId)
    }

    pairing?.let { (atv, session) ->
        var pin by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var pinError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { session.cancel(); pairing = null },
            title = { Text("Enter the code on your TV") },
            text = {
                Column {
                    OutlinedTextField(
                        pin, { pin = it.filter(Char::isDigit).take(4) },
                        label = { Text("4-digit code") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { focusMgr.clearFocus() }),
                    )
                    pinError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = pin.length == 4 && !busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val creds = session.finish(pin)
                            prefs.atvCredentials = creds.serialize()
                            prefs.atvHost = atv.host
                            prefs.atvPort = atv.port
                            prefs.atvName = atv.name
                            prefs.atvServiceName = atv.serviceName
                            prefs.cachedApps = emptyMap()
                            hub.links(roomId).appleTv.reset()
                            hub.links(roomId).airplay.restart()
                            pairing = null
                        } catch (e: WrongPinException) {
                            pinError = "That code didn't work. Start again to get a new code."
                        } catch (e: Exception) {
                            pinError = e.message ?: "Pairing failed"
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Pair") }
            },
            dismissButton = { TextButton(onClick = { session.cancel(); pairing = null }) { Text("Cancel") } },
        )
    }
}

/**
 * Now Playing (title, artwork, position, drag to seek) comes over the Apple TV's AirPlay.
 * Most Apple TVs accept the existing pairing; some want their own, done once here with a code.
 */
@Composable
private fun AirPlaySetup(hub: DeviceHub, roomId: String) {
    val status by hub.links(roomId).airplay.status.collectAsState()
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<app.tvremote.core.atv.AirPlayMrp.Pairing?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Text(
        "Now Playing: " + when (status) {
            app.tvremote.devices.AirPlayStatus.CONNECTED -> "connected"
            app.tvremote.devices.AirPlayStatus.CONNECTING -> "connecting…"
            app.tvremote.devices.AirPlayStatus.NEEDS_PAIRING -> "needs a one-time AirPlay code"
            app.tvremote.devices.AirPlayStatus.OFFLINE -> "can't reach the Apple TV right now"
            app.tvremote.devices.AirPlayStatus.NOT_SET_UP -> "not set up"
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (status == app.tvremote.devices.AirPlayStatus.NEEDS_PAIRING) Palette.Amber else Palette.TextDim,
    )
    if (status != app.tvremote.devices.AirPlayStatus.NOT_SET_UP) {
        OutlinedButton(enabled = !busy, onClick = {
            busy = true; error = null
            scope.launch {
                runCatching { hub.links(roomId).airplay.startPairing() }
                    .onSuccess { session = it }
                    .onFailure { error = "Couldn't start AirPlay pairing: ${it.message}" }
                busy = false
            }
        }) { Text(if (hub.prefs.devices(roomId).airplayCredentials == null) "Pair for Now Playing" else "Pair Now Playing again") }
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    // Hidden details: exactly what the Apple TV reports for what's playing.
    var showDetails by remember { mutableStateOf(false) }
    Text(
        if (showDetails) "Hide Now Playing details" else "Now Playing details",
        style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
        modifier = Modifier.clickable { showDetails = !showDetails }.padding(vertical = 6.dp),
    )
    if (showDetails) {
        var details by remember { mutableStateOf(hub.links(roomId).airplay.debug) }
        LaunchedEffect(Unit) { while (true) { details = hub.links(roomId).airplay.debug; kotlinx.coroutines.delay(1000) } }
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(details, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), color = Palette.TextDim)
        }
    }

    session?.let { s ->
        var pin by remember { mutableStateOf("") }
        var pinError by remember { mutableStateOf<String?>(null) }
        var working by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { s.cancel(); session = null },
            title = { Text("Enter the code on your TV") },
            text = {
                Column {
                    OutlinedTextField(
                        pin, { pin = it.filter(Char::isDigit).take(4) },
                        label = { Text("4-digit code") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    )
                    pinError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = pin.length == 4 && !working, onClick = {
                    working = true
                    scope.launch {
                        try {
                            hub.links(roomId).airplay.paired(s.finish(pin))
                            session = null
                        } catch (e: WrongPinException) {
                            pinError = "That code didn't work. Start again to get a new code."
                        } catch (e: Exception) {
                            pinError = e.message ?: "Pairing failed"
                        } finally {
                            working = false
                        }
                    }
                }) { Text("Pair") }
            },
            dismissButton = { TextButton(onClick = { s.cancel(); session = null }) { Text("Cancel") } },
        )
    }
}

// ----------------------------------------------------------------------- TV

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvSetup(hub: DeviceHub, roomId: String) {
    val focusMgr = androidx.compose.ui.platform.LocalFocusManager.current
    val prefs = hub.prefs.devices(roomId)
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<FoundTv>?>(null) }
    var manualIp by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun choose(ip: String, name: String?, mac: String?) {
        prefs.tvIp = ip
        prefs.tvName = name
        if (mac != null) prefs.tvMac = mac
        prefs.tvWsToken = null
        prefs.tvIpControlToken = null
        prefs.inputMethod = null
        hub.links(roomId).tv.reset()
        found = null
        busy = true
        msg = "Press Allow on the TV…"
        scope.launch {
            msg = runCatching { hub.links(roomId).tv.pairRemote() }.fold({ "Connected. Now try the IP Control step below." }, { it.message })
            if (prefs.tvMac == null) SamsungTvInfoApi.fetch(ip)?.wifiMac?.let { prefs.tvMac = it }
            busy = false
        }
    }

    Section("Samsung TV") {
        Text(if (prefs.tvIp != null) "${prefs.tvName ?: "TV"} at ${prefs.tvIp}" else "Not set up yet")
        Button(onClick = {
            searching = true
            scope.launch {
                found = runCatching { hub.discovery.samsungTvs() }.getOrDefault(emptyList())
                searching = false
                if (found!!.isEmpty()) msg = "No TV found automatically. Type its IP address below (TV: Settings > General > Network > Network Status > IP settings)."
            }
        }) { Text("Find TV") }
        if (searching) CircularProgressIndicator()
        found?.forEach { tv -> SettingsChoice(tv.name, "${tv.model} · ${tv.ip}") { choose(tv.ip, tv.name, tv.mac) } }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                manualIp, { manualIp = it.trim() }, label = { Text("TV IP address") }, singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { focusMgr.clearFocus() }),
            )
            OutlinedButton(enabled = manualIp.isNotBlank(), onClick = { choose(manualIp, null, null) }) { Text("Use") }
        }

        if (prefs.tvIp != null) {
            Text("Direct power-on and input switching", style = MaterialTheme.typography.titleSmall)
            Text(
                if (prefs.tvIpControlToken != null) "IP Control is paired."
                else "On the TV, turn on Settings > All Settings > Connection > Network > Expert Settings > IP Remote. Then tap below and accept the prompt on the TV.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                msg = "Accept the prompt on the TV…"
                scope.launch {
                    msg = runCatching { hub.links(roomId).tv.pairIpControl() }
                        .fold({ "IP Control paired." }, { "IP Control didn't pair (${it.message}). The app still works using the regular remote connection." })
                    busy = false
                }
            }) { Text(if (prefs.tvIpControlToken != null) "Pair IP Control again" else "Pair IP Control") }

            Text(
                "Power-on address (MAC): ${prefs.tvMac ?: "not known yet"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        msg?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
}

// -------------------------------------------------------------------- Sonos

@Composable
private fun SonosSetup(hub: DeviceHub, roomId: String) {
    val prefs = hub.prefs.devices(roomId)
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<FoundSonos>?>(null) }

    Section("Sonos") {
        Text(if (prefs.sonosIp != null) "${prefs.sonosName ?: "Sonos"} at ${prefs.sonosIp}" else "Optional. Without it, volume goes through the Apple TV like the Siri remote. Picking your Sonos here (no pairing needed) adds an exact volume slider and works on any TV input.")
        Button(onClick = {
            searching = true
            scope.launch {
                found = runCatching { hub.discovery.sonos() }.getOrDefault(emptyList())
                searching = false
            }
        }) { Text("Find Sonos") }
        if (searching) CircularProgressIndicator()
        found?.let { list ->
            if (list.isEmpty()) Text("No Sonos found. Check that your phone is on the same Wi-Fi.", color = MaterialTheme.colorScheme.error)
            list.forEach { s ->
                SettingsChoice(s.room, "${s.model} · ${s.ip}") {
                    prefs.sonosIp = s.ip
                    prefs.sonosName = s.room
                    hub.links(roomId).sonos.reset()
                    found = null
                }
            }
        }
    }
}

// ------------------------------------------------------------------ helpers

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Label(title.uppercase())
    Group(padded = true) { content() }
}

/** Small grey section label, the same as My List's. */
@Composable
private fun Label(text: String) {
    Text(text, style = SectionLabel, modifier = Modifier.padding(start = 4.dp, top = 14.dp))
}

/** A rounded card holding rows (or, padded, free content). */
@Composable
private fun Group(padded: Boolean = false, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Palette.Surface)
            .then(if (padded) Modifier.padding(16.dp) else Modifier.padding(vertical = 4.dp)),
        verticalArrangement = Arrangement.spacedBy(if (padded) 10.dp else 0.dp),
    ) { content() }
}

/** A row that opens something: title, grey subtitle, and a chevron (or a word like "Rename"). */
@Composable
private fun NavRow(title: String, subtitle: String? = null, trailing: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 2)
        }
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.labelLarge, color = Palette.Accent)
        else androidx.compose.material3.Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Palette.TextDim)
    }
}

@Composable
private fun ActionRow(title: String, color: androidx.compose.ui.graphics.Color, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(title, color = color, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The app's pill switch: solid when on. */
@Composable
private fun Pill(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (on) Palette.Background else Palette.Text,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Palette.Text else Palette.SurfaceHigh)
            .clickable { Haptics.tick(); onClick() }.padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun SettingsChoice(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick).padding(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        Switch(checked = value, onCheckedChange = onChange)
    }
}

private fun open(context: Context, url: String) {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
