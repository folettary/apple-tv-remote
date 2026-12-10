package app.tvremote.ui

import android.os.Build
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
import androidx.compose.runtime.DisposableEffect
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
import app.tvremote.core.googletv.GoogleTvPairing
import app.tvremote.core.googletv.GoogleTvRemote
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.FoundGoogleTv
import app.tvremote.devices.SmartTv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class GtvStep { FIND, PAIR, INPUT, POWER, DONE }

/**
 * Guided Google TV setup for a room: find it on the Wi-Fi, type the code it shows, check that the
 * app can turn it on, done. Each step checks its own result and has a way out.
 */
@Composable
fun GoogleTvWizard(hub: DeviceHub, roomId: String, onFinished: (added: Boolean) -> Unit) {
    var step by rememberSaveable { mutableStateOf(GtvStep.FIND) }
    var ip by rememberSaveable { mutableStateOf<String?>(null) }
    var serviceName by rememberSaveable { mutableStateOf<String?>(null) }
    var saved by rememberSaveable { mutableStateOf(false) }

    fun back() {
        when (step) {
            GtvStep.FIND -> onFinished(false)
            GtvStep.PAIR -> step = GtvStep.FIND
            else -> onFinished(saved) // it's saved by now
        }
    }
    BackHandler { back() }

    Column(Modifier.fillMaxSize().background(Palette.Background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            AppButton(style = ButtonStyle.Quiet, small = true, onClick = { back() }) { Text(if (step == GtvStep.FIND) "Cancel" else "Back") }
            LinearProgressIndicator(
                progress = { step.ordinal / (GtvStep.entries.size - 1f) },
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp).clip(CircleShape),
                color = Palette.Text,
                trackColor = Palette.SurfaceHigh,
            )
        }
        AnimatedContent(step, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "gtv", modifier = Modifier.weight(1f)) { s ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (s) {
                    GtvStep.FIND -> FindGoogleTvStep(hub) { found -> ip = found.host; serviceName = found.serviceName; step = GtvStep.PAIR }
                    GtvStep.PAIR -> ip?.let { addr ->
                        PairGoogleTvStep(hub, addr) {
                            hub.setRoomGoogleTv(roomId, addr, serviceName)
                            saved = true
                            step = if (hub.hasAppleTv) GtvStep.INPUT else GtvStep.POWER
                        }
                    }
                    GtvStep.INPUT -> AppleTvOnGoogleTvStep(hub) { step = GtvStep.POWER }
                    GtvStep.POWER -> GoogleTvPowerStep(hub) { step = GtvStep.DONE }
                    GtvStep.DONE -> {
                        Spacer(Modifier.height(24.dp))
                        Success("${hub.roomName(roomId)}'s Google TV is ready")
                        Numbered(
                            "The Remote tab controls it: buttons, volume, inputs and power.",
                            "Apps opens your streaming apps on it.",
                            "Play in Discover and My List sends the show to it when this room is picked.",
                        )
                        Primary("Continue") { onFinished(true) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FindGoogleTvStep(hub: DeviceHub, onFound: (FoundGoogleTv) -> Unit) {
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<List<FoundGoogleTv>?>(null) }
    var scanTick by remember { mutableIntStateOf(0) }
    var manual by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(scanTick) {
        found = null
        found = runCatching { hub.discovery.googleTvs(4500) }.getOrDefault(emptyList())
    }

    Title("Find the Google TV", "Turn the TV on, and make sure it's on the same Wi-Fi as this phone.")
    val list = found
    when {
        checking -> Working("Checking that address…")
        list == null -> Working("Looking for Google TVs…")
        manual || list.isEmpty() -> {
            if (list.isEmpty() && !manual) Problem("Couldn't find a Google TV automatically. You can type its address instead.")
            Numbered(
                "On the TV, open Settings (the gear at the top right of the home screen).",
                "Go to Network & Internet, then pick your Wi-Fi network.",
                "Note the IP address (looks like 192.168.1.40).",
            )
            TextInput(typed, { typed = it.trim() }, "Google TV IP address", KeyboardType.Decimal)
            Primary("Connect", enabled = typed.count { it == '.' } == 3) {
                checking = true; error = null
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress(typed, 6467), 2500) }; true }.getOrDefault(false)
                    }
                    checking = false
                    if (ok) onFound(FoundGoogleTv("Google TV", typed, 6466))
                    else error = "No Google TV answered at $typed. Check the address, and that the TV is on."
                }
            }
            Secondary("Search again") { manual = false; scanTick++ }
        }
        else -> {
            Text("Which one?", style = MaterialTheme.typography.titleMedium)
            list.forEach { tv -> Choice(tv.serviceName, tv.host) { onFound(tv) } }
            Secondary("Type the address instead") { manual = true }
            Secondary("Search again") { scanTick++ }
        }
    }
    error?.let { Problem(it) }
}

/** Shows the code on the TV and checks the one typed here. Skips itself if the TV already knows this phone. */
@Composable
private fun PairGoogleTvStep(hub: DeviceHub, ip: String, onPaired: () -> Unit) {
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    var stage by remember { mutableStateOf("checking") } // checking, starting, code, sending, failed
    var error by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    val session = remember { mutableStateOf<GoogleTvPairing?>(null) }
    DisposableEffect(Unit) { onDispose { session.value?.close() } }

    LaunchedEffect(attempt) {
        session.value?.close(); session.value = null
        error = null; code = ""
        val identity = withContext(Dispatchers.IO) { hub.prefs.googleTvIdentity }
        // Already paired (setting it up again): the remote connection just works.
        if (attempt == 0) {
            stage = "checking"
            val known = withContext(Dispatchers.IO) {
                runCatching { GoogleTvRemote(ip, identity).use { it.connect(4000) }; true }.getOrDefault(false)
            }
            if (known) { onPaired(); return@LaunchedEffect }
        }
        stage = "starting"
        val p = GoogleTvPairing(ip, identity)
        val r = withContext(Dispatchers.IO) { runCatching { p.start("TV Remote (${Build.MODEL})") } }
        if (r.isSuccess) { session.value = p; stage = "code" }
        else { p.close(); stage = "failed"; error = "The TV didn't start pairing: ${r.exceptionOrNull()?.message ?: "no answer"}. Make sure it's on." }
    }

    Title("Type the code from the TV", "A 6-character code is on the TV screen now. It uses the numbers 0-9 and the letters A-F.")
    when (stage) {
        "checking" -> Working("Checking the TV…")
        "starting" -> Working("Asking the TV for a code…")
        "sending" -> Working("Pairing…")
        "code" -> {
            TextInput(code, { v -> code = v.uppercase().filter { it in "0123456789ABCDEF" }.take(6) }, "e.g. 3F9A1C", KeyboardType.Ascii)
            Primary("Pair", enabled = code.length == 6) {
                val p = session.value ?: return@Primary
                stage = "sending"
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { p.finish(code) } }
                    if (r.isSuccess) {
                        p.close(); session.value = null
                        onPaired()
                    } else {
                        error = r.exceptionOrNull()?.message
                        // A wrong code ends the TV's pairing session only when it was sent; a typo caught here keeps it.
                        stage = if (r.exceptionOrNull()?.message?.contains("doesn't match what the TV") == true) "code" else "failed"
                    }
                }
            }
            Secondary("Show a new code") { attempt++ }
        }
        else -> Primary("Try again") { attempt++ }
    }
    error?.let { Problem(it) }
}

/** With an Apple TV in the room: which HDMI input it's on, so Play and power switch to it. */
@Composable
private fun AppleTvOnGoogleTvStep(hub: DeviceHub, onDone: () -> Unit) {
    var testing by remember { mutableStateOf<String?>(null) }
    Title("Apple TV input", "Which HDMI port on this TV is the Apple TV plugged into?")
    val t = testing
    if (t != null) {
        Text("Is the Apple TV on the screen now?", style = MaterialTheme.typography.titleMedium)
        Primary("Yes, that's it") { hub.dp.appleTvInput = t; onDone() }
        Secondary("No, try another") { testing = null }
    } else {
        Text("Tap one. The TV switches to it so you can check.", color = Palette.TextDim)
        SmartTv.INPUTS.forEach { input ->
            Choice(input.removePrefix("Input").replace("HDMI", "HDMI "), "Switch the TV to this input") {
                testing = input
                hub.tvInput(input)
            }
        }
        Secondary("Skip", onClick = onDone)
    }
}

/** Network standby lets the app turn the TV on from off; this explains it and can test it. */
@Composable
private fun GoogleTvPowerStep(hub: DeviceHub, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Boolean?>(null) }
    Title(
        "Turning it on from the app",
        "So the app can turn the TV on when it's off, the TV has to keep its network on in standby. It uses a little more power while the TV is off.",
    )
    Numbered(
        "On the TV, open Settings > System > Power & energy (or Power).",
        "Turn on the network standby option. Brands name it differently: Wake on Wi-Fi, Network standby, Quick start or Remote start.",
        "On Sony TVs it's under Settings > Network & Internet > Remote start.",
    )
    when {
        testing != null -> Working(testing!!)
        result == true -> {
            Success("The app turned the TV off and back on")
            Primary("Continue", onClick = onDone)
        }
        else -> {
            if (result == false) Problem("The TV didn't come back on. Check the standby setting, then test again.")
            Primary("Test it: turn off, then back on") {
                result = null
                scope.launch {
                    testing = "Turning the TV off…"
                    runCatching { hub.googleTv.powerOff() }
                    for (i in 12 downTo 1) { testing = "Turning it back on in $i…"; delay(1000) }
                    testing = "Turning it on…"
                    val ok = runCatching { hub.googleTv.powerOn(); hub.googleTv.waitUntilOn(30_000) }.getOrDefault(false)
                    testing = null
                    result = ok
                }
            }
            Secondary("Skip the test", onClick = onDone)
        }
    }
}
