package app.tvremote.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.EpisodeItem
import app.tvremote.devices.Shuffle
import app.tvremote.devices.Shuffle.Doing
import kotlinx.coroutines.delay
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
private fun wide(r: Shuffle.Run) = (r.blind && r.doing != Doing.OPENING) || r.doing == Doing.DUE || r.doing == Doing.ASIDE || r.doing == Doing.KEPT || r.doing == Doing.STUCK

internal fun padRoomFor(r: Shuffle.Run): PadRoom = if (wide(r)) PadRoom(0.dp, 62.dp) else PadRoom(74.dp, 0.dp)

/** The Shuffle button for beside Play on a show's page; null where its episodes can't be opened one by one. */
@Composable
internal fun shuffleButton(hub: DeviceHub, showId: String, imdbId: String?, title: String, poster: String?, eps: List<EpisodeItem>): (@Composable () -> Unit)? {
    val room by hub.activeTvId.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    if (!remember(eps, room, changes) { hub.shuffle.canShuffle(eps) }) return null
    return {
        val finding by hub.shuffle.finding.collectAsState()
        val busy = finding == "show:$showId"
        AppIconButton(AppIcons.Shuffle, "Shuffle $title", Modifier.playDim().testTag("shuffle-start"), size = 52.dp, iconSize = 22.dp, background = Palette.SurfaceHighest, glyph = if (busy) ({ BusyDot(8.dp) }) else null) {
            Guard.play(hub, "Shuffle $title", poster) { hub.shuffle.start(showId, imdbId, title, poster) }
        }
    }
}

/** While shuffling: the next random one at the pad's bottom right, and what's going on at the top left. */
@Composable
internal fun BoxScope.PadShuffle(hub: DeviceHub, r: Shuffle.Run) {
    var sheet by remember { mutableStateOf(false) }
    AppButton(
        if (r.mix.shows.size > 1) r.mix.name else "Shuffle", Modifier.align(Alignment.TopStart).padding(start = 14.dp, top = 14.dp, end = 120.dp).testTag("shuffle-chip").semantics { contentDescription = "Shuffle is on: see it or end it" },
        style = ButtonStyle.Secondary, small = true, pill = true, icon = AppIcons.Shuffle,
    ) { sheet = true }
    val motion = rememberMotionOn()
    if (r.doing != Doing.STILL_THERE) AnimatedContent(
        wide(r), Modifier.align(Alignment.BottomEnd).padding(14.dp), contentAlignment = Alignment.BottomEnd,
        transitionSpec = {
            val ms = if (motion) 260 else 0
            (fadeIn(tween(ms)) + scaleIn(tween(ms, easing = Motion.Glide), initialScale = if (motion) 0.9f else 1f)) togetherWith (fadeOut(tween(ms / 2)) + scaleOut(tween(ms / 2), targetScale = if (motion) 0.9f else 1f))
        },
        label = "nextRandom",
    ) { w ->
        if (w) PlayButton(
            when (r.doing) { Doing.ASIDE -> "Back to ${r.mix.name}"; Doing.KEPT -> "Back to random"; else -> "Next random" },
            Modifier.fillMaxWidth().testTag("next-random"), rememberPosterLight(r.show.poster), icon = AppIcons.Shuffle,
        ) { hub.shuffle.next() }
        else RoundNext(r) { hub.shuffle.next() }
    }
    // What's next, while there's time to change your mind; or whether anybody's still there.
    val card = when {
        r.doing == Doing.STILL_THERE -> r
        r.doing == Doing.ENDING && r.next != null -> r
        else -> null
    }
    var shown by remember { mutableStateOf(card) }
    if (card != null) shown = card
    AnimatedVisibility(
        card != null, Modifier.align(Alignment.TopCenter).padding(12.dp),
        enter = if (motion) fadeIn(tween(200)) + slideInVertically(Motion.pop()) { -it / 4 } else fadeIn(tween(0)),
        exit = fadeOut(tween(if (motion) 180 else 0)),
    ) { shown?.let { if (it.doing == Doing.STILL_THERE) StillThere(hub, it) else UpNext(hub, it) } }
    Leaving(sheet) { ShuffleSheet(hub, r) { sheet = false } }
}

/** The ring fills as the episode plays; near the end it counts down, and the next one comes on as it closes. */
@Composable
private fun RoundNext(r: Shuffle.Run, onClick: () -> Unit) {
    val p = rememberPress()
    val motionOn = rememberMotionOn()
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
        // A turn for every new deal.
        val turn by animateFloatAsState(360f * r.deal, tween(if (motionOn) 700 else 0, easing = Motion.Glide), label = "dealTurn")
        val left = r.nextIn
        if (left != null) Text("$left", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Palette.Text)
        else Icon(AppIcons.Shuffle, null, Modifier.size(26.dp).graphicsLayer { rotationZ = turn }, tint = Palette.Text)
    }
}

/** A card at the top of the pad: a picture, three lines and two buttons. */
@Composable
private fun PadCard(tag: String, art: String?, kicker: String, title: String, line: String, buttons: @Composable RowScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().testTag(tag).clip(Corners.Large).background(Palette.SurfaceHigh).border(1.dp, Color.White.copy(alpha = 0.1f), Corners.Large)
            // A tap between the buttons mustn't press OK on the TV.
            .pointerInput(Unit) { detectTapGestures { } }.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (art != null) FadeImage(art, null, Modifier.size(width = 86.dp, height = 50.dp).clip(Corners.Small)) {}
            Column(Modifier.weight(1f)) {
                Text(kicker, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten())
                Text(line, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten())
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = buttons)
    }
}

@Composable
private fun UpNext(hub: DeviceHub, r: Shuffle.Run) {
    val n = r.next ?: return
    val part = n.part
    PadCard(
        "up-next", n.episode.still ?: n.show.poster, listOfNotNull(if (part != null) "Part $part" else "Next", r.nextIn?.let { "in $it" }).joinToString(" "),
        n.show.title, "${n.episode.code} · ${n.episode.title}",
    ) {
        AppButton(if (part != null) "Skip part $part" else "Another one", Modifier.weight(1f).testTag("another"), style = ButtonStyle.Secondary, small = true) { hub.shuffle.another() }
        AppButton("Keep this on", Modifier.weight(1f).testTag("keep"), style = ButtonStyle.Secondary, small = true) { hub.shuffle.keep() }
    }
}

@Composable
private fun StillThere(hub: DeviceHub, r: Shuffle.Run) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(5_000); now = System.currentTimeMillis() } }
    PadCard(
        "still-there", null, "Shuffle paused", "Still watching?",
        r.offAt?.let { "The TV turns off in ${((it - now + 59_999) / 60_000).coerceAtLeast(1)} min" } ?: "Keep going whenever you like.",
    ) {
        AppButton("Turn off now", Modifier.weight(1f), style = ButtonStyle.Secondary, small = true) { hub.shuffle.turnOff() }
        PlayButton("Keep going", Modifier.weight(1f).testTag("keep-going"), rememberPosterLight(r.show.poster), small = true) { hub.shuffle.next() }
    }
}

/** One line on what the shuffle is doing. */
internal fun shuffleLine(r: Shuffle.Run): String = when (r.doing) {
    Doing.OPENING -> "Opening ${r.episode.code} on ${r.service}."
    Doing.PLAYING -> if (r.blind) "This TV doesn't say when an episode ends, so press Next random when you want another." else "The next one comes on by itself when this ends."
    Doing.ENDING -> "The next one comes on in a few seconds."
    Doing.DUE -> if (r.blind) "This one should be over by now. Press Next random for another." else "The TV went quiet, so it won't jump by itself. Press Next random for another."
    Doing.ASIDE -> "Something else is on, so shuffle is waiting."
    Doing.KEPT -> "The app goes on in order. Press Back to random when you've had enough."
    Doing.STUCK -> "Nothing started on the TV. See what it shows, then press Next random."
    Doing.STILL_THERE -> "Paused after a few episodes in a row. Nobody had touched anything for a while."
}

@Composable
private fun ShuffleSheet(hub: DeviceHub, r: Shuffle.Run, onDismiss: () -> Unit) {
    val jumps by hub.shuffle.jumps.collectAsState()
    AppSheet("Shuffling ${r.mix.name}", onDismiss = onDismiss) {
        ShuffleSheetBody(r, jumps, onChange = { onDismiss(); MixMaker.open(r.mix) }) { hub.shuffle.end(); onDismiss() }
    }
}

@Composable
internal fun ShuffleSheetBody(r: Shuffle.Run, jumps: List<Shuffle.Jump>, onChange: () -> Unit = {}, onEnd: () -> Unit) {
    Column(Modifier.padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (r.adopted) "${r.title}, in order" else listOfNotNull(r.title.takeIf { r.mix.shows.size > 1 }, r.episode.code, r.episode.title).joinToString(" · "), style = MaterialTheme.typography.titleMedium)
            Text(shuffleLine(r), color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppButton(if (r.mix.shows.size > 1) "Change the mix" else "Add shows", Modifier.weight(1f).testTag("shuffle-change"), style = ButtonStyle.Secondary, onClick = onChange)
            AppButton("End shuffle", Modifier.weight(1f).testTag("shuffle-end"), style = ButtonStyle.Secondary, onClick = onEnd)
        }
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

internal fun jumpTitle(j: Shuffle.Jump): String = listOfNotNull(j.toShow, j.to).joinToString(" ").let { to -> if (j.from == null) (if (j.why == "start") "Started with $to" else "On to $to") else "${listOfNotNull(j.fromShow, j.from).joinToString(" ")} to $to" }

/** "Jumped at 21:34 of 21:40 · playing 7 s later · Disney+ · Bedroom": enough to tell how it went from a screenshot. */
internal fun jumpDetail(j: Shuffle.Jump): String = listOfNotNull(
    when (j.why) {
        "start" -> null
        "pressed" -> "You pressed Next"
        "end" -> "Jumped by itself"
        "didn't start" -> "The one before never started"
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
