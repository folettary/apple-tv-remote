package app.tvremote.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.EpisodeItem
import app.tvremote.devices.Shuffle
import app.tvremote.devices.Shuffle.Doing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What the pad's words leave free at the end and the bottom, for a button drawn over it. */
internal data class PadRoom(val end: Dp, val bottom: Dp) { companion object { val None = PadRoom(0.dp, 0.dp) } }

/** The shuffle in the room this remote is on. */
@Composable
internal fun shuffleHere(hub: DeviceHub): Shuffle.Run? {
    val run by hub.shuffle.run.collectAsState()
    val room by hub.activeTvId.collectAsState()
    return run?.takeIf { it.room == room }
}

/** A wide button with words when it's up to you; a round one while the TV handles it. */
private fun wide(r: Shuffle.Run) = r.blind || r.doing == Doing.DUE || r.doing == Doing.ASIDE || r.doing == Doing.STILL_THERE

internal fun padRoomFor(r: Shuffle.Run): PadRoom = if (wide(r)) PadRoom(0.dp, 62.dp) else PadRoom(74.dp, 0.dp)

/** The Shuffle button for beside Play on a show's page; null where its episodes can't be opened one by one. */
@Composable
internal fun shuffleButton(hub: DeviceHub, showId: String, imdbId: String?, title: String, eps: List<EpisodeItem>): (@Composable () -> Unit)? {
    val room by hub.activeTvId.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    if (!remember(eps, room, changes) { hub.shuffle.canShuffle(eps) }) return null
    return {
        AppIconButton(AppIcons.Shuffle, "Shuffle $title", Modifier.playDim().testTag("shuffle-start"), size = 52.dp, iconSize = 22.dp, background = Palette.SurfaceHighest) {
            Guard.play(hub, "Shuffle $title") { hub.shuffle.start(showId, imdbId, title) }
        }
    }
}

/** While shuffling: the next random one at the pad's bottom right, and what's going on at the top left. */
@Composable
internal fun BoxScope.PadShuffle(hub: DeviceHub, r: Shuffle.Run) {
    var sheet by remember { mutableStateOf(false) }
    AppButton(
        "Shuffle", Modifier.align(Alignment.TopStart).padding(14.dp).testTag("shuffle-chip").semantics { contentDescription = "Shuffle is on: see it or end it" },
        style = ButtonStyle.Secondary, small = true, pill = true, icon = AppIcons.Shuffle,
    ) { sheet = true }
    val motion = rememberMotionOn()
    AnimatedContent(
        wide(r), Modifier.align(Alignment.BottomEnd).padding(14.dp), contentAlignment = Alignment.BottomEnd,
        transitionSpec = {
            val ms = if (motion) 260 else 0
            (fadeIn(tween(ms)) + scaleIn(tween(ms, easing = Motion.Glide), initialScale = if (motion) 0.9f else 1f)) togetherWith (fadeOut(tween(ms / 2)) + scaleOut(tween(ms / 2), targetScale = if (motion) 0.9f else 1f))
        },
        label = "nextRandom",
    ) { w ->
        if (w) AppButton(
            when (r.doing) { Doing.ASIDE -> "Back to ${r.title}"; Doing.STILL_THERE -> "Still watching? Next random"; else -> "Next random" },
            Modifier.fillMaxWidth().testTag("next-random"), icon = AppIcons.Shuffle,
        ) { hub.shuffle.next() }
        else RoundNext(r) { hub.shuffle.next() }
    }
    Leaving(sheet) { ShuffleSheet(hub, r) { sheet = false } }
}

/** The ring fills as the episode plays; near the end it counts down, and the next one comes on as it closes. */
@Composable
private fun RoundNext(r: Shuffle.Run, onClick: () -> Unit) {
    val p = rememberPress()
    val target = r.progress ?: 0f
    val part by animateFloatAsState(target, tween(if (rememberMotionOn()) 900 else 0), label = "episodeRing")
    val accent = LocalAccent.current
    Box(
        Modifier.press(p).size(66.dp).testTag("next-random").clip(CircleShape).background(Palette.SurfaceHighest)
            .drawWithContent {
                drawContent()
                val w = 4.dp.toPx()
                val at = Offset(w / 2, w / 2)
                val s = Size(size.width - w, size.height - w)
                drawArc(Color.White.copy(alpha = 0.14f), 0f, 360f, false, at, s, style = Stroke(w))
                if (part > 0f) drawArc(accent, -90f, 360f * part, false, at, s, style = Stroke(w, cap = StrokeCap.Round))
            }
            .pressClick(p, true, onClick)
            .semantics { contentDescription = r.nextIn?.let { "Next random episode in $it seconds. Press for it now" } ?: "Next random episode"; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        val left = r.nextIn
        if (left != null) Text("$left", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Palette.Text)
        else Icon(AppIcons.Shuffle, null, Modifier.size(26.dp), tint = Palette.Text)
    }
}

/** One line on what the shuffle is doing. */
internal fun shuffleLine(r: Shuffle.Run): String = when (r.doing) {
    Doing.OPENING -> "Opening ${r.episode.code} on ${r.service}."
    Doing.PLAYING -> if (r.blind) "This TV doesn't say when an episode ends, so press Next random when you want another." else "The next one comes on by itself when this ends."
    Doing.ENDING -> "The next one comes on in a few seconds."
    Doing.DUE -> if (r.blind) "This one should be over by now. Press Next random for another." else "The TV went quiet, so it won't jump by itself. Press Next random for another."
    Doing.ASIDE -> "Something else is on, so shuffle is waiting."
    Doing.STILL_THERE -> "Paused after a few episodes in a row. Press Next random to keep going."
}

@Composable
private fun ShuffleSheet(hub: DeviceHub, r: Shuffle.Run, onDismiss: () -> Unit) {
    val jumps by hub.shuffle.jumps.collectAsState()
    AppSheet("Shuffling ${r.title}", onDismiss = onDismiss) {
        ShuffleSheetBody(r, jumps) { hub.shuffle.end(); onDismiss() }
    }
}

@Composable
internal fun ShuffleSheetBody(r: Shuffle.Run, jumps: List<Shuffle.Jump>, onEnd: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${r.episode.code} · ${r.episode.title}", style = MaterialTheme.typography.titleMedium)
            Text(shuffleLine(r), color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
        }
        AppButton("End shuffle", Modifier.fillMaxWidth().testTag("shuffle-end"), style = ButtonStyle.Secondary, onClick = onEnd)
        if (jumps.isNotEmpty()) {
            Text("LATEST JUMPS", style = SectionLabel)
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                jumps.take(20).forEach { j ->
                    Row(Modifier.fillMaxWidth().clip(Corners.Card).background(Palette.SurfaceHigh).border(1.dp, Palette.Outline, Corners.Card).padding(12.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(jumpTitle(j), style = MaterialTheme.typography.bodyLarge)
                            Text(jumpDetail(j), color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.width(10.dp).height(1.dp))
                        Text(CLOCK.format(Instant.ofEpochMilli(j.at).atZone(ZoneId.systemDefault())), color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private val CLOCK = DateTimeFormatter.ofPattern("h:mm a")

internal fun jumpTitle(j: Shuffle.Jump): String = if (j.from == null) "Started with ${j.to}" else "${j.from} to ${j.to}"

/** "Jumped at 21:34 of 21:40 · playing 7 s later · Disney+ · Bedroom": enough to tell how it went from a screenshot. */
internal fun jumpDetail(j: Shuffle.Jump): String = listOfNotNull(
    when (j.why) {
        "start" -> null
        "pressed" -> "You pressed Next"
        "end" -> "Jumped by itself"
        "app went on" -> "The app had started its own next one"
        else -> "The episode had stopped"
    }?.let { w -> w + (j.positionMs?.let { p -> " at ${clockText(p)}" + (j.lengthMs?.let { " of ${if (j.listed) "about " else ""}${clockText(it)}" } ?: "") } ?: "") },
    when {
        j.blind -> "this TV doesn't say when it plays"
        j.tookMs != null -> "playing ${(j.tookMs + 500) / 1000}\u00A0s later"
        else -> "not seen playing yet"
    },
    j.startedAtMs?.takeIf { it > 30_000 }?.let { "opened at ${clockText(it)}" },
    if (j.neededPress) "stopped on its page first" else null,
    j.longestGapMs?.takeIf { it > 30_000 }?.let { "phone asleep for ${it / 1000} s" },
    j.toApp, j.room,
).joinToString(" · ").replaceFirstChar { it.uppercase() }
