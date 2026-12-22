package app.tvremote.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.tvremote.TvRemoteApp
import app.tvremote.core.roku.RokuClient
import app.tvremote.core.roku.RokuInfo
import app.tvremote.data.TvEntry
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.FoundRoku
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What "Add" was asked for: a new room (no [roomId]) or a device for a room. */
data class AddRequest(
    val roomId: String?,
    val googleTv: Boolean = false,
    /** Straight to Fire TV setup: "setup" (all of it), "allow" (approve the phone again) or "cec" (power and volume tests). */
    val fireTv: String? = null,
    /** Straight to Roku setup for a room: "setup" (all of it) or "tests" (HDMI-CEC, power and volume tests). */
    val roku: String? = null,
    /** A new room: the house it goes in (null: the house you're at). */
    val house: String? = null,
    /** Straight to Vizio pairing for a room (pairing again from Settings). */
    val vizio: Boolean = false,
    /** Straight to LG pairing for a room (pairing again from Settings). */
    val lg: Boolean = false,
)

/** Opens "Add a room" / "Add a device" over the app, from anywhere (including the floating quick remote). */
object AddTv {
    val request = mutableStateOf<AddRequest?>(null)
    val showing: Boolean get() = request.value != null

    /** [roomId] null: a new room, then its first device. Otherwise a device for that room. */
    fun open(@Suppress("UNUSED_PARAMETER") hub: DeviceHub, roomId: String? = null, house: String? = null) {
        request.value = AddRequest(roomId, house = house)
        val app = TvRemoteApp.instance
        // MainActivity is singleTask: this brings it forward (or starts it) with the flow up.
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Straight to Google TV setup for a room (pairing again from Settings). */
    fun openGoogleTv(hub: DeviceHub, roomId: String) {
        open(hub, roomId)
        request.value = AddRequest(roomId, googleTv = true)
    }

    /** Straight to Fire TV setup for a room: [part] is "setup", "allow", "remote" or "cec" (see [AddRequest.fireTv]). */
    fun openFireTv(hub: DeviceHub, roomId: String, part: String = "setup") {
        open(hub, roomId)
        request.value = AddRequest(roomId, fireTv = part)
    }

    /** Straight to Vizio pairing for a room (Pair again in Settings). */
    fun openVizio(hub: DeviceHub, roomId: String) {
        open(hub, roomId)
        request.value = AddRequest(roomId, vizio = true)
    }

    /** Straight to LG pairing for a room (Pair again in Settings). */
    fun openLg(hub: DeviceHub, roomId: String) {
        open(hub, roomId)
        request.value = AddRequest(roomId, lg = true)
    }

    /** Straight to Roku setup for a room: [part] is "setup" or "tests" (see [AddRequest.roku]). */
    fun openRoku(hub: DeviceHub, roomId: String, part: String = "setup") {
        open(hub, roomId)
        request.value = AddRequest(roomId, roku = part)
    }

    fun close() { request.value = null }
}

private enum class AddDeviceStep { NAME_ROOM, KIND, APPLE_TV, TV, TV_EXTRAS, INPUT, SONOS, ROKU, GOOGLE_TV, FIRE_TV, VIZIO, LG, DONE }

/**
 * Adding to a room: name a new room, pick a kind of device, then the same guided steps as the
 * first-run setup for that device (they work on the room the remote is in, which this switches to).
 */
@Composable
fun AddDeviceFlow(hub: DeviceHub, req: AddRequest, onFinished: () -> Unit) {
    var roomId by rememberSaveable { mutableStateOf(req.roomId) }
    var step by rememberSaveable {
        mutableStateOf(
            when {
                req.roomId == null -> AddDeviceStep.NAME_ROOM
                req.googleTv -> AddDeviceStep.GOOGLE_TV
                req.fireTv != null -> AddDeviceStep.FIRE_TV
                req.roku != null -> AddDeviceStep.ROKU
                req.vizio -> AddDeviceStep.VIZIO
                req.lg -> AddDeviceStep.LG
                else -> AddDeviceStep.KIND
            },
        )
    }
    var added by rememberSaveable { mutableStateOf("") }
    // The device steps act on the active room.
    LaunchedEffect(roomId) { roomId?.let { if (hub.activeTvId.value != it) hub.switchTo(it) } }

    // A Roku, Google TV or Fire TV has a setup of its own: it slides in like the next step, and
    // out again to the list or the end.
    val own = when (step) { AddDeviceStep.ROKU, AddDeviceStep.GOOGLE_TV, AddDeviceStep.FIRE_TV -> step; else -> null }
    // The list stays as it was while it slides away.
    val listed = remember { arrayOf(step) }
    if (own == null) listed[0] = step
    AnimatedContent(own, transitionSpec = { stepMotion { if (it == null && step != AddDeviceStep.DONE) 0 else if (it == null) 2 else 1 } }, label = "deviceSetup") { kind ->
        when (kind) {
            null -> AddDeviceSteps(hub, req, listed[0], roomId, added, onRoom = { roomId = it }, onAdded = { added = it }, onStep = { step = it }, onFinished = onFinished)
            AddDeviceStep.ROKU -> AddTvWizard(hub, roomId, testsOnly = req.roku == "tests") { ok ->
                when {
                    req.roku != null -> onFinished()
                    ok -> { step = AddDeviceStep.DONE; added = if (hub.roku.isPlayer) "Roku" else "Roku TV" }
                    else -> step = AddDeviceStep.KIND // backed out before adding: back to the list of devices
                }
            }
            AddDeviceStep.GOOGLE_TV -> roomId?.let { id ->
                GoogleTvWizard(hub, id) { ok ->
                    if (ok) { added = "Google TV"; step = AddDeviceStep.DONE }
                    else if (req.googleTv) onFinished() else step = AddDeviceStep.KIND
                }
            }
            else -> roomId?.let { id ->
                FireTvWizard(hub, id, startAt = req.fireTv?.takeIf { it != "setup" }) { ok ->
                    if (req.fireTv != null) onFinished()
                    else if (ok) { added = "Fire TV"; step = AddDeviceStep.DONE }
                    else step = AddDeviceStep.KIND
                }
            }
        }
    }
}

/** The steps of [AddDeviceFlow] that aren't a setup of their own: the room, the list of devices, and the shorter ones. */
@Composable
private fun AddDeviceSteps(
    hub: DeviceHub, req: AddRequest, step: AddDeviceStep, roomId: String?, added: String,
    onRoom: (String) -> Unit, onAdded: (String) -> Unit, onStep: (AddDeviceStep) -> Unit, onFinished: () -> Unit,
) {
    BackHandler {
        when (step) {
            AddDeviceStep.NAME_ROOM, AddDeviceStep.DONE -> onFinished()
            AddDeviceStep.KIND -> if (req.roomId == null && roomId != null) onFinished() else onFinished()
            else -> onStep(AddDeviceStep.KIND)
        }
    }
    Column(Modifier.fillMaxSize().background(Palette.Background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            AppButton(style = ButtonStyle.Quiet, small = true, onClick = onFinished) { Text(if (step == AddDeviceStep.DONE) "Close" else "Cancel") }
        }
        AnimatedContent(step, transitionSpec = { stepMotion { it.ordinal } }, label = "adddevice", modifier = Modifier.weight(1f)) { s -> SetupStep {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (s) {
                    AddDeviceStep.NAME_ROOM -> {
                        var name by rememberSaveable { mutableStateOf("") }
                        var house by rememberSaveable { mutableStateOf(req.house ?: hub.hereHouse.value ?: hub.houseOf(hub.activeTvId.value)) }
                        Spacer(Modifier.height(24.dp))
                        Title("Name the room", "For example Bedroom, or Living Room. You'll pick it at the top of the remote.")
                        TextInput(name, { name = it }, "e.g. Bedroom")
                        if (hub.hasHouses) {
                            Text("In which house?", style = MaterialTheme.typography.titleSmall, color = Palette.TextDim)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                hub.prefs.houses.forEach { h ->
                                    AppButton(h.name, style = if (h.id == house) ButtonStyle.Primary else ButtonStyle.Quiet, small = true) { house = h.id }
                                }
                            }
                        }
                        Primary("Next", enabled = name.isNotBlank()) {
                            onRoom(hub.addRoom(name, house))
                            onStep(AddDeviceStep.KIND)
                        }
                    }
                    AddDeviceStep.KIND -> {
                        val have = roomId?.let { hub.devicesIn(it) }.orEmpty()
                        Spacer(Modifier.height(24.dp))
                        Title("Add a device to ${roomId?.let { hub.roomName(it) } ?: "this room"}", "Be on the same Wi-Fi as the device. Setup finds it for you.")
                        Choice("Apple TV", if ("appletv" in have) "Replaces this room's Apple TV" else "A code shows on the TV; you type it here") { onStep(AddDeviceStep.APPLE_TV) }
                        Choice("Samsung TV", if ("samsung" in have) "Replaces this room's TV" else "Power, inputs and volume, and turning it on with everything else") { onStep(AddDeviceStep.TV) }
                        Choice("Roku TV", if ("roku" in have) "Replaces this room's Roku" else if ("googletv" in have) "Replaces this room's Google TV" else if ("firetv" in have) "Replaces this room's Fire TV" else "TCL, Hisense, onn. and other TVs with Roku built in") { onStep(AddDeviceStep.ROKU) }
                        Choice("Google TV", if ("googletv" in have) "Replaces this room's Google TV" else if ("firetv" in have) "Replaces this room's Fire TV" else "Sony, TCL, Hisense and other TVs with Google TV, and Chromecast with Google TV") { onStep(AddDeviceStep.GOOGLE_TV) }
                        val smartHere = listOf("roku", "googletv", "firetv").firstOrNull { it in have }
                        Choice(
                            "Fire TV Stick",
                            if (smartHere != null) "Replaces this room's ${deviceName(smartHere)}" else "Fire TV Stick, Fire TV Cube and Fire TV. Works with any TV, old ones too",
                        ) { onStep(AddDeviceStep.FIRE_TV) }
                        Choice(
                            "Vizio TV",
                            if ("vizio" in have) "Pairs this room's Vizio again" else "Turns a Vizio on and off and sets its volume, for a Roku or Fire TV stick plugged into it",
                        ) { onStep(AddDeviceStep.VIZIO) }
                        Choice(
                            "LG TV",
                            if ("lg" in have) "Pairs this room's LG again" else "Turns an LG on and off and sets its volume, for a Roku or Fire TV stick plugged into it",
                        ) { onStep(AddDeviceStep.LG) }
                        Choice("Sonos", "Exact volume for this room") { onStep(AddDeviceStep.SONOS) }
                    }
                    AddDeviceStep.APPLE_TV -> AppleTvStep(hub) { onAdded("Apple TV"); onStep(AddDeviceStep.INPUT) }
                    AddDeviceStep.TV -> TvStep(hub) { onAdded("Samsung TV"); onStep(AddDeviceStep.TV_EXTRAS) }
                    AddDeviceStep.TV_EXTRAS -> TvExtrasStep(hub) { onStep(AddDeviceStep.INPUT) }
                    AddDeviceStep.INPUT -> InputStep(hub) { onStep(AddDeviceStep.DONE) }
                    AddDeviceStep.SONOS -> SonosStep(hub) { onAdded("Sonos"); onStep(AddDeviceStep.DONE) }
                    AddDeviceStep.VIZIO -> VizioStep(hub) { ok ->
                        if (req.vizio) onFinished()
                        else if (ok) { onAdded("Vizio TV"); onStep(AddDeviceStep.DONE) }
                        else onStep(AddDeviceStep.KIND)
                    }
                    AddDeviceStep.LG -> LgStep(hub) { ok ->
                        if (req.lg) onFinished()
                        else if (ok) { onAdded("LG TV"); onStep(AddDeviceStep.DONE) }
                        else onStep(AddDeviceStep.KIND)
                    }
                    AddDeviceStep.ROKU, AddDeviceStep.GOOGLE_TV, AddDeviceStep.FIRE_TV -> Unit
                    AddDeviceStep.DONE -> {
                        Spacer(Modifier.height(24.dp))
                        val more = "Add another device to ${roomId?.let { hub.roomName(it) } ?: "this room"}, or start using its remote."
                        // A Roku, Google TV or Fire TV already had its moment at the end of its own setup.
                        if (added.isBlank()) Title("Nothing added yet", more)
                        else AllSet("$added added", more, celebrate = "Roku" !in added && added != "Google TV" && added != "Fire TV",
                            // A speaker doesn't make a room; a TV or a box does.
                            house = roomId?.takeIf { added != "Sonos" }?.let { id -> { MoveIn(hub, id, news = "Roku" !in added && added != "Google TV" && added != "Fire TV") } })
                        Primary("Add another device") { onStep(AddDeviceStep.KIND) }
                        Secondary("Done", onClick = onFinished)
                    }
                }
            }
        } }
    }
}

private enum class AddStep { KIND, FIND, CONTROL, NAME, CEC, POWER, VOLUME, DONE }

/**
 * Guided setup for another TV, in the same style as the first-run setup: each step finds
 * things by itself, says exactly what to press on the TV, checks it worked, and has a way out.
 * Today that's a Roku TV; Google TV slots in as another kind later.
 */
@Composable
fun AddTvWizard(hub: DeviceHub, roomId: String? = null, testsOnly: Boolean = false, onFinished: (added: Boolean) -> Unit) {
    var step by rememberSaveable {
        mutableStateOf(
            when {
                testsOnly -> if (hub.roku.isPlayer) AddStep.CEC else AddStep.POWER
                roomId != null -> AddStep.FIND
                else -> AddStep.KIND
            },
        )
    }
    var ip by rememberSaveable { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<RokuInfo?>(null) }
    var savedName by rememberSaveable { mutableStateOf("") }
    val steps = AddStep.entries
    // A Roku added before the app told players from TVs: find out which it is before testing.
    LaunchedEffect(Unit) {
        if (testsOnly && hub.roku.entry?.isTv == null) {
            runCatching { hub.roku.refresh() }
            if (hub.roku.isPlayer && step == AddStep.POWER) step = AddStep.CEC
        }
    }

    fun back() {
        when (step) {
            // Nothing is saved before the name step: backing out here adds nothing.
            AddStep.KIND -> onFinished(false)
            AddStep.FIND -> if (roomId != null) onFinished(false) else step = AddStep.KIND
            AddStep.CONTROL -> step = AddStep.FIND
            AddStep.NAME -> step = AddStep.CONTROL
            AddStep.CEC, AddStep.POWER, AddStep.VOLUME, AddStep.DONE -> onFinished(true) // the TV is saved by now
        }
    }
    BackHandler { back() }

    Column(Modifier.fillMaxSize().background(Palette.Background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (step == AddStep.KIND) AppIconButton(AppIcons.Close, "Cancel") { back() } else BackButton { back() }
            StepBar(step.ordinal / (steps.size - 1f), steps.size - 1, Modifier.weight(1f).padding(horizontal = 12.dp))
        }
        AnimatedContent(step, transitionSpec = { stepMotion { it.ordinal } }, label = "addtv", modifier = Modifier.weight(1f)) { s -> SetupStep {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (s) {
                    AddStep.KIND -> KindStep { step = AddStep.FIND }
                    AddStep.FIND -> FindRokuStep(hub) { found -> ip = found.ip; info = found.info; step = AddStep.CONTROL }
                    AddStep.CONTROL -> ip?.let { ControlStep(it) { step = AddStep.NAME } }
                    AddStep.NAME -> ip?.let {
                        if (roomId != null) LaunchedEffect(it) {
                            // Adding to a room: the room already has a name.
                            hub.setRoomRoku(roomId, TvEntry(id = roomId, kind = "roku", name = hub.roomName(roomId), ip = it, serial = info?.serial, mac = info?.mac, isTv = info?.isTv))
                            savedName = hub.roomName(roomId)
                            step = if (info?.isTv != false) AddStep.POWER else AddStep.CEC
                        } else NameStep(hub, it, info) { name, isTv ->
                            savedName = name
                            step = if (isTv) AddStep.POWER else AddStep.CEC
                        }
                    }
                    AddStep.CEC -> CecStep { step = AddStep.POWER }
                    AddStep.POWER -> {
                        val id = hub.roku.entry?.id
                        if (hub.roku.isPlayer && id != null) PlayerPowerStep(hub, id) { step = AddStep.VOLUME }
                        else PowerStep(hub) { step = AddStep.VOLUME }
                    }
                    AddStep.VOLUME -> hub.roku.entry?.id?.let { id ->
                        RokuVolumeStep(hub, id) { if (testsOnly) onFinished(true) else step = AddStep.DONE }
                    }
                    AddStep.DONE -> AddDone(hub, savedName.ifBlank { hub.activeName }) { onFinished(true) }
                }
            }
        } }
    }
}

@Composable
private fun KindStep(onRoku: () -> Unit) {
    Spacer(Modifier.height(24.dp))
    Title("Add a TV", "Pick the kind of TV. The remote, Watch and My List all work on it the same way.")
    Choice("Roku TV", "TCL, Hisense, onn., Sharp and other TVs with Roku built in. Roku streaming sticks work too.", onClick = onRoku)
}

@Composable
private fun FindRokuStep(hub: DeviceHub, onFound: (FoundRoku) -> Unit) {
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<List<FoundRoku>?>(null) }
    var scanTick by remember { mutableIntStateOf(0) }
    var manual by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(scanTick) {
        found = null
        found = runCatching { hub.discovery.rokus(timeoutMs = 3500) }.getOrDefault(emptyList())
            .sortedByDescending { it.info.isTv }
    }

    Title("Find the Roku TV", "Make sure it's on and on the same Wi-Fi as this phone.")
    val list = found
    when {
        checking -> Working("Checking that address…")
        list == null -> Working("Looking for Roku TVs…")
        manual || list.isEmpty() -> {
            if (list.isEmpty() && !manual) Problem("Couldn't find a Roku automatically. You can type its address instead.")
            Numbered(
                "On the Roku TV remote, press Home.",
                "Go to Settings > Network > About.",
                "Note the IP address (looks like 192.168.1.40).",
            )
            TextInput(typed, { typed = it.trim() }, "Roku IP address", KeyboardType.Decimal)
            Primary("Connect", enabled = typed.count { it == '.' } == 3) {
                checking = true; error = null
                scope.launch {
                    val r = runCatching { RokuClient(typed).deviceInfo() }
                    checking = false
                    r.onSuccess { onFound(FoundRoku(typed, it)) }
                        .onFailure { error = "Nothing answered at $typed. Check the address, and that the TV is on." }
                }
            }
            Secondary("Search again") { manual = false; scanTick++ }
        }
        else -> {
            Text("Which one?", style = MaterialTheme.typography.titleMedium)
            list.forEach { r ->
                Choice(r.info.name, "${r.info.model} · ${r.ip}${if (!r.info.isTv) " · streaming player" else ""}") { onFound(r) }
            }
            Secondary("Type the address instead") { manual = true }
            Secondary("Search again") { scanTick++ }
        }
    }
    error?.let { Problem(it) }
}

/** Checks that the TV takes key presses, and walks through the one setting if it doesn't. */
@Composable
private fun ControlStep(ip: String, onDone: () -> Unit) {
    var allowed by remember { mutableStateOf<Boolean?>(null) }
    var unreachable by remember { mutableStateOf(false) }
    LaunchedEffect(ip) {
        // Keeps checking, so the moment the setting is changed on the TV this step moves on.
        while (true) {
            val r = runCatching { RokuClient(ip).canControl() }
            unreachable = r.isFailure
            allowed = r.getOrNull()
            if (allowed == true) break
            delay(3000)
        }
    }
    Title("Let the app press buttons", "Roku TVs only take remote presses from phone apps when one setting allows it.")
    when (allowed) {
        null -> Working(if (unreachable) "Can't reach the TV right now. Retrying…" else "Checking…")
        true -> {
            Success("The TV takes the app's button presses")
            LaunchedEffect(Unit) { delay(900); onDone() }
            Primary("Continue", onClick = onDone)
        }
        false -> {
            Numbered(
                "On the Roku TV remote, press Home.",
                "Go to Settings > System > Advanced system settings.",
                "Open Control by mobile apps, then Network access.",
                "Choose Enabled. (Permissive also works.)",
            )
            Working("Waiting for the change. This moves on by itself.")
        }
    }
}

@Composable
private fun NameStep(hub: DeviceHub, ip: String, info: RokuInfo?, onSaved: (String, Boolean) -> Unit) {
    var name by rememberSaveable { mutableStateOf(info?.name?.takeIf { it.isNotBlank() && !it.startsWith("Roku", true) } ?: "Bedroom") }
    Title("Name this TV", "This is what you'll pick when you switch TVs.")
    TextInput(name, { name = it }, "e.g. Bedroom")
    Primary("Save", enabled = name.isNotBlank()) {
        val serial = info?.serial
        val entry = TvEntry(
            id = "roku-" + (serial ?: ip.replace('.', '-')),
            kind = "roku",
            name = name.trim(),
            ip = ip,
            serial = serial,
            mac = info?.mac,
            isTv = info?.isTv,
        )
        hub.addTv(entry)
        onSaved(entry.name, info?.isTv != false)
    }
}

/** Fast TV start lets the app turn the TV on from off; this step explains it and can test it. */
@Composable
private fun PowerStep(hub: DeviceHub, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Boolean?>(null) }
    Title("Turning it on from the app", "So the app can turn the TV on when it's off, turn on Fast TV start. It uses a little more power while the TV is off.")
    Numbered(
        "On the Roku TV remote, press Home.",
        "Go to Settings > System > Power.",
        "Turn on Fast TV start (on some TVs it's called Fast TV start or Quick start).",
    )
    when {
        testing != null -> Working(testing!!)
        result == true -> {
            Success("The app turned the TV off and back on")
            Primary("Continue", onClick = onDone)
        }
        else -> {
            if (result == false) Problem("The TV didn't come back on. Check that Fast TV start is on, then test again.")
            Primary("Test it: turn off, then back on") {
                result = null
                scope.launch {
                    testing = "Turning the TV off…"
                    runCatching { hub.roku.powerOff() }
                    for (i in 12 downTo 1) { testing = "Turning it back on in $i…"; delay(1000) }
                    testing = "Turning it on…"
                    val ok = runCatching { hub.roku.powerOn(); hub.roku.waitUntilOn(30_000) }.getOrDefault(false)
                    testing = null
                    result = ok
                }
            }
            Secondary("Skip the test", onClick = onDone)
        }
    }
}

/**
 * A Roku player (not a Roku TV) reaches the TV's power and volume only through the HDMI cable
 * (HDMI-CEC). It has to be on at both ends: on the Roku and on the TV (LG calls it SimpLink).
 */
@Composable
private fun CecStep(onDone: () -> Unit) {
    Title(
        "Let the Roku control the TV",
        "This Roku is a streaming player, so it turns the TV on and off and changes its volume through the HDMI cable (HDMI-CEC). That has to be on at both ends.",
    )
    Text("On the Roku", style = MaterialTheme.typography.titleMedium)
    Numbered(
        "On the Roku remote, press Home.",
        "Go to Settings > System > Control other devices (CEC).",
        "Turn on 1-Touch Play, Power on other devices (TV power) and TV volume. Turn on Power off other devices too, if it's listed.",
        "In Settings > System > Power, turn off Auto power savings if it's there, so the Roku keeps listening while it's idle.",
    )
    Text("On an LG TV (SimpLink)", style = MaterialTheme.typography.titleMedium)
    Numbered(
        "On the LG remote, press the Settings (gear) button, then choose All Settings.",
        "Go to General > Devices > HDMI Settings. On older LGs it's General > SimpLink, or the SimpLink button on the remote.",
        "Turn on SimpLink (HDMI-CEC).",
        "Turn on Auto Power Sync (on some LGs: Sync Power On), so the TV turns on and off with the Roku.",
    )
    Text(
        "Other brands call it Anynet+ (Samsung), Bravia Sync (Sony), or CEC (Vizio, TCL, Hisense). Also plug the Roku's power into the wall, not the TV's USB port: a USB-powered Roku shuts off with the TV and can't turn it back on.",
        color = Palette.TextDim,
    )
    Primary("Done, test it", onClick = onDone)
}

/** Roku player: turns it off, then wakes it, asking at each step whether the TV followed. Saves the answers. */
@Composable
private fun PlayerPowerStep(hub: DeviceHub, roomId: String, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf("start") } // start, waiting, off, on, finished
    var offWorks by remember { mutableStateOf<Boolean?>(null) }
    var onWorks by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun wake() {
        scope.launch {
            stage = "waiting"
            delay(3000)
            val r = runCatching { hub.roku.powerOn() }
            if (r.isFailure) { error = r.exceptionOrNull()?.message; onWorks = false; stage = "finished"; return@launch }
            delay(7000)
            stage = "on"
        }
    }

    Title("Test power", "The app turns the TV off through the Roku, then back on. Watch the TV.")
    when (stage) {
        "start" -> {
            Primary("Turn it off") {
                error = null
                scope.launch {
                    stage = "waiting"
                    val r = runCatching { hub.roku.powerOff() }
                    if (r.isFailure) { error = r.exceptionOrNull()?.message; stage = "start" } else { delay(4000); stage = "off" }
                }
            }
            Secondary("Skip the test", onClick = onDone)
        }
        "waiting" -> Working("Sending…")
        "off" -> {
            Text("Did the TV turn off?", style = MaterialTheme.typography.titleMedium)
            Primary("Yes, it's off") { offWorks = true; hub.setFireTvCec(roomId, powerOff = true); wake() }
            Secondary("No, it's still on") { offWorks = false; hub.setFireTvCec(roomId, powerOff = false); wake() }
        }
        "on" -> {
            Text("Did the TV come on and show the Roku?", style = MaterialTheme.typography.titleMedium)
            Primary("Yes") { onWorks = true; hub.setFireTvCec(roomId, powerOn = true); stage = "finished" }
            Secondary("No") { onWorks = false; hub.setFireTvCec(roomId, powerOn = false); stage = "finished" }
        }
        else -> {
            if (offWorks != false && onWorks == true) Success("Power works both ways")
            if (offWorks == false) Problem(
                "The TV didn't turn off with the Roku. Check Power off other devices on the Roku, and SimpLink with Auto Power Sync on the LG (previous step), then test again.",
            )
            if (onWorks == false) Problem(
                "The TV didn't come on with the Roku. Check 1-Touch Play on the Roku, and SimpLink with Auto Power Sync on the LG. If the Roku is powered from the TV's USB port, plug it into the wall instead. Until then, turn the TV on with its own remote; the app's other buttons still work.",
            )
            Primary("Continue", onClick = onDone)
            Secondary("Test again") { stage = "start"; offWorks = null; onWorks = null; error = null }
        }
    }
    error?.let { Problem(it) }
}

/** Sends volume up then down and asks whether the TV's volume moved; saves the answer for the room. */
@Composable
private fun RokuVolumeStep(hub: DeviceHub, roomId: String, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val player = hub.roku.isPlayer
    var stage by remember { mutableStateOf("start") } // start, sending, ask, yes, no
    var error by remember { mutableStateOf<String?>(null) }

    Title("Test volume", "The app turns the volume up 3 steps, then back down 3. Watch the TV for its volume bar.")
    when (stage) {
        "start" -> {
            Primary("Test volume") {
                error = null
                scope.launch {
                    stage = "sending"
                    // Straight to the Roku, so an earlier "no" doesn't block the test.
                    val r = runCatching {
                        repeat(3) { hub.roku.key("VolumeUp"); delay(400) }
                        delay(1200)
                        repeat(3) { hub.roku.key("VolumeDown"); delay(400) }
                    }
                    if (r.isFailure) { error = r.exceptionOrNull()?.message; stage = "start" } else stage = "ask"
                }
            }
            Secondary("Skip the test", onClick = onDone)
        }
        "sending" -> Working("Volume up… then down…")
        "ask" -> {
            Text("Did the TV's volume go up and back down?", style = MaterialTheme.typography.titleMedium)
            Primary("Yes") { hub.setFireTvCec(roomId, volume = true); stage = "yes" }
            Secondary("No, nothing changed") { stage = "no" }
        }
        "yes" -> {
            Success("Volume works from the app")
            Text("The volume buttons and the phone's own volume keys (while the app is open) change the TV's volume.", color = Palette.TextDim)
            Primary("Continue", onClick = onDone)
        }
        else -> {
            Problem(if (player) "The TV didn't take volume from the Roku." else "The volume didn't change.")
            Text("Things to try, then test again:", style = MaterialTheme.typography.titleMedium)
            if (player) Numbered(
                "On the Roku: Settings > System > Control other devices (CEC), and turn on TV volume.",
                "On the LG: Settings > All Settings > General > Devices > HDMI Settings, and turn on SimpLink (HDMI-CEC).",
                "If sound goes to a soundbar or receiver, turn on its HDMI-CEC too (or test with the TV's own speakers).",
                "Unplug the TV and the Roku from the wall for a minute, then plug them back in. CEC sometimes needs this after it's turned on.",
            ) else Numbered(
                "If sound goes to a soundbar or receiver, turn on HDMI-CEC (ARC) on it and on the Roku TV: Settings > System > Control other devices (CEC).",
                "Check that Control by mobile apps > Network access is Enabled (Settings > System > Advanced system settings).",
            )
            Primary("Test again") { stage = "start" }
            Secondary("Use the TV's remote for volume") { hub.setFireTvCec(roomId, volume = false); onDone() }
        }
    }
    error?.let { Problem(it) }
}

@Composable
private fun AddDone(hub: DeviceHub, name: String, onFinished: () -> Unit) {
    Spacer(Modifier.height(24.dp))
    AllSet("$name is ready") { MoveIn(hub, hub.activeTvId.value) }
    Numbered(
        "The remote now controls $name.",
        "To switch TVs, tap the TV button at the top right.",
        "Discover and My List are the same everywhere. Play sends the show to whichever TV you picked.",
    )
    Primary("Start using it", onClick = onFinished)
}
