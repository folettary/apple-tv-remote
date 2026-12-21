package app.tvremote.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Guardrails against interrupting what's on by accident. An action that would take over the
 * screen (another input, another app, Play on something else, turning things off) runs at once
 * when nothing is playing, and asks first when something is playing or paused.
 */
object Guard {
    class Pending(val now: DeviceHub.NowPlaying, val action: String, val run: () -> Unit)

    val pending = mutableStateOf<Pending?>(null)

    /** Play pressed while the room's TV is off: say where it will turn on, and let you pick another room. */
    class PendingOff(val action: String, val run: () -> Unit)

    val pendingOff = mutableStateOf<PendingOff?>(null)

    /**
     * Play: asks first when something is playing (as [check] does), or when the room's TV is
     * known to be off, so a TV doesn't turn on in the wrong room. An unknown state (a Roku stick
     * can't tell) plays at once.
     */
    fun play(hub: DeviceHub, action: String, run: () -> Unit) {
        hub.scope.launch(Dispatchers.Main) {
            // Greyed out: nothing of yours answers here. Check once more in case that just changed.
            if (hub.playReady.value == false) {
                runCatching { hub.findHouseHere() }
                if (hub.playReady.value == false) {
                    Haptics.tick()
                    hub.say("Can't reach any of your devices. Join the Wi-Fi of a house with your TVs.")
                    return@launch
                }
            }
            val now = runCatching { hub.playingNow() }.getOrNull()
            when {
                now != null -> { Haptics.tick(); pending.value = Pending(now, action, run) }
                hub.activeOn.value == false -> { Haptics.tick(); pendingOff.value = PendingOff(action, run) }
                else -> run()
            }
        }
    }

    /** Runs [run] now, or asks first if something is playing. [action] names it: "Switch to HDMI 2". */
    fun check(hub: DeviceHub, action: String, run: () -> Unit) {
        hub.scope.launch(Dispatchers.Main) {
            val now = runCatching { hub.playingNow() }.getOrNull()
            if (now == null) run() else { Haptics.tick(); pending.value = Pending(now, action, run) }
        }
    }
}

@Composable
fun GuardDialog(hub: DeviceHub) {
    Leaving(Guard.pendingOff.value) { OffSheet(hub, it) }
    Leaving(Guard.pending.value.takeIf { Guard.pendingOff.value == null }) { InterruptSheet(it) }
}

/** Something is on: what, where and how far in, before taking over the screen. */
@Composable
private fun InterruptSheet(p: Guard.Pending) {
    val n = p.now
    val what = n.title?.let { t -> if (n.app != null && n.app != t) "$t (${n.app})" else t } ?: n.app ?: "Something"
    val at = n.positionNow()?.let { pos ->
        " at ${clock(pos)}" + (n.durationMs?.takeIf { it > 0 }?.let { " of ${clock(it)}" } ?: "")
    }.orEmpty()
    ActionSheet(
        onDismiss = { Guard.pending.value = null },
        icon = if (n.paused) AppIcons.Pause else AppIcons.PlayArrow,
        iconTint = Palette.Accent,
        title = if (n.paused) "Leave what's paused?" else "Interrupt what's playing?",
        message = "$what is ${if (n.paused) "paused" else "playing"} on ${n.device}$at.",
        primary = p.action,
        onPrimary = { Guard.pending.value = null; p.run() },
        secondary = "Keep watching",
    )
}

/**
 * Play pressed while the room's TV is off: which room it will turn on in, with every room
 * listed so you can send it somewhere else with one tap.
 */
@Composable
private fun OffSheet(hub: DeviceHub, p: Guard.PendingOff) {
    val on by hub.activeOn.collectAsState()
    val activeId by hub.activeTvId.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    val here by hub.hereHouse.collectAsState()
    // With houses: the rooms of the house you're at (or the room's own house).
    val rooms = remember(changes, here, activeId) {
        if (hub.hasHouses) hub.roomsIn(here ?: hub.houseOf(activeId)) else hub.allTvs()
    }
    val room = remember(changes, activeId) { hub.activeName }
    val what = p.action.removePrefix("Play ").trim()
    ActionSheet(
        onDismiss = { Guard.pendingOff.value = null },
        icon = AppIcons.PowerSettingsNew,
        iconTint = if (on == false) Palette.TextDim else Palette.Green,
        title = when (on) { false -> "$room TV is off"; true -> "$room is on"; null -> "Play in $room?" },
        message = if (on == false) "It'll turn on and start $what." else "$what will start here.",
        primary = if (on == false) "Turn on & play" else "Play",
        primaryIcon = if (on == false) AppIcons.PowerSettingsNew else AppIcons.PlayArrow,
        onPrimary = { Guard.pendingOff.value = null; p.run() },
        secondary = "Cancel",
    ) {
        if (rooms.size > 1) {
            Text("PLAY IN", style = SectionLabel)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rooms.forEach { (id, name) -> RoomOption(name, roomPlayerName(hub, id), id == activeId) { if (id != activeId) hub.switchTo(id) } }
            }
        }
    }
}

/** One room to play in: a card with its player, outlined in blue when picked. */
@Composable
private fun RoomOption(name: String, player: String?, picked: Boolean, onClick: () -> Unit) {
    val shape = Corners.Card
    Row(
        Modifier.tactile(shape, onClick = onClick).fillMaxWidth().background(if (picked) Palette.Accent.copy(alpha = 0.12f) else Palette.SurfaceHigh)
            .border(1.5.dp, if (picked) Palette.Accent else Palette.Outline, shape).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(if (picked) Palette.Accent else Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
            Icon(AppIcons.Tv, null, tint = if (picked) Palette.Background else Palette.TextDim, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Palette.Text)
            Text(player ?: "Nothing set up", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        if (picked) Icon(AppIcons.CheckCircle, null, tint = Palette.Accent, modifier = Modifier.size(22.dp))
    }
}

/**
 * The app's question sheet: slides up from the bottom over a dimmed screen, with a round icon,
 * a big title, a line of detail, anything extra, then the action (white, full width) and a
 * way out under it.
 */
@Composable
fun ActionSheet(
    onDismiss: () -> Unit,
    icon: ImageVector,
    iconTint: Color,
    title: String,
    message: String,
    primary: String,
    onPrimary: () -> Unit,
    secondary: String,
    primaryIcon: ImageVector? = null,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    val exit = LocalLeaving.current
    val leaving = exit?.leaving == true
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // Slides up from the bottom, and back down once it's answered (see [Leaving]).
        val shown = remember { androidx.compose.animation.core.MutableTransitionState(false) }.apply { targetState = !leaving }
        LaunchedEffect(exit, shown.isIdle) { if (leaving && shown.isIdle && !shown.currentState) exit?.done() }
        Box(
            Modifier.fillMaxSize().deafWhile(leaving).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            AnimatedVisibility(
                visibleState = shown,
                enter = slideInVertically(tween(380, easing = Motion.Glide)) { it } + fadeIn(tween(200)),
                exit = androidx.compose.animation.slideOutVertically(tween(300, easing = Motion.Glide)) { it } + androidx.compose.animation.fadeOut(tween(220, delayMillis = 60)),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(10.dp).navigationBarsPadding()
                        .clip(Corners.Large).background(Palette.Surface)
                        .border(1.dp, Palette.Outline, Corners.Large)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp).clip(CircleShape).background(iconTint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                            Icon(icon, null, tint = iconTint, modifier = Modifier.size(26.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Palette.Text)
                            Text(message, style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
                        }
                    }
                    extra()
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton(primary, Modifier.fillMaxWidth().height(54.dp), icon = primaryIcon, onClick = onPrimary)
                        AppButton(secondary, Modifier.fillMaxWidth(), style = ButtonStyle.Quiet, onClick = onDismiss)
                    }
                }
            }
        }
    }
}

private fun clock(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/**
 * Greys out a Play button while none of your devices can be reached (see [DeviceHub.playReady]).
 * Tapping it still explains why.
 */
@Composable
fun Modifier.playDim(): Modifier {
    val ready by app.tvremote.TvRemoteApp.instance.hub.playReady.collectAsState()
    return if (ready != false) this else this.then(Modifier.alpha(0.35f))
}
