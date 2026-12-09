package app.tvremote.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

/** Opens "Add a TV" over the app, from anywhere (including the floating quick remote). */
object AddTv {
    val showing = mutableStateOf(false)

    fun open(@Suppress("UNUSED_PARAMETER") hub: DeviceHub) {
        showing.value = true
        val app = TvRemoteApp.instance
        // MainActivity is singleTask: this brings it forward (or starts it) with the wizard up.
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private enum class AddStep { KIND, FIND, CONTROL, NAME, POWER, DONE }

/**
 * Guided setup for another TV, in the same style as the first-run setup: each step finds
 * things by itself, says exactly what to press on the TV, checks it worked, and has a way out.
 * Today that's a Roku TV; Google TV slots in as another kind later.
 */
@Composable
fun AddTvWizard(hub: DeviceHub, onFinished: () -> Unit) {
    var step by rememberSaveable { mutableStateOf(AddStep.KIND) }
    var ip by rememberSaveable { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<RokuInfo?>(null) }
    var savedName by rememberSaveable { mutableStateOf("") }
    val steps = AddStep.entries

    fun back() {
        when (step) {
            AddStep.KIND -> onFinished()
            AddStep.FIND -> step = AddStep.KIND
            AddStep.CONTROL -> step = AddStep.FIND
            AddStep.NAME -> step = AddStep.CONTROL
            AddStep.POWER, AddStep.DONE -> onFinished() // the TV is saved by now
        }
    }
    BackHandler { back() }

    Column(Modifier.fillMaxSize().background(Palette.Background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { back() }) { Text(if (step == AddStep.KIND) "Cancel" else "Back", color = Palette.TextDim) }
            LinearProgressIndicator(
                progress = { step.ordinal / (steps.size - 1f) },
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp).clip(CircleShape),
                color = Palette.Text,
                trackColor = Palette.SurfaceHigh,
            )
        }
        AnimatedContent(step, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "addtv", modifier = Modifier.weight(1f)) { s ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (s) {
                    AddStep.KIND -> KindStep { step = AddStep.FIND }
                    AddStep.FIND -> FindRokuStep(hub) { found -> ip = found.ip; info = found.info; step = AddStep.CONTROL }
                    AddStep.CONTROL -> ip?.let { ControlStep(it) { step = AddStep.NAME } }
                    AddStep.NAME -> ip?.let {
                        NameStep(hub, it, info) { name, isTv ->
                            savedName = name
                            step = if (isTv) AddStep.POWER else AddStep.DONE
                        }
                    }
                    AddStep.POWER -> PowerStep(hub) { step = AddStep.DONE }
                    AddStep.DONE -> AddDone(savedName.ifBlank { hub.activeName }, onFinished)
                }
            }
        }
    }
}

@Composable
private fun KindStep(onRoku: () -> Unit) {
    Spacer(Modifier.height(24.dp))
    Title("Add a TV", "Pick the kind of TV. The remote, Watch and My List all work on it the same way.")
    Choice("Roku TV", "TCL, Hisense, onn., Sharp and other TVs with Roku built in. Roku streaming sticks work too.", onRoku)
    Text(
        "Google TV is coming soon.",
        style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
    )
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

@Composable
private fun AddDone(name: String, onFinished: () -> Unit) {
    Spacer(Modifier.height(24.dp))
    Success("$name is ready")
    Numbered(
        "The remote now controls $name.",
        "To switch TVs, tap the TV's name at the top of the Remote tab.",
        "Discover and My List are the same everywhere. Play sends the show to whichever TV you picked.",
    )
    Primary("Start using it", onClick = onFinished)
}
