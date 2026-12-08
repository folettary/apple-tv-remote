package app.tvremote.ui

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
    val focusMgr = androidx.compose.ui.platform.LocalFocusManager.current
    val prefs = hub.prefs
    val changes by prefs.changes.collectAsState()
    val context = LocalContext.current

    // Reading `changes` re-runs this screen whenever a setting is saved.
    if (changes >= 0) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TvsSetup(hub)
            Button(onClick = { prefs.setupDone = false }, modifier = Modifier.fillMaxWidth()) { Text("Run Living Room setup") }
            AppleTvSetup(hub)
            TvSetup(hub)
            SonosSetup(hub)

            Section("Search") {
                var key by remember { mutableStateOf(prefs.searchApiKey.orEmpty()) }
                Text(
                    "Search uses the free Streaming Availability API. Get a key from movieofthenight.com (or RapidAPI) and paste it here.",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = { open(context, "https://www.movieofthenight.com/about/api") }) { Text("Get a free key") }
                OutlinedTextField(
                    key, { key = it; prefs.searchApiKey = it.trim() },
                    label = { Text("API key") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { focusMgr.clearFocus() }),
                )
                Text("My services", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Services.all.forEach { svc ->
                        val on = svc.apiId in prefs.myServices
                        FilterChip(
                            selected = on,
                            onClick = { prefs.myServices = if (on) prefs.myServices - svc.apiId else prefs.myServices + svc.apiId },
                            label = { Text(svc.displayName) },
                        )
                    }
                }
            }

            Section("App") {
                Toggle("Remote in notification shade", prefs.keepRunning) {
                    prefs.keepRunning = it
                    if (it) RemoteService.start(context) else RemoteService.stop(context)
                }
                Toggle("Phone volume buttons control the TV volume while the app is open", prefs.volumeKeys) { prefs.volumeKeys = it }
                Toggle("Vibrate on button press", prefs.haptics) { prefs.haptics = it }
                Toggle("Notify me about new episodes of My Shows", prefs.episodeAlerts) { prefs.episodeAlerts = it }
                val ctx = androidx.compose.ui.platform.LocalContext.current
                OutlinedButton(onClick = { askToRunInBackground(ctx) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Let the remote run in the background (no battery limits)")
                }
                Text("Volume step", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 2, 3, 5).forEach { s ->
                        FilterChip(selected = prefs.volumeStep == s, onClick = { prefs.volumeStep = s }, label = { Text("$s") })
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// -------------------------------------------------------------------------- TVs

/** Every TV, which one the remote is on, and adding, renaming or removing one. */
@Composable
private fun TvsSetup(hub: DeviceHub) {
    val activeId by hub.activeTvId.collectAsState()
    var renaming by remember { mutableStateOf<Pair<String, String>?>(null) }
    var removing by remember { mutableStateOf<Pair<String, String>?>(null) }
    Section("TVs") {
        Text(
            "The remote, Apps and Play go to the TV that's picked. My Shows and Watch are the same on every TV.",
            style = MaterialTheme.typography.bodySmall,
        )
        hub.allTvs().forEach { (id, name) ->
            val active = id == activeId
            val kind = if (id == app.tvremote.data.LIVING_ROOM) "Apple TV + Samsung TV" else "Roku TV · " + (hub.prefs.extraTvs.firstOrNull { it.id == id }?.ip ?: "")
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (active) Palette.SurfaceHighest else Palette.SurfaceHigh)
                    .clickable { if (!active) hub.switchTo(id) }
                    .padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(name + if (active) "  ✓" else "", style = MaterialTheme.typography.titleSmall)
                    Text(kind, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                }
                TextButton(onClick = { renaming = id to name }) { Text("Rename") }
                if (id != app.tvremote.data.LIVING_ROOM) TextButton(onClick = { removing = id to name }) { Text("Remove", color = Palette.Red) }
            }
        }
        OutlinedButton(onClick = { AddTv.open(hub) }, modifier = Modifier.fillMaxWidth()) { Text("Add a TV") }
    }
    renaming?.let { (id, old) ->
        var name by remember(id) { mutableStateOf(old) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename TV") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { hub.renameTv(id, name); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
    removing?.let { (id, name) ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove $name?") },
            text = { Text("The app stops controlling it. My Shows and everything else stay. You can add it again any time.") },
            confirmButton = { TextButton(onClick = { hub.removeTv(id); removing = null }) { Text("Remove", color = Palette.Red) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

// --------------------------------------------------------------------- Apple TV

@Composable
private fun AppleTvSetup(hub: DeviceHub) {
    val focusMgr = androidx.compose.ui.platform.LocalFocusManager.current
    val prefs = hub.prefs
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
                hub.appleTv.reset()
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
                            hub.appleTv.reset()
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

// ----------------------------------------------------------------------- TV

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvSetup(hub: DeviceHub) {
    val focusMgr = androidx.compose.ui.platform.LocalFocusManager.current
    val prefs = hub.prefs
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
        hub.tv.reset()
        found = null
        busy = true
        msg = "Press Allow on the TV…"
        scope.launch {
            msg = runCatching { hub.tv.pairRemote() }.fold({ "Connected. Now try the IP Control step below." }, { it.message })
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
                    msg = runCatching { hub.tv.pairIpControl() }
                        .fold({ "IP Control paired." }, { "IP Control didn't pair (${it.message}). The app still works using the regular remote connection." })
                    busy = false
                }
            }) { Text(if (prefs.tvIpControlToken != null) "Pair IP Control again" else "Pair IP Control") }

            Text("Apple TV is plugged into", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                INPUTS.forEach { input ->
                    FilterChip(selected = prefs.appleTvInput == input, onClick = { prefs.appleTvInput = input }, label = { Text(input) })
                }
            }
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
private fun SonosSetup(hub: DeviceHub) {
    val prefs = hub.prefs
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
                    hub.sonos.reset()
                    found = null
                }
            }
        }
    }
}

// ------------------------------------------------------------------ helpers

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Palette.Surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        content()
    }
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
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

private fun open(context: Context, url: String) {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
