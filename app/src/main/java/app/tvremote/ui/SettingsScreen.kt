package app.tvremote.ui

import app.tvremote.BuildConfig
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.atv.AppleTvClient
import app.tvremote.core.atv.WrongPinException
import app.tvremote.core.samsung.SamsungTvInfoApi
import app.tvremote.core.search.Services
import app.tvremote.data.TvEntry
import app.tvremote.devices.AirPlayStatus
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.FoundAppleTv
import app.tvremote.devices.FoundSonos
import app.tvremote.devices.FoundTv
import app.tvremote.devices.LinkStatus
import app.tvremote.service.RemoteService
import kotlinx.coroutines.launch

/*
 * Settings, in plain words. The main page is Rooms, My apps, Remote, Notifications and (only when
 * the phone limits the app) Stay connected. A room's page shows each device as a card with a plain
 * status and the one button that fixes it; addresses, extra pairings and diagnostics wait under
 * Advanced. Settings that aren't obvious carry an (i) that opens a short explanation.
 * Only the screens changed: every pref key and file is the same as before.
 */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(hub: DeviceHub, onClose: (() -> Unit)? = null) {
    // A room's own page opens over the list; back returns to the list.
    var openRoom by rememberSaveable { mutableStateOf<String?>(null) }
    var addingHouse by rememberSaveable { mutableStateOf(false) }
    // With more than one house: a house's own page (its rooms) opens first, then a room's.
    var openHouse by rememberSaveable { mutableStateOf<String?>(null) }
    Leaving(addingHouse) {
        var text by remember { mutableStateOf("") }
        AppDialog(
            onDismissRequest = { addingHouse = false },
            title = { Text("Add a house") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("For example Dad's. Next you'll name its first room and add its devices, on that house's Wi-Fi.", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                    AppTextField(text, { text = it }, label = "House name", placeholder = "e.g. Dad's", autoFocus = true)
                }
            },
            confirmButton = {
                AppButton(style = ButtonStyle.Primary, enabled = text.isNotBlank(), onClick = {
                    val id = hub.addHouse(text); addingHouse = false; openHouse = id; AddTv.open(hub, house = id)
                }) { Text("Next") }
            },
            dismissButton = { AppButton(style = ButtonStyle.Quiet, onClick = { addingHouse = false }) { Text("Cancel") } },
        )
    }
    var openApps by rememberSaveable { mutableStateOf(false) }
    var openApp by rememberSaveable { mutableStateOf<String?>(null) }
    var openChannels by rememberSaveable { mutableStateOf(false) }
    var openLook by rememberSaveable { mutableStateOf(false) }
    // The page on top, as "kind:id". Each opens by growing out of the row that was tapped.
    val page = when {
        openRoom != null -> "room:$openRoom"
        openHouse != null -> "house:$openHouse"
        openApp != null -> "app:$openApp"
        openApps -> "apps"
        openChannels -> "channels"
        openLook -> "look"
        else -> "main"
    }
    fun back() {
        when (page.substringBefore(':')) {
            "room" -> openRoom = null
            "house" -> openHouse = null
            "app" -> openApp = null
            "apps" -> openApps = false
            "channels" -> openChannels = false
            "look" -> openLook = false
        }
    }
    androidx.activity.compose.BackHandler(enabled = page != "main") { back() }
    GrowPages(
        page,
        depth = { when (it.substringBefore(':')) { "main" -> 0; "house", "apps", "channels", "look" -> 1; else -> 2 } },
    ) { shown ->
        val id = shown.substringAfter(':')
        // A page on its way out can't close the one under it.
        val close = { if (shown == page) back() }
        when (shown.substringBefore(':')) {
            "room" -> RoomPage(hub, id, close)
            "house" -> HousePage(hub, id, onOpenRoom = { openRoom = it }, onBack = close)
            "app" -> AppPage(hub, id, close)
            "apps" -> MyAppsPage(hub, onOpen = { openApp = it }, onBack = close)
            "channels" -> YouTubeTvChannelsPage(hub, close)
            "look" -> HouseLookPage(hub, close)
            else -> SettingsMain(
                hub, onRoom = { openRoom = it }, onHouse = { openHouse = it }, onAddHouse = { addingHouse = true },
                onApps = { openApps = true }, onChannels = { openChannels = true }, onLook = { openLook = true }, onClose = onClose,
            )
        }
    }
}

/** The main Settings page; every page it opens grows out of its row (see [GrowPages]). */
@Composable
private fun SettingsMain(
    hub: DeviceHub, onRoom: (String) -> Unit, onHouse: (String) -> Unit, onAddHouse: () -> Unit, onApps: () -> Unit, onChannels: () -> Unit, onLook: () -> Unit,
    onClose: (() -> Unit)? = null,
) {
    val prefs = hub.prefs
    val changes by prefs.changes.collectAsState()
    val activeId by hub.activeTvId.collectAsState()
    val context = LocalContext.current

    // Whether Android still limits the app in the background; checked again each time you come back.
    fun limited() = !context.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    var batteryLimited by remember { mutableStateOf(limited()) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        batteryLimited = limited()
        onPauseOrDispose { }
    }

    // Reading `changes` re-runs this screen whenever a setting is saved.
    if (changes >= 0) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.padding(top = if (onClose != null) 4.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onClose != null) BackButton(Modifier.padding(end = 12.dp), onClick = onClose)
                Text("Settings", style = PageTitle, modifier = Modifier.padding(top = if (onClose != null) 0.dp else 10.dp, bottom = 4.dp))
            }

            if (hub.hasHouses) {
                // Houses first; each opens its own page with its rooms, so this list stays short.
                Label("HOUSES")
                Group {
                    val here = hub.hereHouse.value
                    hub.housesWithRooms().forEach { (house, rooms) ->
                        val notes = listOfNotNull(
                            when (rooms.size) { 0 -> "No rooms yet"; 1 -> "1 room"; else -> "${rooms.size} rooms" },
                            "You're here".takeIf { house.id == here },
                            "Remote is here".takeIf { rooms.any { it.first == activeId } && house.id != here },
                        )
                        NavRow(title = house.name, subtitle = notes.joinToString(" · ")) { onHouse(house.id) }
                    }
                    ActionRow("Add a house", Palette.Accent, AppIcons.Add) { onAddHouse() }
                }
            } else {
                Label("ROOMS")
                Group {
                    RoomRows(hub, hub.allTvs(), activeId, onRoom)
                    ActionRow("Add a room", Palette.Accent, AppIcons.Add) { AddTv.open(hub) }
                    ActionRow("Add a house", Palette.Accent, AppIcons.Add) { onAddHouse() }
                }
            }

            Label("MY APPS")
            Group {
                val ranked = hub.myApps.ranked.mapNotNull { Services.byApiId(it)?.displayName }
                NavRow(
                    "My apps",
                    if (ranked.isEmpty()) "None yet" else ranked.take(3).joinToString(", ") + if (ranked.size > 3) " and ${ranked.size - 3} more" else "",
                ) { onApps() }
                Toggle(
                    "Hide rent and buy when my apps have it", prefs.hidePaidWhenMine, "Rent and buy show only when none of yours has it",
                ) { prefs.hidePaidWhenMine = it }
            }

            if (prefs.hasYttv) {
                Label(
                    "YOUTUBE TV",
                    info = "YouTube TV doesn't let other apps see your plan or your recordings. So the app keeps your channel list here, and on each show's page you mark the shows you record. When a show airs on one of your channels before it streams, My List shows both: the YouTube TV day and the streaming day.",
                )
                Group {
                    NavRow("My YouTube TV channels", "${prefs.yttvChannels.size} channels") { onChannels() }
                    Toggle(
                        "Play recordings first when they're sooner", prefs.preferYttv,
                        "For shows you record, when YouTube TV airs it first",
                    ) { prefs.preferYttv = it }
                }
            }

            Label("REMOTE")
            Group {
                Toggle(
                    "Remote in your notifications", prefs.keepRunning, "While you're on Wi-Fi with your devices",
                    info = "Keeps a small remote in your notifications whenever your phone is on a Wi-Fi network with one of your devices, so you can pause, change volume or turn things off without opening the app. It shows a short \"Remote ready\" note when you get home and goes away when you leave. While it's up, the app stays connected to your devices, so buttons respond right away. The Quick Settings tile works either way.",
                ) {
                    prefs.keepRunning = it
                    if (it) app.tvremote.service.HomeNetwork.check(context) else RemoteService.stop(context)
                }
                Toggle(
                    "Phone volume buttons change the TV's volume", prefs.volumeKeys, "While the app is open",
                ) { prefs.volumeKeys = it }
                Toggle("Vibrate when you tap a button", prefs.haptics) { prefs.haptics = it }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        WordText("Volume change per tap", style = MaterialTheme.typography.bodyLarge)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1, 2, 3, 5).forEach { s -> Pill("$s", prefs.volumeStep == s) { prefs.volumeStep = s } }
                    }
                }
                Toggle(
                    "Show the remote after pressing Play", prefs.remoteAfterPlay, "See what's starting on the TV",
                ) { prefs.remoteAfterPlay = it }
            }

            Label("HOUSE VIEW")
            Group {
                NavRow("Seasons and holidays", HouseLook.byId(prefs.houseLook)?.let { "Always ${it.label}" } ?: "Follows the calendar") { onLook() }
            }

            Label("NOTIFICATIONS")
            Group {
                Toggle(
                    "My List alerts", prefs.episodeAlerts, "New episodes, movies, and season dates",
                ) { prefs.episodeAlerts = it }
            }

            if (batteryLimited) {
                Label("STAY CONNECTED")
                Group(padded = true) {
                    Text(
                        "Your phone is limiting this app's battery use, so the remote can lose its connection when the app isn't open.",
                        style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                    )
                    AppButton("Allow", small = true) { askToRunInBackground(context) }
                }
            }

            app.tvremote.CrashLog.lastSeen(context)?.let { report ->
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                Label("LAST CRASH")
                Group(padded = true) {
                    Text(report.lineSequence().take(4).joinToString("\n"), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                    AppButton("Copy crash report", small = true) { clipboard.setText(androidx.compose.ui.text.AnnotatedString(report)) }
                }
            }

            Text(
                "Build ${BuildConfig.VERSION_CODE}",
                style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                modifier = Modifier.fillMaxWidth().padding(top = 18.dp), textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(28.dp + LocalUnderBar.current))
        }
    }
}

// ------------------------------------------------------------------------ rooms

internal fun deviceName(kind: String) = when (kind) {
    "appletv" -> "Apple TV"; "samsung" -> "Samsung TV"; "roku" -> "Roku TV"; "googletv" -> "Google TV"; "firetv" -> "Fire TV"; "vizio" -> "Vizio TV"; "lg" -> "LG TV"; "sonos" -> "Sonos"; else -> kind
}

/**
 * One room's page: its inputs, a card per device (plain status and the one fix), the room's own
 * actions, then Advanced (closed) with addresses, extra pairings and diagnostics.
 */
/** The rooms of a list, each with its devices; the room the remote is on says so. */
@Composable
private fun RoomRows(hub: DeviceHub, rooms: List<Pair<String, String>>, activeId: String, onOpen: (String) -> Unit) {
    rooms.forEach { (id, name) ->
        val devices = hub.devicesIn(id).map { deviceName(it) }.ifEmpty { listOf("No devices yet") }
        NavRow(title = name, subtitle = devices.joinToString(" · ") + if (id == activeId) " · Remote is here" else "") { onOpen(id) }
    }
}

/** One house: its rooms, adding a room, and renaming or removing the house. */
@Composable
private fun HousePage(hub: DeviceHub, id: String, onOpenRoom: (String) -> Unit, onBack: () -> Unit) {
    // Read here so this page redraws when a setting is saved (the screen above can skip redrawing it).
    hub.prefs.changes.collectAsState().value
    val house = hub.prefs.houses.firstOrNull { it.id == id }
    if (house == null) { onBack(); return }
    val activeId by hub.activeTvId.collectAsState()
    val here by hub.hereHouse.collectAsState()
    val rooms = hub.roomsIn(id)
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton(Modifier.padding(end = 12.dp), onClick = onBack)
            Text(
                house.name, style = PageTitle,
                modifier = Modifier.weight(1f).clickable { renaming = true },
            )
            AppIconButton(AppIcons.Edit, "Rename house", size = 36.dp, iconSize = 17.dp, tint = Palette.TextDim) { renaming = true }
        }
        if (here == id) Text("You're here: the remote picks this house's rooms on this Wi-Fi.", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, modifier = Modifier.padding(horizontal = 4.dp))

        Label("ROOMS")
        Group {
            if (rooms.isEmpty()) Text("No rooms yet", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            RoomRows(hub, rooms, activeId, onOpenRoom)
            ActionRow("Add a room", Palette.Accent, AppIcons.Add) { AddTv.open(hub, house = id) }
        }

        Spacer(Modifier.height(8.dp))
        if (hub.hasHouses) {
            if (rooms.isEmpty()) AppButton("Remove this house", Modifier.fillMaxWidth(), style = ButtonStyle.Danger) { removing = true }
            else Text(
                "To remove this house, move its rooms to another house (on each room's page) or remove them first.",
                style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        Spacer(Modifier.height(28.dp + LocalUnderBar.current))
    }

    Leaving(renaming) {
        var text by remember { mutableStateOf(house.name) }
        AppDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename house") },
            text = { AppTextField(text, { text = it }, label = "House name", autoFocus = true) },
            confirmButton = { AppButton(style = ButtonStyle.Primary, enabled = text.isNotBlank(), onClick = { hub.renameHouse(id, text); renaming = false }) { Text("Save") } },
            dismissButton = { AppButton(style = ButtonStyle.Quiet, onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    Leaving(removing) {
        AppDialog(
            onDismissRequest = { removing = false },
            title = { Text("Remove ${house.name}?") },
            text = { Text("It has no rooms. You can add it again any time.") },
            confirmButton = { AppButton(style = ButtonStyle.Danger, onClick = { removing = false; hub.removeHouse(id); onBack() }) { Text("Remove") } },
            dismissButton = { AppButton(style = ButtonStyle.Quiet, onClick = { removing = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoomPage(hub: DeviceHub, id: String, onBack: () -> Unit) {
    // Read here so this page redraws when a setting is saved (the screen above can skip redrawing it).
    hub.prefs.changes.collectAsState().value
    val prefs = hub.prefs
    val dp = prefs.devices(id)
    val living = id == app.tvremote.data.LIVING_ROOM
    val entry = prefs.extraTvs.firstOrNull { it.id == id }
    if (!living && entry == null) { onBack(); return }
    val name = if (living) prefs.livingRoomName else entry!!.name
    val devices = hub.devicesIn(id)
    val activeId by hub.activeTvId.collectAsState()
    val active = activeId == id
    val rokuTv = entry?.takeIf { it.kind == "roku" || it.kind == "googletv" }
    var renamingRoom by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var removingDevice by remember { mutableStateOf<String?>(null) }
    var renamingInput by remember { mutableStateOf<String?>(null) }
    var advanced by rememberSaveable(id) { mutableStateOf(false) }
    // The room's TV inputs: a Roku TV's or a Samsung's (none without a TV).
    val inputs: List<Pair<String, String>> = when {
        rokuTv != null -> app.tvremote.devices.SmartTv.INPUTS.map { it to rokuTv.inputLabel(it) }
        dp.tvIp != null -> INPUTS.map { it to dp.inputLabel(it) }
        else -> emptyList()
    }
    fun inputName(input: String) = input.removePrefix("Input").replace("HDMI", "HDMI ")

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton(Modifier.padding(end = 12.dp), onClick = onBack)
            Text(
                name, style = PageTitle,
                modifier = Modifier.weight(1f).clickable { renamingRoom = true },
            )
            AppIconButton(AppIcons.Edit, "Rename room", size = 36.dp, iconSize = 17.dp, tint = Palette.TextDim) { renamingRoom = true }
        }
        if (!active) AppButton("Use this room's remote", style = ButtonStyle.Secondary, small = true) { hub.switchTo(id) }

        if (hub.hasHouses) {
            Label("HOUSE")
            val inHouse = hub.houseOf(id)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                hub.prefs.houses.forEach { h -> Pill(h.name, h.id == inHouse) { hub.moveRoom(id, h.id) } }
            }
        }

        if (inputs.isNotEmpty()) {
            Label("INPUTS", info = "The TV's inputs (the HDMI ports on the back). Give them names like \"Apple TV\" or \"Xbox\" so the remote's Input button shows names instead of numbers. Tap one to rename it.")
            Group {
                inputs.forEach { (input, label) ->
                    val atv = dp.atvCredentials != null && input == dp.appleTvInput
                    NavRow(label, inputName(input) + if (atv) " · Apple TV" else "", trailing = "Rename") { renamingInput = input }
                }
            }
            if (dp.atvCredentials != null) {
                Row(Modifier.padding(start = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Apple TV is plugged into", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                    InfoButton(
                        "Apple TV input",
                        "Which HDMI port the Apple TV is in. When you press Play or open an app on the Apple TV, the app switches the TV to this input first.",
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    inputs.forEach { (input, _) -> Pill(inputName(input), dp.appleTvInput == input) { dp.appleTvInput = input } }
                }
            }
        }

        Label("DEVICES")
        if (devices.isEmpty()) Group(padded = true) {
            Text("No devices in this room yet. Add one below.", style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
        }
        if ("appletv" in devices) AppleTvCard(hub, id, active)
        if ("samsung" in devices) SamsungCard(hub, id, active)
        if (rokuTv?.kind == "roku") RokuCard(hub, id, rokuTv, active)
        if (rokuTv?.kind == "googletv") GoogleTvCard(hub, id, rokuTv, active)
        if (entry?.kind == "firetv") FireTvCard(hub, id, entry, active)
        if ("vizio" in devices) VizioCard(hub, id, active)
        if ("lg" in devices) LgCard(hub, id, active)
        if ("sonos" in devices) SonosCard(hub, id, active)

        Group {
            ActionRow("Add a device", Palette.Accent, AppIcons.Add) { AddTv.open(hub, id) }
            if (!living) devices.forEach { d ->
                ActionRow("Remove ${deviceName(d)}", Palette.Red, AppIcons.Delete) { removingDevice = d }
            }
            if (living) ActionRow("Run the guided setup again", Palette.Accent, AppIcons.Refresh) { hub.switchTo(id); prefs.setupDone = false }
            else ActionRow("Remove this room", Palette.Red, AppIcons.Delete) { removing = true }
        }

        if (devices.isNotEmpty()) {
            Disclosure("Advanced", "Addresses, extra pairings and troubleshooting", advanced) { advanced = !advanced }
            AnimatedVisibility(advanced, enter = UnfoldIn, exit = FoldOut) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if ("appletv" in devices) AppleTvAdvanced(hub, id)
                    if ("samsung" in devices) SamsungAdvanced(hub, id)
                    if (rokuTv?.kind == "roku") RokuAdvanced(hub, id, rokuTv)
                    if (rokuTv?.kind == "googletv") GoogleTvAdvanced(rokuTv)
                    if (entry?.kind == "firetv") FireTvAdvanced(hub, id, entry, active)
                    if ("sonos" in devices) SonosAdvanced(hub, id)
                    ConnectionLog(hub)
                }
            }
        }
        Spacer(Modifier.height(28.dp + LocalUnderBar.current))
    }

    Leaving(renamingRoom) {
        var text by remember { mutableStateOf(name) }
        AppDialog(
            onDismissRequest = { renamingRoom = false },
            title = { Text("Rename room") },
            text = { AppTextField(text, { text = it }, label = "Room name", autoFocus = true) },
            confirmButton = { AppButton(style = ButtonStyle.Quiet, enabled = text.isNotBlank(), onClick = { hub.renameTv(id, text); renamingRoom = false }) { Text("Save") } },
            dismissButton = { AppButton(style = ButtonStyle.Quiet, onClick = { renamingRoom = false }) { Text("Cancel") } },
        )
    }
    Leaving(renamingInput) { input ->
        var text by remember(input) { mutableStateOf(inputs.firstOrNull { it.first == input }?.second.orEmpty()) }
        AppDialog(
            onDismissRequest = { renamingInput = null },
            title = { Text("Name for ${inputName(input)}") },
            text = { AppTextField(text, { text = it }, label = "Input name", autoFocus = true) },
            confirmButton = {
                AppButton(style = ButtonStyle.Quiet, onClick = {
                    if (rokuTv != null) hub.setRokuInputLabel(id, input, text) else dp.setInputLabel(input, text.trim())
                    renamingInput = null
                }) { Text("Save") }
            },
            dismissButton = { AppButton(style = ButtonStyle.Quiet, onClick = { renamingInput = null }) { Text("Cancel") } },
        )
    }
    Leaving(removingDevice) { d ->
        AppDialog(
            onDismissRequest = { removingDevice = null },
            title = { Text("Remove ${deviceName(d)} from $name?") },
            text = { Text("The app stops controlling it. You can add it again any time.") },
            confirmButton = { AppButton("Remove", style = ButtonStyle.Danger) { hub.removeDevice(id, d); removingDevice = null } },
            dismissButton = { AppButton(style = ButtonStyle.Quiet, onClick = { removingDevice = null }) { Text("Cancel") } },
        )
    }
    Leaving(removing) {
        AppDialog(
            onDismissRequest = { removing = false },
            title = { Text("Remove $name?") },
            text = { Text("The app stops controlling its devices. My List and everything else stay. You can add it again any time.") },
            confirmButton = { AppButton("Remove", style = ButtonStyle.Danger) { removing = false; hub.removeTv(id); onBack() } },
            dismissButton = { AppButton(style = ButtonStyle.Quiet, onClick = { removing = false }) { Text("Cancel") } },
        )
    }
}

// ------------------------------------------------------------------ device cards

/** A device's live state in plain words. Only the room the remote is in keeps live connections. */
private fun statusWords(status: LinkStatus?, active: Boolean): Pair<String, Color> = when {
    !active || status == null -> "Connects when you use this room" to Palette.TextDim
    status == LinkStatus.CONNECTED -> "Connected" to Palette.Green
    status == LinkStatus.CONNECTING -> "Connecting…" to Palette.Amber
    status == LinkStatus.OFFLINE -> "Can't reach it" to Palette.Red
    else -> "Not set up" to Palette.TextDim
}

/** A device card: its name, a status dot and words, then whatever it needs (usually one button). */
@Composable
private fun DeviceCard(
    title: String,
    status: Pair<String, Color>,
    /** What kind of device this is ("Apple TV", "Sonos speaker"), shown under the name you gave it. */
    type: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    info: String? = null,
    content: @Composable () -> Unit = {},
) {
    Group(padded = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(Corners.Small).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Palette.Text, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (!type.equals(title, ignoreCase = true)) Text(type, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
            }
            if (info != null) InfoButton(title, info)
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(8.dp).clip(CircleShape).background(status.second))
            Spacer(Modifier.width(6.dp))
            Text(status.first, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        content()
    }
}

@Composable
private fun Note(text: String, color: Color = Palette.TextDim) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

/** "Looking on your Wi-Fi…" in the app's style, instead of a stock spinner. */
@Composable
private fun Searching(text: String = "Looking on your Wi-Fi…") {
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "searching")
    val alpha by pulse.animateFloat(
        0.35f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(700), androidx.compose.animation.core.RepeatMode.Reverse),
        label = "alpha",
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(Palette.Accent.copy(alpha = alpha)))
        Spacer(Modifier.width(8.dp))
        Note(text)
    }
}

// --------------------------------------------------------------------- Apple TV

@Composable
private fun AppleTvCard(hub: DeviceHub, roomId: String, active: Boolean) {
    val prefs = hub.prefs.devices(roomId)
    val status by hub.links(roomId).appleTv.status.collectAsState()
    val airplay by hub.links(roomId).airplay.status.collectAsState()
    val pair = rememberAppleTvPairing(hub, roomId)
    DeviceCard(
        prefs.atvName ?: "Apple TV", statusWords(status, active), "Apple TV", AppIcons.StreamBox,
        info = "If the remote stops working after the Apple TV was reset or replaced, tap Pair again: a code shows on the TV and you type it here.",
    ) {
        if (active && airplay == AirPlayStatus.NEEDS_PAIRING) {
            Note("Show what's playing needs a one-time code from the Apple TV.", Palette.Amber)
            AirPlayPairButton(hub, roomId, "Set up Now Playing", ButtonStyle.Primary)
        }
        AppButton(if (pair.searching) "Looking…" else "Pair again", style = ButtonStyle.Secondary, small = true, enabled = !pair.searching) { pair.find() }
        pair.Content()
    }
}

@Composable
private fun AppleTvAdvanced(hub: DeviceHub, roomId: String) {
    val prefs = hub.prefs.devices(roomId)
    Section("Apple TV") {
        Note("${prefs.atvName ?: "Apple TV"} at ${prefs.atvHost}")
        AirPlaySetup(hub, roomId)
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppButton("Forget this Apple TV", style = ButtonStyle.Danger, small = true) {
                prefs.atvCredentials = null
                hub.links(roomId).appleTv.reset()
            }
            InfoButton("Forget", "Removes the pairing, so the remote stops working until you pair again. Use it only if pairing again doesn't help.")
        }
    }
}

/** Finding an Apple TV and pairing with the code it shows: the button, the list of finds, the code dialog. */
private class AppleTvPairing(val find: () -> Unit, val searching: Boolean, val Content: @Composable () -> Unit)

@Composable
private fun rememberAppleTvPairing(hub: DeviceHub, roomId: String): AppleTvPairing {
    val focusMgr = androidx.compose.ui.platform.LocalFocusManager.current
    val prefs = hub.prefs.devices(roomId)
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<FoundAppleTv>?>(null) }
    var pairing by remember { mutableStateOf<Pair<FoundAppleTv, AppleTvClient.Pairing>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val find = {
        searching = true; error = null; found = null
        scope.launch {
            found = runCatching { hub.discovery.appleTvs() }.onFailure { error = it.message }.getOrNull()
            searching = false
            if (found?.isEmpty() == true) error = "No Apple TV found. Make sure your phone is on the same Wi-Fi."
        }
        Unit
    }
    return AppleTvPairing(find, searching) {
        if (searching) Searching()
        found?.forEach { atv ->
            SettingsChoice(atv.name, "Tap to pair") {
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
        error?.let { Note(it, Palette.Red) }

        Leaving(pairing) { (atv, session) ->
            var pin by remember { mutableStateOf("") }
            var busy by remember { mutableStateOf(false) }
            var pinError by remember { mutableStateOf<String?>(null) }
            AppDialog(
                onDismissRequest = { session.cancel(); pairing = null },
                title = { Text("Enter the code on your TV") },
                text = {
                    Column {
                        PinField(pin, { pin = it })
                        pinError?.let { Text(it, color = Palette.Red, modifier = Modifier.padding(top = 10.dp)) }
                    }
                },
                confirmButton = {
                    AppButton(style = ButtonStyle.Quiet, enabled = pin.length == 4 && !busy, onClick = {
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
                                found = null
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
                dismissButton = { AppButton(style = ButtonStyle.Quiet, onClick = { session.cancel(); pairing = null }) { Text("Cancel") } },
            )
        }
    }
}

/**
 * Now Playing (title, artwork, position, drag to seek) comes over the Apple TV's AirPlay.
 * Most Apple TVs accept the existing pairing; some want their own, done once with a code.
 */
@Composable
private fun AirPlaySetup(hub: DeviceHub, roomId: String) {
    val status by hub.links(roomId).airplay.status.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Note(
            "Now Playing: " + when (status) {
                AirPlayStatus.CONNECTED -> "working"
                AirPlayStatus.CONNECTING -> "connecting…"
                AirPlayStatus.NEEDS_PAIRING -> "needs a one-time code"
                AirPlayStatus.OFFLINE -> "can't reach the Apple TV right now"
                AirPlayStatus.NOT_SET_UP -> "not set up"
            },
            if (status == AirPlayStatus.NEEDS_PAIRING) Palette.Amber else Palette.TextDim,
        )
        InfoButton(
            "Now Playing",
            "Lets the app show what's playing on the Apple TV, with the title, picture and a bar you can drag to skip around. It uses a second, separate pairing. If it stops showing, pair it again here.",
        )
    }
    if (status != AirPlayStatus.NOT_SET_UP) {
        AirPlayPairButton(hub, roomId, if (hub.prefs.devices(roomId).airplayCredentials == null) "Pair for Now Playing" else "Pair Now Playing again", ButtonStyle.Secondary)
    }
    // Hidden details: exactly what the Apple TV reports for what's playing.
    var showDetails by remember { mutableStateOf(false) }
    AppButton(if (showDetails) "Hide Now Playing details" else "Now Playing details", style = ButtonStyle.Quiet, small = true) { showDetails = !showDetails }
    if (showDetails) {
        var details by remember { mutableStateOf(hub.links(roomId).airplay.debug) }
        LaunchedEffect(Unit) { while (true) { details = hub.links(roomId).airplay.debug; kotlinx.coroutines.delay(1000) } }
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(details, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = Palette.TextDim)
        }
    }
}

/** Starts the Now Playing (AirPlay) pairing and asks for the code the TV shows. */
@Composable
private fun AirPlayPairButton(hub: DeviceHub, roomId: String, label: String, style: ButtonStyle) {
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<app.tvremote.core.atv.AirPlayMrp.Pairing?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AppButton(label, style = style, small = true, enabled = !busy) {
        busy = true; error = null
        scope.launch {
            runCatching { hub.links(roomId).airplay.startPairing() }
                .onSuccess { session = it }
                .onFailure { error = "Couldn't start pairing: ${it.message}" }
            busy = false
        }
    }
    error?.let { Note(it, Palette.Red) }

    Leaving(session) { s ->
        var pin by remember { mutableStateOf("") }
        var pinError by remember { mutableStateOf<String?>(null) }
        var working by remember { mutableStateOf(false) }
        AppDialog(
            onDismissRequest = { s.cancel(); session = null },
            title = { Text("Enter the code on your TV") },
            text = {
                Column {
                    PinField(pin, { pin = it })
                    pinError?.let { Text(it, color = Palette.Red, modifier = Modifier.padding(top = 10.dp)) }
                }
            },
            confirmButton = {
                AppButton(style = ButtonStyle.Quiet, enabled = pin.length == 4 && !working, onClick = {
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
            dismissButton = { AppButton(style = ButtonStyle.Quiet, onClick = { s.cancel(); session = null }) { Text("Cancel") } },
        )
    }
}

// ------------------------------------------------------------------ Samsung TV

/** Points the room at a Samsung TV and asks it to allow the app (the TV shows an Allow prompt). */
private fun chooseSamsung(hub: DeviceHub, roomId: String, ip: String, name: String?, mac: String?, scope: kotlinx.coroutines.CoroutineScope, say: (String?) -> Unit, done: () -> Unit) {
    val prefs = hub.prefs.devices(roomId)
    prefs.tvIp = ip
    prefs.tvName = name
    if (mac != null) prefs.tvMac = mac
    prefs.tvWsToken = null
    prefs.tvIpControlToken = null
    prefs.inputMethod = null
    hub.links(roomId).tv.reset()
    say("Press Allow on the TV…")
    scope.launch {
        say(runCatching { hub.links(roomId).tv.pairRemote() }.fold({ "Connected." }, { it.message }))
        if (prefs.tvMac == null) SamsungTvInfoApi.fetch(ip)?.wifiMac?.let { prefs.tvMac = it }
        done()
    }
}

@Composable
private fun SamsungCard(hub: DeviceHub, roomId: String, active: Boolean) {
    val prefs = hub.prefs.devices(roomId)
    val status by hub.links(roomId).tv.status.collectAsState()
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<FoundTv>?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    DeviceCard(
        prefs.tvName ?: "Samsung TV", statusWords(status, active), "Samsung TV", AppIcons.Tv,
        info = "If the TV can't be reached, make sure it's on and on the same Wi-Fi, then tap Find TV again. The TV may ask you to Allow the app.",
    ) {
        if (active && status == LinkStatus.OFFLINE || found != null || searching) {
            AppButton(if (searching) "Looking…" else "Find TV again", style = ButtonStyle.Secondary, small = true, enabled = !searching && !busy) {
                searching = true; msg = null
                scope.launch {
                    found = runCatching { hub.discovery.samsungTvs() }.getOrDefault(emptyList())
                    searching = false
                    if (found!!.isEmpty()) msg = "No TV found. Make sure it's on, or type its address under Advanced."
                }
            }
        }
        if (searching) Searching()
        found?.forEach { tv ->
            SettingsChoice(tv.name, tv.model) {
                found = null; busy = true
                chooseSamsung(hub, roomId, tv.ip, tv.name, tv.mac, scope, { msg = it }) { busy = false }
            }
        }
        msg?.let { Note(it) }
    }
}

@Composable
private fun SamsungAdvanced(hub: DeviceHub, roomId: String) {
    val focusMgr = androidx.compose.ui.platform.LocalFocusManager.current
    val prefs = hub.prefs.devices(roomId)
    val scope = rememberCoroutineScope()
    var manualIp by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Section("Samsung TV") {
        Note("${prefs.tvName ?: "TV"} at ${prefs.tvIp}")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppTextField(manualIp, { manualIp = it.trim() }, Modifier.weight(1f), label = "TV's address", keyboard = KeyboardType.Decimal)
            AppButton(style = ButtonStyle.Secondary, enabled = manualIp.isNotBlank() && !busy, onClick = {
                busy = true
                chooseSamsung(hub, roomId, manualIp, null, null, scope, { msg = it }) { busy = false }
            }) { Text("Use") }
        }
        Note("Only needed if Find TV doesn't see it. On the TV: Settings > General > Network > Network Status > IP settings.")

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Turning on and switching inputs", style = MaterialTheme.typography.titleSmall)
            InfoButton(
                "Turning on and switching inputs",
                "Samsung TVs have a second, more direct connection (Samsung calls it IP Remote). With it, the TV turns on and changes inputs more reliably. Without it, the app still works using the regular connection.",
            )
        }
        Note(
            if (prefs.tvIpControlToken != null) "Set up."
            else "On the TV, turn on Settings > All Settings > Connection > Network > Expert Settings > IP Remote. Then tap below and accept the prompt on the TV.",
        )
        AppButton(if (prefs.tvIpControlToken != null) "Set it up again" else "Set it up", style = ButtonStyle.Secondary, small = true, enabled = !busy) {
            busy = true
            msg = "Accept the prompt on the TV…"
            scope.launch {
                msg = runCatching { hub.links(roomId).tv.pairIpControl() }
                    .fold({ "Done." }, { "It didn't set up (${it.message}). The app still works using the regular connection." })
                busy = false
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Note("Wake-up address: ${prefs.tvMac ?: "not known yet"}")
            InfoButton("Wake-up address", "The TV's network ID (its MAC address). The app sends a wake-up signal to it to turn the TV on. It's found by itself when the TV is connected.")
        }
        msg?.let { Note(it) }
    }
}

// ------------------------------------------------------------------ Roku / Google TV / Fire TV

@Composable
private fun RokuCard(hub: DeviceHub, roomId: String, roku: TvEntry, active: Boolean) {
    val status by hub.roku.status.collectAsState()
    val player = roku.isTv == false
    DeviceCard(if (player) "Roku player" else "Roku TV", statusWords(status, active), if (player) "Roku player" else "Roku TV", if (player) AppIcons.StreamBox else AppIcons.Tv) {
        if (active && status == LinkStatus.OFFLINE) Note(
            "If buttons don't work, the Roku may be blocking apps: Settings > System > Advanced system settings > Control by mobile apps > Network access > Enabled.",
        )
        Note(
            when (roku.cecVolume) {
                true -> "Volume works from the app."
                false -> "Use the TV's own remote for volume. This TV doesn't take volume from the Roku."
                null -> "Volume hasn't been tested yet."
            },
        )
        if (player && (roku.cecPowerOn == false || roku.cecPowerOff == false)) Note(
            "The TV doesn't turn " + (if (roku.cecPowerOn == false) "on" else "off") +
                " with the Roku yet. Check SimpLink and Auto Power Sync on the TV, and the Roku's CEC settings, then test again.",
        )
        AppButton("Test power & volume", style = ButtonStyle.Secondary, small = true) { AddTv.openRoku(hub, roomId, "tests") }
    }
}

@Composable
private fun RokuAdvanced(hub: DeviceHub, roomId: String, roku: TvEntry) {
    Section(if (roku.isTv == false) "Roku player" else "Roku TV") {
        Note("At ${roku.ip}")
        Note("Buttons need the Roku to allow them: Settings > System > Advanced system settings > Control by mobile apps > Network access > Enabled.")
        AppButton("Setup guide", style = ButtonStyle.Secondary, small = true) { AddTv.openRoku(hub, roomId, "setup") }
    }
}

@Composable
private fun GoogleTvCard(hub: DeviceHub, roomId: String, tv: TvEntry, active: Boolean) {
    val status by hub.googleTv.status.collectAsState()
    DeviceCard(
        tv.serial ?: "Google TV", statusWords(status, active), "Google TV", AppIcons.Tv,
        info = "If the remote stops working (for example after the TV was reset), tap Pair again: a code shows on the TV and you type it here.",
    ) {
        if (active && status == LinkStatus.OFFLINE) hub.googleTv.lastError?.let { Note("Last problem: $it") }
        AppButton("Pair again", style = ButtonStyle.Secondary, small = true) { AddTv.openGoogleTv(hub, roomId) }
    }
}

@Composable
private fun GoogleTvAdvanced(tv: TvEntry) {
    Section("Google TV") {
        Note("At ${tv.ip}")
        Note("To turn it on from the app, the TV needs network standby on (in its power settings; some brands call it Wake on Wi-Fi or Quick start).")
    }
}

@Composable
private fun FireTvCard(hub: DeviceHub, roomId: String, entry: TvEntry, active: Boolean) {
    val status by hub.fireTv.status.collectAsState()
    val blocked = active && hub.fireTv.notAllowed
    DeviceCard(
        fireTvModel(entry.model),
        if (blocked) "Needs approving again" to Palette.Amber else statusWords(status, active),
        "Fire TV", AppIcons.Stick,
    ) {
        Note(
            when (entry.cecVolume) {
                true -> "Volume goes to the TV through the Fire TV."
                false -> "Use the TV's own remote for volume. This TV doesn't take volume from the Fire TV."
                null -> "Volume hasn't been tested yet."
            },
        )
        if (entry.cecPowerOff == false) Note("This TV doesn't turn off with the Fire TV (it shows No Signal). The app puts the Fire TV to sleep; turn the TV off with its own remote.")
        if (blocked) {
            Note("The Fire TV no longer allows this phone.", Palette.Amber)
            AppButton("Approve again", small = true) { AddTv.openFireTv(hub, roomId, "allow") }
        } else {
            if (entry.remoteToken == null) Note("Buttons can react much faster after you type a PIN from the TV once.")
            AppButton(if (entry.remoteToken == null) "Make buttons faster" else "Pair buttons again", style = if (entry.remoteToken == null) ButtonStyle.Primary else ButtonStyle.Secondary, small = true) { AddTv.openFireTv(hub, roomId, "remote") }
            AppButton("Test power & volume", style = ButtonStyle.Secondary, small = true) { AddTv.openFireTv(hub, roomId, "cec") }
        }
    }
}

@Composable
private fun FireTvAdvanced(hub: DeviceHub, roomId: String, entry: TvEntry, active: Boolean) {
    val status by hub.fireTv.status.collectAsState()
    Section("Fire TV") {
        Note("${fireTvModel(entry.model)} at ${entry.ip}")
        if (active && !hub.fireTv.notAllowed && status == LinkStatus.OFFLINE)
            hub.fireTv.lastError?.let { Note("Last problem: $it") }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppButton("Approve again", style = ButtonStyle.Secondary, small = true) { AddTv.openFireTv(hub, roomId, "allow") }
            AppButton("Setup guide", style = ButtonStyle.Secondary, small = true) { AddTv.openFireTv(hub, roomId, "setup") }
        }
        FireTvDiagnostics(hub, active)
    }
}

/** What the phone's network looked like each time a device couldn't be reached, to copy and send. */
@Composable
internal fun ConnectionLog(hub: DeviceHub) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val log = remember(open) { hub.prefs.connectionLog.joinToString("\n\n") }
    Section("Connection log") {
        Note("When a device doesn't answer, the app notes how the phone's Wi-Fi was doing. All rooms, last 12 times.")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppButton(if (open) "Hide" else "Show", style = ButtonStyle.Secondary, small = true) { open = !open }
            if (open && log.isNotBlank()) AppButton("Copy", style = ButtonStyle.Secondary, small = true) {
                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Connection log", log))
                hub.say("Copied")
            }
        }
        if (open) Text(log.ifBlank { "Nothing yet. Every device has answered." }, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, fontFamily = FontFamily.Monospace)
    }
}

/**
 * What the app sent the Fire TV to open apps and links, and what it answered. "Check Prime Video"
 * asks the Fire TV about Prime directly. Copy sends it all to the clipboard to share.
 */
@Composable
private fun FireTvDiagnostics(hub: DeviceHub, active: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    AppButton(if (open) "Hide diagnostics" else "Diagnostics", style = ButtonStyle.Quiet, small = true) { open = !open; text = hub.fireTv.diagnostics() }
    if (!open) return
    if (!active) {
        Note("Use this room's remote first, so the app is connected to its Fire TV.")
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AppButton(if (busy) "Checking…" else "Check Prime Video", style = ButtonStyle.Secondary, small = true, enabled = !busy) {
            busy = true
            scope.launch {
                text = runCatching { hub.fireTv.primeCheck() }.getOrElse { "Check failed: ${it.message}\n" + hub.fireTv.diagnostics() }
                busy = false
            }
        }
        AppButton("Copy", style = ButtonStyle.Secondary, small = true) {
            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Fire TV diagnostics", text))
            hub.say("Copied")
        }
    }
    Text(
        text.ifBlank { "Nothing yet. Open an app on the Fire TV from Apps, or tap Check Prime Video." },
        style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        fontFamily = FontFamily.Monospace,
    )
}

// ------------------------------------------------------------------------ Sonos

@Composable
private fun VizioCard(hub: DeviceHub, roomId: String, active: Boolean) {
    val d = hub.prefs.devices(roomId)
    val status by hub.vizio.status.collectAsState()
    DeviceCard(
        d.vizioName ?: "Vizio TV", statusWords(status, active), "Vizio TV", AppIcons.Tv,
        info = "The app turns this TV on and off and changes its volume directly. The Roku or Fire TV stick plugged into it still does everything else. " +
            "To turn it on from off, the TV needs Quick Start (Settings > System > Power Mode).",
    ) {
        if (active && hub.tvPanel !== hub.vizio) Note("Add the Roku or Fire TV stick to this room too. Until then the Vizio isn't used.")
        if (active && status == LinkStatus.OFFLINE) Note("If it doesn't answer while off, turn on Quick Start on the TV: Settings > System > Power Mode.")
        AppButton("Pair again", style = ButtonStyle.Secondary, small = true) { AddTv.openVizio(hub, roomId) }
    }
}

@Composable
private fun LgCard(hub: DeviceHub, roomId: String, active: Boolean) {
    val d = hub.prefs.devices(roomId)
    val status by hub.lg.status.collectAsState()
    DeviceCard(
        d.lgName ?: "LG TV", statusWords(status, active), "LG TV", AppIcons.Tv,
        info = "The app turns this TV on and off and changes its volume directly, and sees when it's turned off with its own remote. " +
            "The Roku or Fire TV stick plugged into it still does everything else. To turn it on from off, the TV needs Turn on via Wi-Fi and Quick Start+.",
    ) {
        if (active && "vizio" in hub.devicesIn(roomId)) Note("This room also has a Vizio TV paired, which takes power and volume instead. Remove one of them.")
        else if (active && hub.tvPanel !== hub.lg) Note("Add the Roku or Fire TV stick to this room too. Until then the LG isn't used.")
        if (active && status == LinkStatus.OFFLINE) Note("If it doesn't answer while off, turn on Quick Start+ on the TV: Settings > General > Additional Settings.")
        if (d.lgMacs.isEmpty()) Note("The app can't wake it from off yet. Turn the TV on once with its remote while the app is open.")
        AppButton("Pair again", style = ButtonStyle.Secondary, small = true) { AddTv.openLg(hub, roomId) }
    }
}

@Composable
private fun SonosCard(hub: DeviceHub, roomId: String, active: Boolean) {
    val prefs = hub.prefs.devices(roomId)
    val status by hub.links(roomId).sonos.status.collectAsState()
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<FoundSonos>?>(null) }
    DeviceCard(
        prefs.sonosName ?: "Sonos", statusWords(status, active), "Sonos speaker", AppIcons.Speaker,
        info = "With a Sonos, the app sets its volume exactly, on any TV input. If you moved or replaced the speaker, tap Pick a different Sonos.",
    ) {
        StartVolume(hub, roomId)
        if (active && status == LinkStatus.OFFLINE || found != null || searching) {
            AppButton(if (searching) "Looking…" else "Pick a different Sonos", style = ButtonStyle.Secondary, small = true, enabled = !searching) {
                searching = true
                scope.launch {
                    found = runCatching { hub.discovery.sonos() }.getOrDefault(emptyList())
                    searching = false
                }
            }
        }
        if (searching) Searching()
        found?.let { list ->
            if (list.isEmpty()) Note("No Sonos found. Check that your phone is on the same Wi-Fi.", Palette.Red)
            list.forEach { s ->
                SettingsChoice(s.room, s.model) {
                    prefs.sonosIp = s.ip
                    prefs.sonosName = s.room
                    hub.links(roomId).sonos.reset()
                    found = null
                }
            }
        }
    }
}

@Composable
private fun SonosAdvanced(hub: DeviceHub, roomId: String) {
    val prefs = hub.prefs.devices(roomId)
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<FoundSonos>?>(null) }
    Section("Sonos") {
        Note("${prefs.sonosName ?: "Sonos"} at ${prefs.sonosIp}")
        AppButton(if (searching) "Looking…" else "Pick a different Sonos", style = ButtonStyle.Secondary, small = true, enabled = !searching) {
            searching = true
            scope.launch {
                found = runCatching { hub.discovery.sonos() }.getOrDefault(emptyList())
                searching = false
            }
        }
        if (searching) Searching()
        found?.let { list ->
            if (list.isEmpty()) Note("No Sonos found. Check that your phone is on the same Wi-Fi.", Palette.Red)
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

/** Optional level the Sonos starts at when the app turns this room on. */
@Composable
private fun StartVolume(hub: DeviceHub, roomId: String) {
    val prefs = hub.prefs.devices(roomId)
    val scope = rememberCoroutineScope()
    var level by remember { mutableStateOf(prefs.startVolume) }
    fun save(v: Int?) { val c = v?.coerceIn(0, 100); level = c; prefs.startVolume = c }
    Toggle(
        "Start at a set volume", level != null, "When the app turns this room on", inset = false,
        info = "When you turn this room on from the app, the Sonos starts at this volume instead of wherever it was left.",
    ) { on ->
        if (!on) save(null)
        else scope.launch { save(hub.links(roomId).sonos.levelNow()?.takeIf { it > 0 } ?: 20) }
    }
    level?.let { v ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Pill("−", false) { save(v - 1) }
            Text("$v", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 6.dp))
            Pill("+", false) { save(v + 1) }
            Spacer(Modifier.weight(1f))
            Pill("Use current", false) { scope.launch { hub.links(roomId).sonos.levelNow()?.let { save(it) } } }
        }
        prefs.startVolumeLog?.let { log ->
            Text("Last time", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim, modifier = Modifier.padding(top = 6.dp))
            Text(log, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
    }
}

// ------------------------------------------------------------------ helpers

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Label(title.uppercase())
    Group(padded = true) { content() }
}

/** Small grey section label, the same as My List's, with an optional (i). */
@Composable
internal fun Label(text: String, info: String? = null) {
    Row(Modifier.padding(start = 4.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = SectionLabel)
        if (info != null) InfoButton(text.lowercase().replaceFirstChar { it.uppercase() }, info, Modifier.offset(y = (-1).dp))
    }
}

/** A small (i) that opens a short, plain explanation. */
@Composable
internal fun InfoButton(title: String, text: String, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(
        modifier.padding(start = 4.dp).size(28.dp).clip(CircleShape).clickable { open = true },
        contentAlignment = Alignment.Center,
    ) {
        Icon(AppIcons.Info, "What's this?", tint = Palette.TextDim, modifier = Modifier.size(16.dp))
    }
    Leaving(open) {
        AppDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = { Text(text, color = Palette.TextDim) },
            confirmButton = { AppButton(style = ButtonStyle.Quiet, onClick = { open = false }) { Text("Got it") } },
        )
    }
}

/** A rounded card holding rows (or, padded, free content). */
@Composable
internal fun Group(padded: Boolean = false, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(Corners.Large).background(Palette.Surface)
            .then(if (padded) Modifier.padding(16.dp) else Modifier.padding(vertical = 4.dp)),
        verticalArrangement = Arrangement.spacedBy(if (padded) 10.dp else 0.dp),
    ) { content() }
}

/** A row that opens or closes a part of the page, with a turning arrow. */
@Composable
private fun Disclosure(title: String, subtitle: String, open: Boolean, onClick: () -> Unit) {
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "turn")
    Row(
        Modifier.fillMaxWidth().padding(top = 14.dp).clip(Corners.Large).background(Palette.Surface)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        Icon(AppIcons.KeyboardArrowDown, null, tint = Palette.TextDim, modifier = Modifier.rotate(turn))
    }
}

/** A row that opens something: title, grey subtitle, and a chevron (or a word like "Rename"). */
@Composable
private fun NavRow(title: String, subtitle: String? = null, trailing: String? = null, onClick: () -> Unit) {
    // The page it opens grows out of this row.
    val spot = remember { RowSpot() }
    Row(
        Modifier.fillMaxWidth().growsFrom(spot).clickable { GrowSpot.tapped(spot.rect); onClick() }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        if (trailing != null) Text(
            trailing, style = MaterialTheme.typography.labelLarge, color = Palette.Text,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Palette.SurfaceHigh).padding(horizontal = 12.dp, vertical = 6.dp),
        )
        else Icon(AppIcons.KeyboardArrowRight, null, tint = Palette.TextDim)
    }
}

@Composable
private fun ActionRow(title: String, color: Color, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(title, color = color, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The app's pill switch: solid when on. */
@Composable
private fun Pill(label: String, on: Boolean, onClick: () -> Unit) = AppChip(label, on, onClick = onClick)

/** Something found on the Wi-Fi to pick: a raised tile in the app's style. */
@Composable
private fun SettingsChoice(title: String, subtitle: String, onClick: () -> Unit) {
    val shape = Corners.Card
    Row(
        Modifier.fillMaxWidth().tactile(shape, onClick = onClick).background(Palette.SurfaceHighest).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        Icon(AppIcons.KeyboardArrowRight, null, tint = Palette.TextDim)
    }
}

/** A setting you turn on or off, with an optional grey line and (i). */
@Composable
internal fun Toggle(label: String, value: Boolean, subtitle: String? = null, info: String? = null, inset: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(horizontal = if (inset) 16.dp else 0.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false))
                if (info != null) InfoButton(label, info)
            }
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        Spacer(Modifier.width(12.dp))
        AppSwitch(value) { Haptics.tick(); onChange(!value) }
    }
}

/** The app's own on/off switch: a soft pill with a white knob that slides over, blue when on. */
@Composable
private fun AppSwitch(on: Boolean, onClick: () -> Unit) {
    val track by animateColorAsState(if (on) Palette.Accent else Palette.SurfaceHighest, label = "track")
    val x by animateDpAsState(if (on) 20.dp else 0.dp, label = "knob")
    Box(
        Modifier.size(width = 48.dp, height = 28.dp).clip(RoundedCornerShape(50)).background(track)
            .clickable(onClick = onClick).padding(3.dp),
    ) {
        Box(Modifier.offset(x = x).size(22.dp).clip(CircleShape).background(Color.White))
    }
}


/**
 * Your YouTube TV channels: the base plan to start, tap to turn one off, and add any the list
 * doesn't have (as the show's network is spelled on its page, e.g. "Showtime").
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YouTubeTvChannelsPage(hub: DeviceHub, onBack: () -> Unit) {
    // Read here so this page redraws when a setting is saved (the screen above can skip redrawing it).
    hub.prefs.changes.collectAsState().value
    val prefs = hub.prefs
    val mine = prefs.yttvChannels
    val all = (app.tvremote.core.search.TvAirings.baseChannels + mine).distinctBy { it.lowercase() }.sortedBy { it.lowercase().removePrefix("the ") }
    var adding by remember { mutableStateOf("") }
    fun changed() { hub.library.reloadAll() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Every Settings page opens the same way: the round Back button and the page title beside it.
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton(Modifier.padding(end = 12.dp), onClick = onBack)
            Text("My YouTube TV channels", style = PageTitle, modifier = Modifier.weight(1f))
        }
        Text(
            "Starts as YouTube TV's base plan. Turn off any channel you don't get, and add any you do. Shows on these channels can be recorded.",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
        Group(padded = true) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                all.forEach { ch ->
                    val on = mine.any { it.equals(ch, true) }
                    Pill(ch, on) {
                        prefs.yttvChannels = if (on) mine.filterNot { it.equals(ch, true) }.toSet() else mine + ch
                        changed()
                    }
                }
            }
        }
        Label("ADD A CHANNEL")
        Group(padded = true) {
            AppTextField(adding, { adding = it }, label = "Channel name", placeholder = "e.g. Showtime")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Add", small = true, enabled = adding.isNotBlank()) {
                    prefs.yttvChannels = mine + adding.trim(); adding = ""; changed()
                }
                AppButton("Reset to base plan", small = true, style = ButtonStyle.Quiet) {
                    prefs.yttvChannels = app.tvremote.core.search.TvAirings.baseChannels.toSet(); changed()
                }
            }
        }
        Spacer(Modifier.height(28.dp + LocalUnderBar.current))
    }
}


/** "1st", "2nd", "3rd", "4th"… */
private fun ordinal(n: Int): String = n.toString() + when {
    n % 100 in 11..13 -> "th"
    n % 10 == 1 -> "st"
    n % 10 == 2 -> "nd"
    n % 10 == 3 -> "rd"
    else -> "th"
}

/** The grey line under an app in your list: what else it covers. */
private fun appNote(hub: DeviceHub, id: String): String? = when (id) {
    "prime" -> hub.prefs.primeChannels.sorted().takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "+ ")
    "disney" -> "Hulu titles open here"
    else -> null
}

/** Saves your apps and their order, then has every screen work out where titles play again. */
private fun saveApps(hub: DeviceHub, services: Set<String>, order: List<String>) {
    hub.prefs.myServices = services
    hub.prefs.appOrder = order.filter { it in services }
    hub.myAppsChanged()
}

/**
 * My apps: yours in your order (drag the handle to move one; the top one is used when a title is
 * on more than one), then the apps you don't have. Tap an app for its page.
 */
@Composable
private fun MyAppsPage(hub: DeviceHub, onOpen: (String) -> Unit, onBack: () -> Unit) {
    // Read here so this page redraws when a setting is saved (the screen above can skip redrawing it).
    hub.prefs.changes.collectAsState().value
    val prefs = hub.prefs
    val ranked = hub.myApps.ranked
    val others = Services.all.filter { it.apiId != "hulu" && it.apiId !in ranked }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Every Settings page opens the same way: the round Back button and the page title beside it.
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton(Modifier.padding(end = 12.dp), onClick = onBack)
            Text("My apps", style = PageTitle, modifier = Modifier.weight(1f))
        }
        Text(
            "Drag to rank. When a title is on more than one of your apps, the higher one is used for its logo and Play.",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
        Label(
            "YOUR APPS, IN ORDER",
            info = "Your apps decide what's watchable in Discover and My List, and where Play goes. When a title is on several of them, your highest one gets the logo on its card, the Play button, alerts and the notification's Play. The others are still listed on the title's page. Hulu titles open in Disney+ only when none of your other apps has them.",
        )
        Group {
            if (ranked.isEmpty()) Text("No apps yet. Add one below.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
            else RankedApps(hub, ranked, onOrder = { saveApps(hub, prefs.myServices, it) }, onOpen = onOpen)
        }
        if (others.isNotEmpty()) {
            Label("OTHER APPS")
            Group {
                others.forEach { svc ->
                    Row(
                        Modifier.fillMaxWidth().clickable { saveApps(hub, prefs.myServices + svc.apiId, ranked + svc.apiId) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Spacer(Modifier.width(26.dp))
                        AppIconImage(svc, Corners.Small, Modifier.size(36.dp), fallbackText = 9.sp)
                        Spacer(Modifier.width(12.dp))
                        Text(svc.displayName, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Icon(AppIcons.Add, "Add ${svc.displayName}", tint = Palette.Accent, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(28.dp + LocalUnderBar.current))
    }
}

private val RankRowHeight = 60.dp

/** Your apps as rows you reorder by dragging the handle on the right. */
@Composable
private fun RankedApps(hub: DeviceHub, order: List<String>, onOrder: (List<String>) -> Unit, onOpen: (String) -> Unit) {
    var list by remember(order) { mutableStateOf(order) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableStateOf(0f) }
    val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { RankRowHeight.toPx() }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Column {
        list.forEachIndexed { i, id ->
            val svc = Services.byApiId(id) ?: return@forEachIndexed
            androidx.compose.runtime.key(id) {
                val lifted = dragging == id
                val lift by animateFloatAsState(if (lifted) 1f else 0f, label = "lift")
                // Rows make way by sliding, and the one you let go of settles into its slot.
                val slot = i * rowPx
                val y by animateFloatAsState(
                    slot + if (lifted) dragY else 0f,
                    if (lifted) androidx.compose.animation.core.snap() else androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 500f),
                    label = "rankRow",
                )
                val spot = remember { RowSpot() }
                Row(
                    Modifier.fillMaxWidth().height(RankRowHeight).growsFrom(spot)
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (lifted) dragY else y - slot
                            scaleX = 1f + 0.02f * lift; scaleY = 1f + 0.02f * lift
                            shadowElevation = 10f * lift
                        }
                        .padding(horizontal = 6.dp)
                        .clip(Corners.Card)
                        .background(Palette.SurfaceHigh.copy(alpha = lift))
                        .clickable { GrowSpot.tapped(spot.rect); onOpen(id) }
                        .padding(start = 10.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${i + 1}", Modifier.width(22.dp), color = Palette.TextDim, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, textAlign = TextAlign.Center)
                    Spacer(Modifier.width(8.dp))
                    AppIconImage(svc, Corners.Small, Modifier.size(36.dp), fallbackText = 9.sp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(svc.displayName, style = MaterialTheme.typography.bodyLarge)
                        appNote(hub, id)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim) }
                    }
                    Box(
                        Modifier.size(48.dp).pointerInputDrag(
                            key = id,
                            onStart = { dragging = id; dragY = 0f; haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress) },
                            onDrag = { dy ->
                                dragY += dy
                                val cur = list.indexOf(id)
                                if (dragY > rowPx / 2 && cur in 0 until list.lastIndex) {
                                    list = list.toMutableList().apply { add(cur + 1, removeAt(cur)) }; dragY -= rowPx
                                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                } else if (dragY < -rowPx / 2 && cur > 0) {
                                    list = list.toMutableList().apply { add(cur - 1, removeAt(cur)) }; dragY += rowPx
                                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                }
                            },
                            onEnd = { dragging = null; dragY = 0f; if (list != order) onOrder(list) },
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.DragHandle, "Drag to move ${svc.displayName}", tint = Palette.TextDim, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

/**
 * One app's page: where it sits in your order (with Move up / Move down), the channels you get
 * inside it (Prime Video), and Remove or Add.
 */
@Composable
private fun AppPage(hub: DeviceHub, id: String, onBack: () -> Unit) {
    // Read here so this page redraws when a setting is saved (the screen above can skip redrawing it).
    hub.prefs.changes.collectAsState().value
    val prefs = hub.prefs
    val svc = Services.byApiId(id) ?: run { onBack(); return }
    val ranked = hub.myApps.ranked
    val at = ranked.indexOf(id)
    fun move(by: Int) {
        val to = (at + by).coerceIn(0, ranked.lastIndex)
        if (at < 0 || to == at) return
        saveApps(hub, prefs.myServices, ranked.toMutableList().apply { add(to, removeAt(at)) })
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton(Modifier.padding(end = 12.dp), onClick = onBack)
            AppIconImage(svc, Corners.Small, Modifier.size(36.dp), fallbackText = 9.sp)
            Spacer(Modifier.width(12.dp))
            Text(svc.displayName, style = PageTitle, modifier = Modifier.weight(1f))
        }
        if (at >= 0) {
            Label("RANK")
            Group(padded = true) {
                Text("${ordinal(at + 1)} of ${ranked.size}", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "When a title is on ${svc.displayName} and another of your apps, the higher one is used.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("Move up", small = true, style = ButtonStyle.Secondary, enabled = at > 0) { move(-1) }
                    AppButton("Move down", small = true, style = ButtonStyle.Secondary, enabled = at < ranked.lastIndex) { move(1) }
                }
            }
        }
        if (id == "prime") PrimeChannelsSection(hub, enabled = at >= 0)
        if (at >= 0) {
            Spacer(Modifier.height(6.dp))
            AppButton("Remove ${svc.displayName}", Modifier.fillMaxWidth(), style = ButtonStyle.Danger, icon = AppIcons.Remove) {
                saveApps(hub, prefs.myServices - id, ranked - id)
                onBack()
            }
        } else {
            AppButton("Add ${svc.displayName}", Modifier.fillMaxWidth(), icon = AppIcons.Add) {
                saveApps(hub, prefs.myServices + id, ranked + id)
            }
        }
        Spacer(Modifier.height(28.dp + LocalUnderBar.current))
    }
}

/** Channels you pay for inside Prime Video (MGM+): ticked ones count as yours and play in Prime Video. */
@Composable
private fun PrimeChannelsSection(hub: DeviceHub, enabled: Boolean) {
    // Read here so this page redraws when a setting is saved (the screen above can skip redrawing it).
    hub.prefs.changes.collectAsState().value
    val prefs = hub.prefs
    var channels by remember { mutableStateOf<List<app.tvremote.core.search.PrimeChannel>?>(null) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { channels = hub.primeChannels() }
    val mine = prefs.primeChannels
    fun has(name: String) = mine.any { app.tvremote.core.search.MyApps.channelKey(it) == app.tvremote.core.search.MyApps.channelKey(name) }
    fun toggle(name: String) {
        prefs.primeChannels = if (has(name)) mine.filterNot { app.tvremote.core.search.MyApps.channelKey(it) == app.tvremote.core.search.MyApps.channelKey(name) }.toSet() else mine + name
        hub.myAppsChanged()
    }
    Label(
        "CHANNELS IN PRIME VIDEO",
        info = "Channels like MGM+ or Starz that you pay for inside Prime Video. Their shows and movies then count as yours everywhere (My List, alerts, Discover) and play in the Prime Video app.",
    )
    Group {
        val list = channels
        when {
            !enabled -> Text("Add Prime Video to pick its channels.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
            // Loading: rows shaped like the channel rows (logo, name, check), not a line of text.
            list == null -> Column {
                repeat(5) { i ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(32.dp).skeleton(Corners.Small))
                        Spacer(Modifier.width(12.dp))
                        SkeletonLines(MaterialTheme.typography.bodyLarge, Modifier.weight(1f), width = listOf(0.5f, 0.35f, 0.6f, 0.4f, 0.45f)[i])
                        Box(Modifier.size(24.dp).skeleton(CircleShape))
                    }
                }
            }
            else -> {
                // Yours first, then the most watched; a few until you ask for all of them.
                val all = (mine.filter { m -> list.none { app.tvremote.core.search.MyApps.channelKey(it.name) == app.tvremote.core.search.MyApps.channelKey(m) } }
                    .map { app.tvremote.core.search.PrimeChannel(it, 0, null) } + list)
                    .sortedBy { if (has(it.name)) 0 else 1 }
                val shown = if (showAll) all else all.take(maxOf(10, all.count { has(it.name) }))
                shown.forEach { ch ->
                    val on = has(ch.name)
                    Row(
                        Modifier.fillMaxWidth().clickable { toggle(ch.name) }.padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ChannelIconImage(ch.name, ch.logo, Corners.Small, Modifier.size(32.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(ch.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Box(
                            Modifier.size(24.dp).clip(CircleShape).background(if (on) Palette.Accent else Palette.SurfaceHighest),
                            contentAlignment = Alignment.Center,
                        ) { if (on) Icon(AppIcons.Check, null, tint = Color.White, modifier = Modifier.size(15.dp)) }
                    }
                }
                if (all.size > shown.size) Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    AppButton("Show all ${all.size} channels", style = ButtonStyle.Quiet, small = true) { showAll = true }
                }
            }
        }
    }
}

/** Drag by this element: [onDrag] gets each vertical move in pixels. */
private fun Modifier.pointerInputDrag(key: Any, onStart: () -> Unit, onDrag: (Float) -> Unit, onEnd: () -> Unit): Modifier =
    this.then(
        Modifier.pointerInput(key) {
            detectDragGestures(
                onDragStart = { onStart() },
                onDragEnd = { onEnd() },
                onDragCancel = { onEnd() },
                onDrag = { change, amount -> change.consume(); onDrag(amount.y) },
            )
        },
    )
