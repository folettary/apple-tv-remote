package app.tvremote.ui

import android.os.Build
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
import app.tvremote.core.adb.AdbConnection
import app.tvremote.core.adb.AdbNotAllowedException
import app.tvremote.core.firetv.FireTv
import app.tvremote.core.firetv.FtvKey
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.FoundFireTv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class FtvStep { PREP, FIND, ALLOW, REMOTE, CEC, POWER, VOLUME, DONE }

/**
 * Guided Fire TV setup for a room: turn on ADB debugging, find the Fire TV, allow this phone on
 * the TV, set up HDMI-CEC, then test that power and volume reach the TV. Each step checks its own
 * result and has a way out. [startAt] "allow" skips to approving the phone again; "cec" to the tests, "remote" to the PIN for faster buttons.
 */
@Composable
fun FireTvWizard(hub: DeviceHub, roomId: String, startAt: String? = null, onFinished: (added: Boolean) -> Unit) {
    val existing = hub.prefs.extraTvs.firstOrNull { it.id == roomId && it.kind == "firetv" }
    var step by rememberSaveable {
        mutableStateOf(
            when {
                startAt == "cec" && existing != null -> FtvStep.CEC
                startAt == "remote" && existing != null -> FtvStep.REMOTE
                startAt == "allow" && existing != null -> FtvStep.ALLOW
                else -> FtvStep.PREP
            },
        )
    }
    var ip by rememberSaveable { mutableStateOf(existing?.ip) }
    var saved by rememberSaveable { mutableStateOf(existing != null) }

    fun back() {
        when (step) {
            FtvStep.PREP -> onFinished(saved)
            FtvStep.FIND -> step = FtvStep.PREP
            FtvStep.ALLOW -> if (startAt == "allow") onFinished(saved) else step = FtvStep.FIND
            FtvStep.REMOTE -> if (startAt == "remote") onFinished(saved) else step = FtvStep.ALLOW
            FtvStep.CEC -> if (startAt == "cec") onFinished(saved) else step = FtvStep.REMOTE
            FtvStep.POWER -> step = FtvStep.CEC
            FtvStep.VOLUME -> step = FtvStep.POWER
            FtvStep.DONE -> onFinished(saved)
        }
    }
    BackHandler { back() }

    Column(Modifier.fillMaxSize().background(Palette.Background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (step == FtvStep.PREP) AppIconButton(AppIcons.Close, "Cancel") { back() } else BackButton { back() }
            StepBar(step.ordinal / (FtvStep.entries.size - 1f), FtvStep.entries.size - 1, Modifier.weight(1f).padding(horizontal = 12.dp))
        }
        AnimatedContent(step, transitionSpec = { stepMotion { it.ordinal } }, label = "ftv", modifier = Modifier.weight(1f)) { s -> SetupStep {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (s) {
                    FtvStep.PREP -> FireTvPrepStep { step = FtvStep.FIND }
                    FtvStep.FIND -> FindFireTvStep(hub) { found -> ip = found.host; step = FtvStep.ALLOW }
                    FtvStep.ALLOW -> ip?.let { addr ->
                        AllowFireTvStep(addr, hub, onBack = { step = FtvStep.FIND }) { serial, model ->
                            hub.setRoomFireTv(roomId, addr, serial, model)
                            saved = true
                            step = if (startAt == "allow") FtvStep.DONE else FtvStep.REMOTE
                        }
                    }
                    FtvStep.REMOTE -> ip?.let { addr ->
                        FireTvRemoteStep(addr, hub, roomId) { if (startAt == "remote") onFinished(saved) else step = FtvStep.CEC }
                    }
                    FtvStep.CEC -> FireTvCecStep { step = FtvStep.POWER }
                    FtvStep.POWER -> FireTvPowerStep(hub, roomId) { step = FtvStep.VOLUME }
                    FtvStep.VOLUME -> FireTvVolumeStep(hub, roomId) { step = FtvStep.DONE }
                    FtvStep.DONE -> {
                        val e = hub.prefs.extraTvs.firstOrNull { it.id == roomId }
                        Spacer(Modifier.height(24.dp))
                        AllSet("${hub.roomName(roomId)}'s Fire TV is ready") { MoveIn(hub, roomId) }
                        Numbered(
                            "The remote controls it: arrows, select, back, home, play/pause and skipping.",
                            "Apps opens your streaming apps on it. Typing goes into its search boxes.",
                            "Play in Discover and My List sends shows and movies to it when this room is picked.",
                            "Power wakes it, and the TV comes on with it." +
                                if (e?.cecPowerOff == false) " Turning off puts the Fire TV to sleep, but this TV stays on, so use its remote to turn it off." else "",
                            if (e?.cecVolume == false) "Volume: use the TV's own remote. This TV doesn't take volume from the Fire TV."
                            else "Volume buttons and the phone's volume keys change the TV's volume.",
                        )
                        Primary("Continue") { onFinished(true) }
                    }
                }
            }
        } }
    }
}

/** Turning on ADB debugging on the Fire TV, and how to tell a Fire TV that can't do it. */
@Composable
private fun FireTvPrepStep(onNext: () -> Unit) {
    var help by remember { mutableStateOf(false) }
    Title(
        "Get the Fire TV ready",
        "The app controls a Fire TV through a setting Amazon calls ADB debugging. You turn it on once, with the Fire TV remote. Takes about a minute.",
    )
    Text("1. Unlock Developer options", style = MaterialTheme.typography.titleMedium)
    Numbered(
        "Press Home on the Fire TV remote, then open Settings (the gear at the right end of the top row).",
        "Go to My Fire TV, then About.",
        "With the top line highlighted (the Fire TV's name, like Fire TV Stick 4K), press the middle Select button 7 times.",
        "A message says you're now a developer (or that you already are). Press Back once.",
    )
    Text("2. Turn on ADB debugging", style = MaterialTheme.typography.titleMedium)
    Numbered(
        "Still in My Fire TV, open Developer options.",
        "Turn ADB debugging on. If asked, confirm with OK.",
        "Leave \"Apps from Unknown Sources\" alone. The app doesn't need it.",
    )
    Primary("Done, ADB debugging is on", onClick = onNext)
    Secondary(if (help) "Hide help" else "I don't see ADB debugging") { help = !help }
    if (help) {
        Numbered(
            "No Developer options at all: go back to About and press Select 7 times on the top line again. It has to be the first line, the device name.",
            "Developer options shows only \"Developer Mode\" and no ADB debugging: this is one of Amazon's newer Vega OS models (like the Fire TV Stick 4K Select). Amazon doesn't let other apps control those, so this app can't either. Its own Fire TV app on the phone still works as a remote.",
            "ADB debugging is greyed out: restart the Fire TV (Settings > My Fire TV > Restart) and try again.",
        )
    }
}

@Composable
private fun FindFireTvStep(hub: DeviceHub, onFound: (FoundFireTv) -> Unit) {
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<List<FoundFireTv>?>(null) }
    var scanTick by remember { mutableIntStateOf(0) }
    var manual by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(scanTick) {
        found = null
        found = runCatching { hub.discovery.fireTvs(4000) }.getOrDefault(emptyList())
    }

    Title("Find the Fire TV", "Make sure this phone is on the same Wi-Fi as the Fire TV, and the TV is on.")
    val list = found
    when {
        checking -> Working("Checking that address…")
        list == null -> Working("Looking for Fire TVs with ADB debugging on…")
        manual || list.isEmpty() -> {
            if (list.isEmpty() && !manual) Problem(
                "Couldn't find a Fire TV with ADB debugging on. Check the setting from the last step and that this phone is on the same Wi-Fi. You can also type its address.",
            )
            Numbered(
                "On the Fire TV, open Settings > My Fire TV > About > Network.",
                "Note the IP Address (looks like 192.168.1.40).",
            )
            TextInput(typed, { typed = it.trim() }, "Fire TV IP address", KeyboardType.Decimal)
            Primary("Connect", enabled = typed.count { it == '.' } == 3) {
                checking = true; error = null
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { app.tvremote.core.net.HomeSockets.socket().use { it.connect(java.net.InetSocketAddress(typed, 5555), 2500) }; true }.getOrDefault(false)
                    }
                    checking = false
                    if (ok) onFound(FoundFireTv(typed, null))
                    else error = "Nothing answered at $typed. Check the address, that ADB debugging is on, and that the Fire TV is awake."
                }
            }
            Secondary("Search again") { manual = false; scanTick++ }
        }
        else -> {
            Text("Which one?", style = MaterialTheme.typography.titleMedium)
            list.forEachIndexed { i, tv -> Choice(tv.name ?: "Fire TV", tv.host, order = i) { onFound(tv) } }
            Secondary("Type the address instead") { manual = true }
            Secondary("Search again") { scanTick++ }
        }
    }
    error?.let { Problem(it) }
}

/**
 * Connects, which makes the Fire TV ask "Allow USB debugging?" for this phone. Ticking "Always
 * allow" means it never asks again. A phone it already allows goes straight through.
 */
@Composable
private fun AllowFireTvStep(ip: String, hub: DeviceHub, onBack: () -> Unit, onAllowed: (serial: String?, model: String?) -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var stage by remember { mutableStateOf("connecting") } // connecting, prompt, failed
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(attempt) {
        stage = "connecting"; error = null
        val key = withContext(Dispatchers.IO) { hub.prefs.adbKey }
        val r = withContext(Dispatchers.IO) {
            runCatching {
                AdbConnection(ip, key, clientName = "TVRemote@${Build.MODEL}").use { c ->
                    c.connect(timeoutMs = 5000, allowPrompt = true, promptWaitMs = 90_000, onPrompt = { stage = "prompt" })
                    val serial = runCatching { c.shell("getprop ro.serialno", 4000).trim() }.getOrNull()?.ifBlank { null }
                    serial to c.model
                }
            }
        }
        r.onSuccess { (serial, model) -> onAllowed(serial, model) }
            .onFailure { e ->
                stage = "failed"
                error = when (e) {
                    is AdbNotAllowedException -> e.message
                    else -> "Couldn't connect: ${e.message ?: "no answer"}. Check that ADB debugging is still on and the Fire TV is awake."
                }
            }
    }

    Title("Allow this phone on the TV", "The Fire TV asks once whether to trust this phone.")
    when (stage) {
        "connecting" -> Working("Connecting to the Fire TV at $ip…")
        "prompt" -> {
            Numbered(
                "A box saying \"Allow USB debugging?\" is on the TV now.",
                "With the Fire TV remote, tick \"Always allow from this computer\". Without it, the TV asks every time.",
                "Then choose OK (or Allow).",
            )
            Working("Waiting for you to allow it on the TV…")
        }
        else -> {
            error?.let { Problem(it) }
            Text(
                "No box on the TV? Wake the Fire TV with its remote and try again. If you chose Cancel by mistake, try again and choose OK.",
                color = Palette.TextDim,
            )
            Primary("Try again") { attempt++ }
            Secondary("Pick a different Fire TV", onClick = onBack)
        }
    }
}

/**
 * The PIN for the Fire TV's own remote service (the one Amazon's phone app uses), which takes
 * button presses much faster than ADB. Optional: without it every button still works, slower.
 */
@Composable
private fun FireTvRemoteStep(ip: String, hub: DeviceHub, roomId: String, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    var stage by remember { mutableStateOf("asking") } // asking, pin, checking, failed, paired
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(attempt) {
        stage = "asking"; pin = ""
        runCatching { hub.fireTv.showRemotePin(ip) }
            .onSuccess { stage = "pin" }
            .onFailure { error = "The Fire TV didn't show a PIN (${it.message}). Make sure it's awake, then try again."; stage = "failed" }
    }

    Title("Make the buttons fast", "The Fire TV has a quicker way to take button presses, the one Amazon's phone app uses. It asks for a PIN once.")
    error?.let { Problem(it) }
    when (stage) {
        "asking" -> Working("Asking the Fire TV for a PIN…")
        "checking" -> Working("Checking the PIN…")
        "pin" -> {
            Text("A PIN is on the TV now. Type it here.")
            TextInput(pin, { v -> pin = v.filter { it.isDigit() }.take(8) }, "PIN", KeyboardType.NumberPassword)
            Primary("Pair", enabled = pin.length >= 4) {
                stage = "checking"; error = null
                scope.launch {
                    runCatching { hub.fireTv.checkRemotePin(ip, pin) }
                        .onSuccess { hub.setFireTvRemote(roomId, it); stage = "paired" }
                        .onFailure { error = it.message ?: "Pairing didn't work."; pin = ""; stage = "pin" }
                }
            }
            Secondary("Show a new PIN") { error = null; attempt++ }
            Secondary("Skip, keep the slower way", onClick = onDone)
        }
        "failed" -> {
            Primary("Try again") { error = null; attempt++ }
            Secondary("Skip, keep the slower way", onClick = onDone)
        }
        else -> {
            Success("The buttons are paired")
            Text("Arrows, OK, Back, Home and Menu now go the fast way. If it's ever unavailable, the app uses the slower way by itself.", color = Palette.TextDim)
            Primary("Continue", onClick = onDone)
        }
    }
}

/** HDMI-CEC on both ends: it's how the Fire TV turns the TV on and off and changes its volume. */
@Composable
private fun FireTvCecStep(onNext: () -> Unit) {
    Title(
        "Let the Fire TV control the TV",
        "Power and volume go from the Fire TV to the TV through the HDMI cable (HDMI-CEC). It has to be on at both ends.",
    )
    Text("On the Fire TV", style = MaterialTheme.typography.titleMedium)
    Numbered(
        "Settings > Display & Sounds > HDMI CEC Device Control: On.",
        "If there's Settings > Equipment Control > Manage Equipment > TV, check it lists the TV. If not, choose Add TV and follow the steps.",
    )
    Text("On the TV", style = MaterialTheme.typography.titleMedium)
    Text("Samsung calls it Anynet+. On older Samsung TVs (like the 2009 models):", color = Palette.TextDim)
    Numbered(
        "Press MENU on the TV's remote.",
        "Open Input (on some models Application), then Anynet+ (HDMI-CEC), then Setup.",
        "Set Anynet+ (HDMI-CEC) to On, and Auto Turn Off to Yes.",
        "Other brands: LG SimpLink, Sony Bravia Sync, Panasonic VIERA Link, Vizio CEC, TCL T-Link.",
    )
    Text("Older TVs don't always pass volume or power through. The next two steps test it, so you'll know exactly what works.", color = Palette.TextDim)
    Primary("Done, test it", onClick = onNext)
}

/** Sleeps the Fire TV, asks whether the TV went off, wakes it, asks whether the TV came back on. */
@Composable
private fun FireTvPowerStep(hub: DeviceHub, roomId: String, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf("start") } // start, off, retry, waiting, on, finished
    var offWorks by remember { mutableStateOf<Boolean?>(null) }
    var onWorks by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Title("Test power", "The app puts the Fire TV to sleep, then wakes it. Watch the TV.")
    when (stage) {
        "start" -> {
            Primary("Turn it off") {
                error = null
                scope.launch {
                    stage = "waiting"
                    hub.setFireTvCec(roomId, offKey = FtvKey.SLEEP)
                    val r = runCatching { hub.fireTv.key(FtvKey.SLEEP) }
                    if (r.isFailure) { error = r.exceptionOrNull()?.message; stage = "start" } else { delay(4000); stage = "off" }
                }
            }
            Secondary("Skip the test", onClick = onDone)
        }
        "waiting" -> Working("Sending…")
        "off" -> {
            Text("Did the TV turn off?", style = MaterialTheme.typography.titleMedium)
            Primary("Yes, it's off") { offWorks = true; hub.setFireTvCec(roomId, powerOff = true); wake(scope, hub) { stage = it } }
            Secondary("No, it's still on (it may say No Signal)") {
                // Try the other way: wake the stick, then press its power key, which some Fire TVs pass on to the TV.
                scope.launch {
                    stage = "waiting"
                    runCatching { hub.fireTv.key(FtvKey.WAKEUP) }
                    delay(6000)
                    runCatching { hub.fireTv.key(FtvKey.POWER) }
                    delay(4000)
                    stage = "retry"
                }
            }
        }
        "retry" -> {
            Text("Trying another way: the Fire TV's power key. Did the TV turn off this time?", style = MaterialTheme.typography.titleMedium)
            Primary("Yes, it's off now") { offWorks = true; hub.setFireTvCec(roomId, powerOff = true, offKey = FtvKey.POWER); wake(scope, hub) { stage = it } }
            Secondary("No, still on") { offWorks = false; hub.setFireTvCec(roomId, powerOff = false, offKey = FtvKey.SLEEP); wake(scope, hub) { stage = it } }
        }
        "on" -> {
            Text("Did the TV come on and show the Fire TV?", style = MaterialTheme.typography.titleMedium)
            Primary("Yes") { onWorks = true; stage = "finished" }
            Secondary("No") { onWorks = false; stage = "finished" }
        }
        else -> {
            when {
                offWorks == true && onWorks == true -> Success("Power works both ways")
                else -> {
                    if (offWorks == false) Problem(
                        "The TV didn't turn off with the Fire TV. Some older TVs ignore the \"off\" a streaming stick sends. The app's power button will put the Fire TV to sleep, and the TV's own remote turns the TV off.",
                    )
                    if (onWorks == false) Problem(
                        "The TV didn't come on with the Fire TV. Check HDMI CEC Device Control on the Fire TV and Anynet+ on the TV. The Fire TV itself is awake, so the app's buttons still work once the TV is on.",
                    )
                }
            }
            Primary("Continue", onClick = onDone)
            Secondary("Test again") { stage = "start"; offWorks = null; onWorks = null }
        }
    }
    error?.let { Problem(it) }
}

private fun wake(scope: kotlinx.coroutines.CoroutineScope, hub: DeviceHub, stage: (String) -> Unit) {
    scope.launch {
        stage("waiting")
        delay(3000)
        runCatching { hub.fireTv.key(FtvKey.WAKEUP) }
        delay(6000)
        stage("on")
    }
}

/** Sends volume up then down and asks whether the TV's volume moved; saves the answer for the room. */
@Composable
private fun FireTvVolumeStep(hub: DeviceHub, roomId: String, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf("start") } // start, sending, ask, yes, no
    var error by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }

    Title("Test volume", "The app turns the volume up 3 steps, then back down 3. Watch the TV for its volume bar.")
    when (stage) {
        "start" -> {
            Primary("Test volume") {
                error = null
                scope.launch {
                    stage = "sending"
                    val r = runCatching {
                        repeat(3) { hub.fireTv.key(FtvKey.VOLUME_UP); delay(400) }
                        delay(1200)
                        repeat(3) { hub.fireTv.key(FtvKey.VOLUME_DOWN); delay(400) }
                    }
                    tries++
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
            Problem("The TV didn't take volume from the Fire TV.")
            Text("Things to try, then test again:", style = MaterialTheme.typography.titleMedium)
            Numbered(
                "On the TV: Anynet+ (HDMI-CEC) set to On (MENU > Input or Application > Anynet+ > Setup).",
                "On the Fire TV: Settings > Equipment Control > Manage Equipment > TV > Change TV, and pick Samsung. Some Fire TVs ask whether the TV's volume buttons worked; answer honestly so it picks the right method.",
                "Unplug the TV from the wall for a minute, then plug it back in. Older TVs sometimes need this after CEC is turned on.",
            )
            Text(
                "Some older TVs, including many from around 2009, simply don't accept volume over HDMI. Then the TV's own remote handles volume; everything else in the app still works.",
                color = Palette.TextDim,
            )
            Primary("Test again") { stage = "start" }
            Secondary("Use the TV's remote for volume") { hub.setFireTvCec(roomId, volume = false); onDone() }
        }
    }
    error?.let { Problem(it) }
    if (tries > 0 && stage == "start") Text("Tried $tries time${if (tries == 1) "" else "s"}.", color = Palette.TextDim)
}

/** Readable model for Settings ("Fire TV Stick 4K"). */
internal fun fireTvModel(model: String?): String = FireTv.modelName(model)
