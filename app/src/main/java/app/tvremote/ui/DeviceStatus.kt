package app.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.LinkStatus

/**
 * One way every device says what it's doing, in the same five kinds of words:
 *  - On (with what's in front: "On · Netflix", "On · HDMI 2"), or idle (Screensaver, Home screen)
 *  - Asleep / Standby: it answers, and power wakes it
 *  - Off: it isn't answering, but that's normal for it (a Roku TV in deep standby)
 *  - Waking… / Turning on… / Connecting…: something's under way
 *  - Awake: a stick is on; whether its TV is, it can't tell
 *  - Not answering / Needs pairing / Needs approval: you have to do something (tap for why)
 * Each kind reads only its own device's checks, so one device's words never change another's.
 */
enum class Tone { ON, IDLE, ASLEEP, OFF, BUSY, PROBLEM }

/** [note]: a line the remote's pad shows under this state (not in the chip). */
data class DeviceState(val tone: Tone, val word: String, val detail: String? = null, val why: String? = null, val note: String? = null) {
    val color: Color get() = when (tone) {
        Tone.ON -> Palette.Green
        Tone.IDLE -> Palette.Green.copy(alpha = 0.6f)
        Tone.ASLEEP, Tone.OFF -> Palette.TextDim
        Tone.BUSY -> Palette.Amber
        Tone.PROBLEM -> Palette.Red
    }
    /** "On · Netflix", "Asleep". */
    val text: String get() = listOfNotNull(word, detail?.takeIf { it.isNotBlank() }).joinToString(" · ")
}

/** The Apple TV's state, or null when the room has none. */
@Composable
fun appleTvState(hub: DeviceHub): DeviceState? {
    hub.appleTv.status.collectAsState().value; hub.appleTv.awake.collectAsState().value
    hub.poweringOn.collectAsState().value; hub.poweringOff.collectAsState().value; hub.nowPlaying.collectAsState().value
    return appleTvStateNow(hub)
}

/** [appleTvState] from the devices' current values (for the notification and tile). */
fun appleTvStateNow(hub: DeviceHub): DeviceState? {
    val powering = hub.poweringOn.value
    return when (hub.appleTv.status.value) {
        LinkStatus.NOT_SET_UP -> null
        LinkStatus.CONNECTING -> DeviceState(Tone.BUSY, if (powering) "Waking…" else if (hub.turningOff("atv")) "Turning off…" else "Connecting…")
        LinkStatus.OFFLINE -> if (powering) DeviceState(Tone.BUSY, "Waking…") else DeviceState(
            Tone.PROBLEM, NOT_ANSWERING,
            why = "The Apple TV didn't answer. Check that it's plugged in and on this Wi-Fi. If it was just unplugged, give it a minute to start.",
        )
        LinkStatus.CONNECTED -> when (hub.appleTv.awake.value) {
            true -> if (hub.turningOff("atv")) DeviceState(Tone.BUSY, "Turning off…") else DeviceState(Tone.ON, "On", detail = hub.nowPlaying.value?.takeIf { it.device == "Apple TV" }?.app)
            false -> if (powering) DeviceState(Tone.BUSY, "Waking…") else DeviceState(Tone.ASLEEP, "Asleep")
            null -> DeviceState(Tone.ON, "Connected")
        }
    }
}

/** The Samsung TV's state, or null when the room has none. */
@Composable
fun samsungState(hub: DeviceHub): DeviceState? {
    hub.tv.isOn.collectAsState().value; hub.tv.answers.collectAsState().value
    hub.poweringOff.collectAsState().value; hub.prefs.changes.collectAsState().value
    hub.poweringOn.collectAsState().value; hub.roomInput.collectAsState().value; hub.activeTvId.collectAsState().value
    return samsungStateNow(hub)
}

fun samsungStateNow(hub: DeviceHub): DeviceState? {
    if (!hub.hasTv || hub.tvIsSmart) return null
    val tv = hub.tv
    val isOn = tv.isOn.value
    val input = hub.roomInput.value[hub.activeTvId.value]?.let { i -> hub.roomInputs().firstOrNull { it.first == i }?.second }
    return when {
        isOn == true && hub.turningOff("tv") -> DeviceState(Tone.BUSY, "Turning off…")
        isOn == true -> DeviceState(Tone.ON, "On", detail = input)
        hub.poweringOn.value -> DeviceState(Tone.BUSY, "Turning on…")
        isOn == false && tv.answers.value == true -> DeviceState(Tone.ASLEEP, "Standby")
        isOn == false && tv.canWake && hub.dp.tvSaidOff -> DeviceState(Tone.OFF, "Off")
        isOn == false && tv.canWake -> tvQuiet(hub, "TV", hub.dp.tvIp)
        isOn == false -> DeviceState(
            Tone.PROBLEM, "Can't turn on",
            why = "The TV is off and the app has no way to wake it yet. On the TV, turn on IP Remote (Settings > General > External Device Manager), or turn the TV on once with its own remote while the app is open so the app learns its address.",
        )
        else -> DeviceState(Tone.BUSY, "Checking…")
    }
}

/** The room's Roku, Google TV or Fire TV, or null when it has none. */
@Composable
fun smartState(hub: DeviceHub): DeviceState? {
    val st = hub.smart ?: return null
    st.isOn.collectAsState().value; st.status.collectAsState().value; st.frontApp.collectAsState().value
    st.screensaver.collectAsState().value; hub.poweringOn.collectAsState().value; hub.vizio.isOn.collectAsState().value; hub.lg.isOn.collectAsState().value
    hub.poweringOff.collectAsState().value; hub.nowPlaying.collectAsState().value; hub.prefs.changes.collectAsState().value
    return smartStateNow(hub)
}

fun smartStateNow(hub: DeviceHub): DeviceState? {
    val st = hub.smart ?: return null
    val isOn = st.isOn.value
    val status = st.status.value
    val front = st.frontApp.value
    val fire = st === hub.fireTv
    val google = st === hub.googleTv
    val rokuPlayer = st === hub.roku && hub.roku.isPlayer
    st.needsYou?.let { need ->
        return DeviceState(
            Tone.PROBLEM, need,
            why = if (fire) "The Fire TV stopped allowing this phone. In Settings > Rooms, open this room and tap Approve again, then pick Always allow on the TV."
            else "The Google TV doesn't know this phone anymore. In Settings > Rooms, open this room and pair it again.",
        )
    }
    if (hub.poweringOn.value && isOn != true) return DeviceState(Tone.BUSY, if (fire) "Waking…" else "Turning on…")
    if (hub.turningOff("tv") && isOn != false && status != LinkStatus.OFFLINE) return DeviceState(Tone.BUSY, "Turning off…")
    // Beside a Vizio or LG, the TV knows whether it's on and a stick can't: the TV off is the room off,
    // whatever app the stick last had in front. The chip and the pad both read this.
    if (hub.tvPanel?.isOn?.value == false && status != LinkStatus.OFFLINE && !hub.poweringOn.value) return DeviceState(Tone.ASLEEP, "TV off")
    if (status == LinkStatus.CONNECTING && isOn != true) return DeviceState(Tone.BUSY, "Connecting…")
    // A stick can't see its TV: awake is all it can say, until something really plays (or the
    // Vizio or LG beside it says the TV is on).
    val seen = !st.cantSeeTv || hub.tvPanel?.isOn?.value == true || hub.nowPlaying.value.let { it != null && !it.paused && !it.isMusic }
    val onWord = if (seen) "On" else AWAKE
    val unseen = if (seen) null else "A ${if (fire) "Fire TV" else "Roku"} plugged into a TV knows only that it's awake itself. It can't tell whether the TV is on."
    if (rokuPlayer) return when {
        status == LinkStatus.OFFLINE -> cantReach(hub, "Roku", hub.roku.entry?.ip)
        // Asleep (turned off from the app or its own remote): the TV went off with it.
        isOn == false -> DeviceState(Tone.ASLEEP, "Asleep")
        front != null -> DeviceState(Tone.ON, onWord, detail = front, why = unseen)
        hub.roku.frontKnown -> DeviceState(Tone.IDLE, onWord, detail = "Home screen", why = unseen)
        else -> DeviceState(Tone.IDLE, onWord, why = unseen)
    }
    return when (isOn) {
        true -> if (st.screensaver.value) DeviceState(Tone.IDLE, "Screensaver", why = unseen) else DeviceState(Tone.ON, onWord, detail = front, why = unseen)
        false -> when {
            // Answering with its screen off: power wakes it at once.
            status == LinkStatus.CONNECTED -> DeviceState(
                Tone.ASLEEP, if (fire) "Asleep" else "Standby",
                // A TV that ignored the Fire TV's "off" in the setup test (it just shows No Signal).
                note = if (fire && hub.fireTv.entry?.cecPowerOff == false) "This TV stays on when the Fire TV sleeps. Turn it off with its own remote." else null,
            )
            // A sleeping Fire TV still answers, so silence means a real problem.
            fire -> cantReach(hub, "Fire TV", hub.fireTv.entry?.ip, hub.fireTv.whyOffline)
            // Gone without having said it was off: that could be the Wi-Fi as well.
            !hub.dp.tvSaidOff -> tvQuiet(hub, st.kindName, st.entry?.ip)
            google -> DeviceState(
                Tone.OFF, "Off",
                why = "The TV is fully off, so it isn't on the network. To let the app turn it on, turn on network standby on the TV (often Settings > System > Power, called Wake on Wi-Fi or Network standby).",
            )
            // A Roku TV in deep standby drops off the network: that's just off.
            else -> DeviceState(Tone.OFF, "Off")
        }
        null -> if (status == LinkStatus.OFFLINE) cantReach(hub, st.kindName, st.entry?.ip) else DeviceState(Tone.BUSY, "Checking…")
    }
}

/** The Vizio or LG beside a stick: whether the TV itself is on (null when the room has none in use). */
@Composable
fun panelState(hub: DeviceHub): DeviceState? {
    hub.vizio.isOn.collectAsState().value; hub.vizio.status.collectAsState().value
    hub.lg.isOn.collectAsState().value; hub.lg.status.collectAsState().value
    hub.poweringOff.collectAsState().value; hub.prefs.changes.collectAsState().value
    hub.poweringOn.collectAsState().value; hub.activeTvId.collectAsState().value
    return panelStateNow(hub)
}

fun panelStateNow(hub: DeviceHub): DeviceState? {
    val p = hub.tvPanel ?: return null
    val isOn = p.isOn.value
    return when {
        isOn == true && hub.turningOff("tv") -> DeviceState(Tone.BUSY, "Turning off…")
        isOn == true -> DeviceState(Tone.ON, "On")
        hub.poweringOn.value -> DeviceState(Tone.BUSY, "Turning on…")
        isOn == false && p.status.value == LinkStatus.CONNECTED -> DeviceState(Tone.ASLEEP, "Standby")
        isOn == false && hub.dp.tvSaidOff -> DeviceState(Tone.OFF, "Off", why = p.wakeHelp)
        isOn == false -> tvQuiet(hub, p.brand, (if (p === hub.vizio) hub.dp.vizioHost else hub.dp.lgHost)?.substringBefore(':'))
        else -> DeviceState(Tone.BUSY, "Checking…")
    }
}

/** The room's main device for one-line summaries (notification, tile, room list): its TV, else its Apple TV. */
fun roomStateNow(hub: DeviceHub): DeviceState? =
    panelStateNow(hub) ?: (if (hub.hasTv) (if (hub.smart != null) smartStateNow(hub) else samsungStateNow(hub)) else null) ?: appleTvStateNow(hub)

private fun cantReach(hub: DeviceHub, what: String, ip: String?, known: String? = null) = DeviceState(
    Tone.PROBLEM, NOT_ANSWERING,
    why = hub.whyApart(what, ip) ?: known ?: "The $what didn't answer. Check that it's plugged in and on this Wi-Fi.${last(ip)}",
)

private fun last(ip: String?) = ip?.let { " Its last address was $it." }.orEmpty()

/** A TV that went quiet without saying it was off. It may be: some leave the network then. */
private fun tvQuiet(hub: DeviceHub, what: String, ip: String?) = DeviceState(
    Tone.PROBLEM, NOT_ANSWERING, why = hub.whyApart(what, ip) ?: "The $what may be fully off, unplugged, or on another Wi-Fi.${last(ip)}",
)

/** What a device that should answer and doesn't is called, everywhere. Never "Off": that's only for one that said so. */
internal const val NOT_ANSWERING = "Not answering"
/** A stick that's on, behind a TV it can't see. */
internal const val AWAKE = "Awake"

/**
 * A device's status chip: a dot (a moon while asleep) and its name and state. When there's
 * something to explain (Not answering, Off with a fix, a stick that can't see its TV), a tap says
 * why and offers to look again, or to turn the TV on again.
 */
@Composable
fun DeviceStatusChip(hub: DeviceHub, device: String, state: DeviceState) {
    var explain by remember { mutableStateOf(false) }
    val why = state.why
    val looking by hub.looking.collectAsState()
    val unseen = hub.tvUnseen && (state.tone == Tone.ON || state.tone == Tone.IDLE)
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Palette.Surface)
            .then(if (why != null) Modifier.clickable { Haptics.click(); explain = true } else Modifier)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.tone == Tone.ASLEEP) Icon(AppIcons.Moon, null, tint = Palette.TextDim, modifier = Modifier.size(11.dp))
        else Box(Modifier.size(7.dp).clip(CircleShape).background(state.color))
        Spacer(Modifier.width(6.dp))
        Text(device, style = MaterialTheme.typography.labelMedium, color = Palette.Text)
        Spacer(Modifier.width(5.dp))
        Text(if (looking && state.tone == Tone.PROBLEM) "Looking…" else state.text, style = MaterialTheme.typography.labelMedium, color = if (state.tone == Tone.ON) Palette.Green else if (state.tone == Tone.PROBLEM) Palette.Red else Palette.TextDim, maxLines = 1)
    }
    Leaving(why.takeIf { explain }) { reason ->
        AppDialog(
            onDismissRequest = { explain = false },
            title = { Text("$device: ${state.word}") },
            text = { Text(reason, style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim) },
            confirmButton = {
                AppButton(style = ButtonStyle.Primary, onClick = {
                    explain = false
                    if (unseen) hub.wakeTvAgain() else hub.lookAgain()
                }) { Text(if (unseen) "Turn TV on again" else "Look again") }
            },
            dismissButton = { AppButton(style = ButtonStyle.Quiet, onClick = { explain = false }) { Text("OK") } },
        )
    }
}
