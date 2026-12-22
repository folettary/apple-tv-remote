package app.tvremote.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.atv.AppleTvClient
import app.tvremote.core.atv.AtvButton
import app.tvremote.core.atv.WrongPinException
import app.tvremote.core.samsung.SamsungTvInfoApi
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.FoundAppleTv
import app.tvremote.devices.FoundSonos
import app.tvremote.devices.FoundTv
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Step { WELCOME, APPLE_TV, TV, TV_EXTRAS, INPUT, SONOS, SEARCH, DONE }

/**
 * Step-by-step first-run setup. Each step finds devices by itself, says exactly what to do
 * on the TV, checks that it worked, and offers a way out (retry, type it in, or skip).
 */
@Composable
fun SetupWizard(hub: DeviceHub, onCancel: (() -> Unit)? = null, onFinished: () -> Unit) {
    // The guided setup is the Living Room's; its steps work on the room the remote is in.
    LaunchedEffect(Unit) { if (hub.activeTvId.value != app.tvremote.data.LIVING_ROOM) hub.switchTo(app.tvremote.data.LIVING_ROOM) }
    var step by rememberSaveable { mutableStateOf(Step.WELCOME) }
    val steps = Step.entries
    fun next() { step = steps[(step.ordinal + 1).coerceAtMost(steps.lastIndex)] }
    fun back() { step = steps[(step.ordinal - 1).coerceAtLeast(0)] }

    // Phone back = the wizard's Back: one step at a time. On the last screen it finishes setup
    // (everything is already saved); on the first it leaves only if setup was run from Settings,
    // otherwise Android closes the app as usual.
    BackHandler(enabled = step != Step.WELCOME || onCancel != null) {
        when (step) {
            Step.WELCOME -> onCancel?.invoke()
            Step.DONE -> onFinished()
            else -> back()
        }
    }

    Column(Modifier.fillMaxSize().background(Palette.Background).statusBarsPadding().navigationBarsPadding()) {
        if (step != Step.WELCOME && step != Step.DONE) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton { back() }
                StepBar(step.ordinal / (steps.size - 1f), steps.size - 1, Modifier.weight(1f).padding(horizontal = 12.dp))
                Text("${step.ordinal}/${steps.size - 2}", color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
                // Leave setup at any point; whatever was finished is kept, the rest is in Settings.
                AppButton(style = ButtonStyle.Quiet, small = true, onClick = onFinished) { Text("Skip setup") }
            }
        }
        AnimatedContent(step, transitionSpec = { stepMotion { it.ordinal } }, label = "wizard", modifier = Modifier.weight(1f)) { s -> SetupStep {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (s) {
                    Step.WELCOME -> Welcome(onSkip = onFinished) { next() }
                    Step.APPLE_TV -> AppleTvStep(hub, onDone = { if (step == s) next() })
                    Step.TV -> TvStep(hub, onDone = { if (step == s) next() })
                    Step.TV_EXTRAS -> TvExtrasStep(hub, onDone = { if (step == s) next() })
                    Step.INPUT -> InputStep(hub, onDone = { if (step == s) next() })
                    Step.SONOS -> SonosStep(hub, onDone = { if (step == s) next() })
                    Step.SEARCH -> SearchStep(hub, onDone = { if (step == s) next() })
                    Step.DONE -> Done(hub, onFinished)
                }
            }
        } }
    }
}

// --------------------------------------------------------------------------- pieces

@Composable
internal fun Title(text: String, sub: String? = null) {
    Text(text, style = MaterialTheme.typography.headlineMedium)
    if (sub != null) Text(sub, style = MaterialTheme.typography.bodyLarge, color = Palette.TextDim)
}

@Composable
internal fun Primary(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    AppButton(text, Modifier.fillMaxWidth().height(56.dp), enabled = enabled, onClick = onClick)
}

@Composable
internal fun Secondary(text: String, onClick: () -> Unit) {
    AppButton(text, Modifier.fillMaxWidth(), style = ButtonStyle.Quiet, onClick = onClick)
}

@Composable
internal fun Working(text: String) {
    Row(
        Modifier.fillMaxWidth().arrives().clip(Corners.Card).background(Palette.Surface).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Radar()
        Spacer(Modifier.width(10.dp))
        Text(text)
    }
}

/** Rings going out from a blue dot: the app is looking around the house. One still ring with Remove animations on. */
@Composable
private fun Radar() {
    val motionOn = rememberMotionOn()
    val t = if (motionOn) {
        androidx.compose.animation.core.rememberInfiniteTransition(label = "radar").animateFloat(
            0f, 1f, androidx.compose.animation.core.infiniteRepeatable(tween(2_100, easing = androidx.compose.animation.core.LinearEasing)), label = "radar",
        )
    } else null
    androidx.compose.foundation.Canvas(Modifier.size(40.dp)) {
        val full = size.minDimension / 2f
        fun ring(p: Float) = drawCircle(Palette.Accent.copy(alpha = (1f - p) * 0.7f), radius = full * (0.18f + 0.82f * p), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx()))
        if (t == null) ring(0.5f) else repeat(3) { i -> ring((t.value + i / 3f) % 1f) }
        drawCircle(Palette.Accent, radius = 4.dp.toPx())
    }
}

/** When this step came up: what's found after that is news (felt, and drawn in); what was already done isn't. */
private val LocalStepStart = androidx.compose.runtime.staticCompositionLocalOf { 0L }

/** Around each setup step's content. */
@Composable
internal fun SetupStep(content: @Composable () -> Unit) {
    val at = remember { android.os.SystemClock.uptimeMillis() }
    androidx.compose.runtime.CompositionLocalProvider(LocalStepStart provides at, content = content)
}

/**
 * The end of a setup: the drawn seal with its burst (when it's news), then what's ready. A TV that
 * just joined a room shows [house] instead of the seal: that room being built into it (MoveIn.kt).
 */
@Composable
internal fun AllSet(text: String, sub: String? = null, celebrate: Boolean = true, house: (@Composable () -> Unit)? = null) {
    Box(Modifier.arrives()) { if (house != null) house() else CaughtUpSeal(celebrate) }
    Column(Modifier.arrives(3), verticalArrangement = Arrangement.spacedBy(12.dp)) { Title(text, sub) }
}

@Composable
internal fun Success(text: String) {
    val start = LocalStepStart.current
    val news = remember { android.os.SystemClock.uptimeMillis() - start > 500 }
    LaunchedEffect(Unit) { if (news) Haptics.success() }
    Row(
        Modifier.fillMaxWidth().arrives().clip(Corners.Card).background(Palette.Green.copy(alpha = 0.12f)).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (news) DrawnCheck(24.dp) else Icon(AppIcons.CheckCircle, null, tint = Palette.Green)
        Spacer(Modifier.width(12.dp))
        Text(text)
    }
}

@Composable
internal fun Problem(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().arrives().clip(Corners.Card).background(Palette.Red.copy(alpha = 0.12f)).padding(18.dp),
    )
}

@Composable
internal fun Choice(title: String, subtitle: String, order: Int = 0, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().arrives(order).tactile(Corners.Card) { onClick() }.background(Palette.Surface)
            .border(1.dp, Palette.Outline, Corners.Card).padding(18.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
    }
}

@Composable
internal fun Numbered(vararg lines: String) {
    Column(
        Modifier.fillMaxWidth().arrives(1).clip(Corners.Card).background(Palette.Surface).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        lines.forEachIndexed { i, line ->
            Row {
                Box(Modifier.size(24.dp).clip(CircleShape).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelMedium)
                }
                Spacer(Modifier.width(12.dp))
                Text(line, Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun TextInput(value: String, onChange: (String) -> Unit, placeholder: String, keyboard: KeyboardType = KeyboardType.Text) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    Box(Modifier.fillMaxWidth().clip(Corners.Card).background(Palette.SurfaceHigh).padding(18.dp)) {
        if (value.isEmpty()) Text(placeholder, color = Palette.TextDim)
        BasicTextField(
            value, onChange, singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Palette.Text),
            cursorBrush = SolidColor(Palette.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// --------------------------------------------------------------------------- steps

@Composable
private fun Welcome(onSkip: () -> Unit, onStart: () -> Unit) {
    Spacer(Modifier.height(48.dp))
    Box(Modifier.size(72.dp).clip(Corners.Large).background(Palette.SurfaceHigh), contentAlignment = Alignment.Center) {
        Icon(AppIcons.Tv, null, tint = Palette.Text, modifier = Modifier.size(36.dp))
    }
    Title("Let's set up your remote", "Takes about two minutes. The app finds everything for you; you'll just confirm a couple of things on the TV.")
    Numbered(
        "Your phone is on your home Wi-Fi.",
        "The TV and Apple TV are plugged in and on.",
        "The TV remote is nearby, in case the TV asks you to press Allow.",
    )
    Spacer(Modifier.height(12.dp))
    Primary("Start", onClick = onStart)
    Secondary("Skip for now. I'll set things up later in Settings.", onClick = onSkip)
}

@Composable
internal fun AppleTvStep(hub: DeviceHub, onDone: () -> Unit) {
    val prefs = hub.dp
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<List<FoundAppleTv>?>(null) }
    var scanTick by remember { mutableIntStateOf(0) }
    var pairing by remember { mutableStateOf<Pair<FoundAppleTv, AppleTvClient.Pairing>?>(null) }
    var pin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var paired by remember { mutableStateOf(prefs.atvCredentials != null) }

    fun startPairing(atv: FoundAppleTv) {
        error = null; pin = ""; busy = true
        scope.launch {
            try {
                pairing = atv to AppleTvClient(atv.host, atv.port, prefs.identity, hub.scope).startPairing()
            } catch (e: Exception) {
                error = "The Apple TV didn't respond. Make sure it's awake (press a button on its remote), then try again."
            } finally {
                busy = false
            }
        }
    }

    fun submit(code: String) {
        val (atv, session) = pairing ?: return
        busy = true; error = null
        scope.launch {
            try {
                val creds = session.finish(code)
                prefs.atvCredentials = creds.serialize()
                prefs.atvHost = atv.host
                prefs.atvPort = atv.port
                prefs.atvName = atv.name
                prefs.atvServiceName = atv.serviceName
                prefs.cachedApps = emptyMap()
                hub.appleTv.reset()
                paired = true
                pairing = null
            } catch (e: WrongPinException) {
                error = "That code didn't match. A new code is on the TV now."
                startPairing(atv) // a failed attempt ends the session; start a fresh one automatically
            } catch (e: Exception) {
                error = "Pairing stopped (${e.message}). Tap Try again."
                pairing = null
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(scanTick) {
        if (paired) return@LaunchedEffect
        found = null
        val list = runCatching { hub.discovery.appleTvs(4500) }.getOrDefault(emptyList())
        found = list
        if (list.size == 1 && pairing == null) startPairing(list.first())
    }

    Title("Apple TV", "Pair once so the app can control it.")
    when {
        paired -> {
            Success("Paired with ${prefs.atvName ?: "your Apple TV"}")
            Primary("Continue", onClick = onDone)
            Secondary("Pair again") { paired = false; scanTick++ }
        }
        pairing != null -> {
            Text("Enter the 4-digit code shown on your TV", style = MaterialTheme.typography.titleMedium)
            PinBoxes(pin)
            TextInput(pin, { v ->
                pin = v.filter(Char::isDigit).take(4)
                if (pin.length == 4 && !busy) submit(pin)
            }, "Type the code", KeyboardType.NumberPassword)
            if (busy) Working("Checking…")
            error?.let { Problem(it) }
        }
        busy -> Working("Asking the Apple TV for a code…")
        found == null -> Working("Looking for your Apple TV…")
        found!!.isEmpty() -> {
            Problem("No Apple TV found. Check that it's on, and that your phone is on the same Wi-Fi (not mobile data).")
            Primary("Search again") { scanTick++ }
        }
        else -> {
            Text("Which one is yours?", style = MaterialTheme.typography.titleMedium)
            found!!.forEachIndexed { i, atv -> Choice(atv.name, atv.host, order = i) { startPairing(atv) } }
            error?.let { Problem(it) }
        }
    }
    if (error != null && pairing == null && !busy && !paired) Primary("Try again") { scanTick++; error = null }
    if (!paired) Secondary("Skip for now", onClick = onDone)
}

@Composable
private fun PinBoxes(pin: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
        repeat(4) { i ->
            // Each digit pops into its box, and the box waiting for the next one lights up.
            val edge by androidx.compose.animation.animateColorAsState(
                if (i == pin.length) Palette.Accent else if (i < pin.length) Palette.TextDim else Palette.Outline, tween(200), label = "pinEdge",
            )
            Box(
                Modifier.size(width = 60.dp, height = 72.dp).clip(Corners.Card).background(Palette.SurfaceHigh).border(1.5.dp, edge, Corners.Card),
                contentAlignment = Alignment.Center,
            ) {
                PopSwap(pin.getOrNull(i)?.toString() ?: "") { Text(it, fontSize = 30.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

@Composable
internal fun TvStep(hub: DeviceHub, onDone: () -> Unit) {
    val prefs = hub.dp
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<List<FoundTv>?>(null) }
    var scanTick by remember { mutableIntStateOf(0) }
    var connecting by remember { mutableStateOf(false) }
    var ok by remember { mutableStateOf(prefs.tvIp != null && prefs.tvWsToken != null) }
    var error by remember { mutableStateOf<String?>(null) }
    var manual by remember { mutableStateOf(false) }
    var ip by remember { mutableStateOf("") }

    fun connect(tvIp: String, name: String?, mac: String?) {
        prefs.tvIp = tvIp
        prefs.tvName = name
        if (mac != null) prefs.tvMac = mac
        prefs.tvWsToken = null
        prefs.inputMethod = null
        hub.tv.reset()
        connecting = true; error = null
        scope.launch {
            val result = runCatching { hub.tv.pairRemote() }
            if (prefs.tvMac == null) SamsungTvInfoApi.fetch(tvIp)?.wifiMac?.let { prefs.tvMac = it }
            connecting = false
            if (result.isSuccess) ok = true
            else error = "The TV didn't accept the connection. If you pressed Deny by mistake, go to TV Settings > General > External Device Manager > Device Connection Manager > Device List, remove \"TV Remote\", then try again."
        }
    }

    LaunchedEffect(scanTick) {
        if (ok) return@LaunchedEffect
        found = null
        val list = runCatching { hub.discovery.samsungTvs() }.getOrDefault(emptyList())
        found = list
        if (list.size == 1) connect(list[0].ip, list[0].name, list[0].mac)
    }

    Title("Samsung TV", "Connect so the app can turn it on and change inputs.")
    when {
        ok -> {
            Success("Connected to ${prefs.tvName ?: "your TV"}")
            Primary("Continue", onClick = onDone)
            Secondary("Connect again") { ok = false; scanTick++ }
        }
        connecting -> {
            Working("Look at your TV now")
            Numbered("A message pops up on the TV asking to allow \"TV Remote\".", "Choose Allow with the TV remote.")
        }
        found == null -> Working("Looking for your TV…")
        manual || found!!.isEmpty() -> {
            if (found!!.isEmpty()) Problem("Couldn't find the TV automatically. You can type its address instead.")
            Numbered("On the TV: Settings > All Settings > General & Privacy > Network > Network Status.", "Note the IP address (looks like 192.168.1.23).")
            TextInput(ip, { ip = it.trim() }, "TV IP address", KeyboardType.Decimal)
            Primary("Connect", enabled = ip.count { it == '.' } == 3) { connect(ip, null, null) }
            Secondary("Search again") { manual = false; scanTick++ }
        }
        else -> {
            Text("Which TV?", style = MaterialTheme.typography.titleMedium)
            found!!.forEachIndexed { i, tv -> Choice(tv.name, "${tv.model} · ${tv.ip}", order = i) { connect(tv.ip, tv.name, tv.mac) } }
            Secondary("Type the address instead") { manual = true }
        }
    }
    error?.let {
        Problem(it)
        Primary("Try again") { prefs.tvIp?.let { tvIp -> connect(tvIp, prefs.tvName, prefs.tvMac) } }
    }
    if (!ok) Secondary("Skip for now", onClick = onDone)
}

@Composable
internal fun TvExtrasStep(hub: DeviceHub, onDone: () -> Unit) {
    val prefs = hub.dp
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var ok by remember { mutableStateOf(prefs.tvIpControlToken != null) }
    var error by remember { mutableStateOf<String?>(null) }

    if (prefs.tvIp == null) { LaunchedEffect(Unit) { onDone() }; return }

    Title("Instant power-on", "Two TV settings let the app turn the TV on from off and jump straight to an input.")
    Numbered(
        "On the TV remote press Home, then open Settings > All Settings > Connection > Network > Expert Settings.",
        "Turn on \"Power On with Mobile\".",
        "Turn on \"IP Remote\".",
        "Come back here and tap the button below, then choose Allow on the TV.",
    )
    when {
        ok -> { Success("Instant power-on is ready"); Primary("Continue", onClick = onDone) }
        busy -> Working("Choose Allow on the TV…")
        else -> {
            error?.let { Problem(it) }
            Primary(if (error == null) "I've turned them on" else "Try again") {
                busy = true; error = null
                scope.launch {
                    runCatching { hub.tv.pairIpControl() }
                        .onSuccess { ok = true }
                        .onFailure { error = "The TV didn't answer. Double-check that IP Remote is on and the TV isn't showing Art or Ambient mode, then try again." }
                    busy = false
                }
            }
            Secondary("Skip (the app still works, power-on may be slower)", onClick = onDone)
        }
    }
}

@Composable
internal fun InputStep(hub: DeviceHub, onDone: () -> Unit) {
    val prefs = hub.dp
    val scope = rememberCoroutineScope()
    var detecting by remember { mutableStateOf(prefs.tvIp != null) }
    var detected by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf<String?>(null) }

    if (prefs.tvIp == null || prefs.atvCredentials == null) { LaunchedEffect(Unit) { onDone() }; return }

    LaunchedEffect(Unit) {
        // Waking the Apple TV makes the TV switch to it (HDMI-CEC); then ask the TV which input that is.
        val input = runCatching {
            hub.appleTv.withClient { it.wake(); it.press(AtvButton.HOME) }
            delay(5000)
            hub.tv.currentInput()
        }.getOrNull()
        if (input != null && input.startsWith("HDMI")) {
            prefs.appleTvInput = input
            detected = input
        }
        detecting = false
    }

    Title("Apple TV input", "Which HDMI port is the Apple TV plugged into?")
    when {
        detecting -> Working("Switching the TV to the Apple TV to find out…")
        detected != null -> {
            Success("Found it: the Apple TV is on $detected")
            Primary("Continue", onClick = onDone)
            Secondary("That's wrong, let me pick") { detected = null }
        }
        testing != null -> {
            Text("Is the Apple TV on the screen now?", style = MaterialTheme.typography.titleMedium)
            Primary("Yes, that's it") { prefs.appleTvInput = testing!!; onDone() }
            Secondary("No, try another") { testing = null }
        }
        else -> {
            Text("Tap one. The TV switches to it so you can check.", color = Palette.TextDim)
            INPUTS.forEach { input ->
                Choice(input.replace("HDMI", "HDMI "), "Switch the TV to this input") {
                    testing = input
                    scope.launch { runCatching { hub.tv.setInput(input) } }
                }
            }
        }
    }
}

@Composable
internal fun SonosStep(hub: DeviceHub, onDone: () -> Unit) {
    val prefs = hub.dp
    var found by remember { mutableStateOf<List<FoundSonos>?>(null) }
    var chosen by remember { mutableStateOf(prefs.sonosName) }

    LaunchedEffect(Unit) { found = runCatching { hub.discovery.sonos() }.getOrDefault(emptyList()) }

    Title("Sonos (optional)", "Without this, volume goes through the Apple TV like the Siri remote. Adding the Sonos gives you an exact volume slider that works on every TV input.")
    when {
        chosen != null -> {
            Success("Volume controls ${chosen}")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppButton(onClick = { hub.volume(-1) }, Modifier.weight(1f)) { Text("Test −") }
                AppButton(onClick = { hub.volume(+1) }, Modifier.weight(1f)) { Text("Test +") }
            }
            Primary("Continue", onClick = onDone)
        }
        found == null -> Working("Looking for Sonos speakers…")
        found!!.isEmpty() -> {
            Problem("No Sonos found on this Wi-Fi.")
            Primary("Use Apple TV volume instead", onClick = onDone)
        }
        else -> {
            Text("Pick your soundbar", style = MaterialTheme.typography.titleMedium)
            found!!.forEach { s ->
                Choice(s.room, s.model) {
                    prefs.sonosIp = s.ip
                    prefs.sonosName = s.room
                    hub.sonos.reset()
                    chosen = s.room
                }
            }
            Secondary("Skip, use Apple TV volume", onClick = onDone)
        }
    }
}

@Composable
private fun SearchStep(hub: DeviceHub, onDone: () -> Unit) {
    val prefs = hub.prefs
    val context = LocalContext.current
    var key by remember { mutableStateOf("") }

    if (prefs.searchApiKey != null) {
        Title("Search", "Search across all your streaming services is ready.")
        Success("Search key installed")
        Primary("Continue", onClick = onDone)
        return
    }
    Title("Search", "To search shows across every service, the app uses a free key.")
    Numbered(
        "Tap \"Get a free key\" and sign up for the free plan.",
        "Copy your API key.",
        "Paste it below.",
    )
    Secondary("Get a free key") {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.movieofthenight.com/about/api")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    TextInput(key, { key = it.trim() }, "Paste API key")
    Primary("Save", enabled = key.length >= 10) { prefs.searchApiKey = key; onDone() }
    Secondary("Skip for now", onClick = onDone)
}

@Composable
private fun Done(hub: DeviceHub, onFinished: () -> Unit) {
    val prefs = hub.prefs
    Spacer(Modifier.height(32.dp))
    // The room's own TV, or the box that plays on it: with neither set up there's no room to build.
    if (hub.devicesIn(app.tvremote.data.LIVING_ROOM).isEmpty()) AllSet("You're all set")
    else AllSet("You're all set") { MoveIn(hub, app.tvremote.data.LIVING_ROOM) }
    listOf(
        "Apple TV" to (prefs.atvCredentials != null),
        "Samsung TV" to (prefs.tvIp != null),
        "Instant power-on" to (prefs.tvIpControlToken != null),
        "Volume" to true,
        "Search" to (prefs.searchApiKey != null),
    ).forEachIndexed { i, (label, done) ->
        Row(Modifier.arrives(5 + i * 2), verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.CheckCircle, null, tint = if (done) Palette.Green else Palette.SurfaceHighest)
            Spacer(Modifier.width(12.dp))
            Text(label + if (!done) " (skipped, finish anytime in Settings)" else "", color = if (done) Palette.Text else Palette.TextDim)
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(
        "Tip: pull down your notification shade for the mini remote, or add the TV Remote tile to Quick Settings.",
        color = Palette.TextDim,
        textAlign = TextAlign.Start,
    )
    Primary("Open the remote") {
        prefs.setupDone = true
        onFinished()
    }
}
