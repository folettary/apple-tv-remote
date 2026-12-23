package app.tvremote.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tvremote.core.sonos.SonosMusic
import app.tvremote.core.sonos.SonosMusicReader
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.delay

/*
 * Music on the room's Sonos. With the TV off it has the touchpad: the song's sleeve with its
 * record turning beside it. Tap to pause (the record goes back in its sleeve), swipe for another
 * song. With the TV on, the TV keeps the pad and the music is a small round button in the top row.
 */

/** One turn of the record. */
private const val TURN_S = 3.6f

/** "SPOTIFY · LIVING ROOM", or every room when speakers play together. */
internal fun musicKicker(m: SonosMusic, room: String): String =
    listOf(m.source, m.rooms.joinToString(" + ").ifBlank { room }).filter { it.isNotBlank() }.joinToString(" · ").uppercase()

/** Where the song is now, counting along while it plays. */
@Composable
private fun songPosition(m: SonosMusic): Long? {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(m) { while (true) { now = System.currentTimeMillis(); if (m.paused || m.positionMs == null) break; delay(500) } }
    return m.positionNow(maxOf(now, m.atMs))
}

/** The touchpad while music plays and the TV is off. Only a picture: the touches are the pad's (see Touchpad). */
@Composable
internal fun BoxScope.PadMusic(hub: DeviceHub, m: SonosMusic, touch: Float, compact: Boolean) {
    val dim by animateFloatAsState(if (m.paused) 0.5f else 1f, tween(450), label = "musicDim")
    val sat by animateFloatAsState(if (m.paused) 0.5f else 1f, tween(450), label = "musicSat")
    val drift = rememberDrift(running = !m.paused)
    // The room the music fills: its cover, far out of focus.
    Box(Modifier.matchParentSize().background(Color(0xFF17171C)).testTag("pad-music")) {
        if (m.artUrl != null) NowArt(
            m.artUrl, Modifier.fillMaxSize().livingArt(drift, sat).graphicsLayer { scaleX = 1.25f; scaleY = 1.25f }.blur(36.dp),
            alpha = 0.8f * dim * (1f - 0.4f * touch),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.10f), 0.45f to Color.Black.copy(alpha = 0.22f),
                    0.78f to Palette.Background.copy(alpha = 0.78f), 1f to Palette.Background.copy(alpha = 0.94f),
                ),
            ),
        )
    }
    Column(Modifier.matchParentSize()) {
        Box(Modifier.fillMaxWidth().weight(1f).padding(top = if (compact) 10.dp else 18.dp)) {
            SongSwap(m, hub.sonos.skippedBack) { song -> RecordStage(song, compact) }
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, bottom = if (compact) 14.dp else 20.dp, top = 8.dp)
                .graphicsLayer { alpha = 1f - 0.4f * touch },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (m.paused) { PausedTag(); Spacer(Modifier.width(8.dp)) }
                Text(musicKicker(m, hub.activeName), style = KickerText, color = Palette.Text.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten())
            }
            AnimatedContent(
                m, contentKey = { it.title to it.artist }, label = "song", modifier = Modifier.padding(top = 5.dp),
                transitionSpec = { fadeIn(tween(260, delayMillis = 120)) togetherWith fadeOut(tween(120)) },
            ) { s ->
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        s.title, style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        color = Palette.Text, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten(),
                    )
                    val line = s.artist ?: "Live radio".takeIf { s.source == SonosMusicReader.RADIO }
                    if (line != null) Text(
                        line, style = MaterialTheme.typography.bodyMedium, color = Palette.Text.copy(alpha = 0.85f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten().padding(top = 2.dp),
                    )
                }
            }
            val pos = songPosition(m)
            val dur = m.durationMs
            if (!compact && pos != null && dur != null) { Spacer(Modifier.height(12.dp)); PadProgress(pos, dur) }
        }
    }
}

/** One song's picture at a time: a new one is pushed in from the side you skipped toward. */
@Composable
private fun SongSwap(m: SonosMusic, back: Boolean, content: @Composable (SonosMusic) -> Unit) {
    val motionOn = rememberMotionOn()
    val way = if (back) -1 else 1
    AnimatedContent(
        m, contentKey = { Triple(it.source, it.title, it.artist) }, label = "record", modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            if (!motionOn) ContentTransform(fadeIn(tween(120)), fadeOut(tween(120)))
            else ContentTransform(
                slideInHorizontally(spring(dampingRatio = 0.8f, stiffness = 220f)) { it * way },
                slideOutHorizontally(tween(300, easing = FastOutLinearInEasing)) { -it * way },
                sizeTransform = SizeTransform(clip = false),
            )
        },
    ) { song ->
        val lean by transition.animateFloat({ spring(dampingRatio = 0.7f, stiffness = 200f) }, label = "lean") {
            when (it) { EnterExitState.PreEnter -> 10f * way; EnterExitState.Visible -> 0f; EnterExitState.PostExit -> -10f * way }
        }
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = if (motionOn) lean else 0f }) { content(song) }
    }
}

/** The sleeve and record, as big as the space over the words allows. */
@Composable
private fun RecordStage(m: SonosMusic, compact: Boolean) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    // The record stands out of the sleeve by 45% of its width.
    val side = minOf(maxHeight * (if (compact) 0.92f else 0.86f), maxWidth * 0.58f, 236.dp).coerceAtLeast(24.dp)
    Record(m.artUrl, m.paused, side)
}

/**
 * A sleeve [side] wide with its record. Playing, the record is out and turning; paused, it slides
 * back in. The sleeve stays centered with whatever shows of the record.
 */
@Composable
internal fun Record(art: String?, paused: Boolean, side: Dp, still: Boolean = false) {
    val motionOn = rememberMotionOn() && !still
    // A record that's just been put on starts in its sleeve.
    var out by remember { mutableStateOf(!motionOn && !paused) }
    LaunchedEffect(paused, motionOn) { if (!paused && motionOn && !out) delay(260); out = !paused }
    val slide by animateFloatAsState(if (out) 1f else 0f, if (motionOn) spring(dampingRatio = 0.86f, stiffness = 110f) else androidx.compose.animation.core.snap(), label = "slide")
    val turn = rememberDrift(running = !paused && motionOn)
    Box(Modifier.size(side).graphicsLayer { translationX = -side.toPx() * 0.225f * slide }.testTag("record")) {
        Box(
            Modifier.padding(side * 0.02f).fillMaxSize().graphicsLayer { translationX = side.toPx() * 0.45f * slide }
                .shadow(if (still) 0.dp else 8.dp, CircleShape).drawBehind {
                    val r = size.minDimension / 2f
                    drawCircle(Color(0xFF121215))
                    // Grooves, a wider one between songs, and the light lying across them.
                    var at = r * 0.40f
                    var i = 0
                    while (at < r * 0.97f) {
                        drawCircle(Color.White.copy(alpha = if (i % 9 == 8) 0.02f else 0.075f), radius = at, style = Stroke(r * 0.008f))
                        at += r * (if (i % 9 == 8) 0.035f else 0.021f); i++
                    }
                    val shine = Color.White.copy(alpha = 0.17f)
                    val none = Color.White.copy(alpha = 0f)
                    drawCircle(Brush.sweepGradient(0f to none, 0.07f to none, 0.13f to shine, 0.19f to none, 0.57f to none, 0.63f to shine, 0.69f to none, 1f to none))
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(side * 0.34f).graphicsLayer { rotationZ = turn.floatValue / TURN_S * 360f % 360f }.clip(CircleShape), contentAlignment = Alignment.Center) {
                Cover(art, Modifier.fillMaxSize(), side * 0.12f)
                Box(Modifier.size(side * 0.04f).clip(CircleShape).background(Color(0xFF0B0B0D)))
            }
        }
        val shape = RoundedCornerShape(side * 0.03f)
        Box(Modifier.fillMaxSize().shadow(if (still) 0.dp else 14.dp, shape).clip(shape).border(1.dp, Color.White.copy(alpha = 0.14f), shape)) {
            Cover(art, Modifier.fillMaxSize(), side * 0.3f)
        }
    }
}

/** The cover, over a plain sleeve with a note that shows until it's in, or when there's none. */
@Composable
private fun Cover(art: String?, modifier: Modifier, note: Dp) {
    Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF3A3A46), Color(0xFF212129)))), contentAlignment = Alignment.Center) {
        Icon(AppIcons.MusicNote, null, tint = Color.White.copy(alpha = 0.55f), modifier = Modifier.size(note))
        if (art != null) NowArt(art, Modifier.fillMaxSize())
    }
}

/** Music on a room's TV in the house: its record on a small screen, just the cover in the round window. */
@Composable
internal fun BoxScope.MusicFace(n: DeviceHub.NowPlaying) {
    val a = if (n.paused) 0.6f else 1f
    BoxWithConstraints(Modifier.matchParentSize().background(Color(0xFF17171C)).testTag("music-face"), contentAlignment = Alignment.Center) {
        val high = maxHeight
        if (maxWidth < high * 1.2f) Cover(n.artworkUrl, Modifier.fillMaxSize().graphicsLayer { alpha = a }, maxWidth * 0.5f)
        else {
            if (n.artworkUrl != null) NowArt(n.artworkUrl, Modifier.fillMaxSize().graphicsLayer { scaleX = 1.3f; scaleY = 1.3f }.blur(high * 0.12f), alpha = 0.7f * a)
            Box(Modifier.graphicsLayer { alpha = a }) { Record(n.artworkUrl, n.paused, high * 0.72f, still = true) }
        }
    }
}

// ------------------------------------------------------------------ around the pad

/** True for a moment after the music comes on or goes, so the buttons move only when you saw it happen. */
@Composable
internal fun musicMotion(hub: DeviceHub, on: Boolean): Boolean {
    val room by hub.activeTvId.collectAsState()
    val was = remember(room) { arrayOf(on, 0L) }
    // Read as it changes: the first frame of the change has to know already.
    if (was[0] != on) { was[0] = on; was[1] = System.currentTimeMillis() }
    var tick by remember(room) { mutableStateOf(0) }
    LaunchedEffect(room, on) { delay(1600); tick++ }
    return tick >= 0 && System.currentTimeMillis() - (was[1] as Long) < 1500
}

/** "Sonos Playing" in the status row. */
@Composable
internal fun MusicChip(hub: DeviceHub) {
    val m = hub.music.collectAsState().value ?: return
    DeviceChip("Sonos", if (m.paused) Palette.Amber else Palette.Green, if (m.paused) "Paused" else "Playing")
}

/** The previous or next song; it dims when there isn't one to go to (live radio). */
@Composable
internal fun SkipSong(forward: Boolean, m: SonosMusic, size: Dp, onClick: () -> Unit) {
    val can = if (forward) m.canNext else m.canPrevious
    Box(Modifier.graphicsLayer { alpha = if (can) 1f else 0.35f }) {
        RemoteButton(if (forward) AppIcons.SkipNext else AppIcons.SkipPrevious, if (forward) "Next song" else "Previous song", size = size) { if (can) onClick() }
    }
}

/** The music while the TV has the touchpad: its cover, round and turning, in the top row. Tap for its buttons. */
@Composable
internal fun MusicButton(hub: DeviceHub) {
    val m = hub.music.collectAsState().value
    var open by remember { mutableStateOf(false) }
    if (m != null) {
        val turn = rememberDrift(running = !m.paused)
        Box(
            Modifier.size(40.dp).clip(CircleShape).testTag("music-button")
                .border(1.5.dp, (if (m.paused) Palette.Amber else Palette.Green).copy(alpha = 0.8f), CircleShape)
                .clickable { Haptics.click(); open = true }
                .semantics { contentDescription = "Music: ${m.title}"; role = Role.Button },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.padding(3.dp).fillMaxSize().graphicsLayer { rotationZ = turn.floatValue / TURN_S * 180f % 360f }.clip(CircleShape)) { Cover(m.artUrl, Modifier.fillMaxSize(), 18.dp) }
            Box(Modifier.size(6.dp).clip(CircleShape).background(Color(0xFF0B0B0D)))
        }
        Spacer(Modifier.width(8.dp))
    }
    LaunchedEffect(m == null) { if (m == null) open = false }
    Leaving(m.takeIf { open }) { MusicSheet(hub, it) { open = false } }
}

@Composable
private fun MusicSheet(hub: DeviceHub, m: SonosMusic, onClose: () -> Unit) {
    AppSheet(null, onDismiss = onClose) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Cover(m.artUrl, Modifier.size(92.dp).clip(Corners.Large), 34.dp)
            Column(Modifier.weight(1f)) {
                Text(musicKicker(m, hub.activeName), style = KickerText, color = Palette.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten())
                Text(m.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Palette.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten().padding(top = 4.dp))
                m.artist?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Palette.Text.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten()) }
            }
        }
        val pos = songPosition(m)
        val dur = m.durationMs
        if (pos != null && dur != null) { Spacer(Modifier.height(16.dp)); PadProgress(pos, dur) }
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
        ) {
            SkipSong(false, m, 56.dp) { hub.musicSkip(false) }
            AppIconButton(
                if (m.paused) AppIcons.PlayArrow else AppIcons.Pause, if (m.paused) "Play" else "Pause",
                size = 64.dp, iconSize = 26.dp, tint = Palette.Background, background = Palette.Text,
                glyph = { PlayPauseGlyph(m.paused, 26.dp, Palette.Background) },
            ) { hub.musicToggle() }
            SkipSong(true, m, 56.dp) { hub.musicSkip(true) }
        }
    }
}
