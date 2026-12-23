package app.tvremote.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.RoomVolume
import app.tvremote.devices.VolumeMove
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where the light stands, as shares of the screen's height: beside most phones' volume keys. */
private const val TUBE_TOP = 0.2f
private const val TUBE_HEIGHT = 0.33f

/**
 * The volume, over every screen: a line of light at the edge beside the phone's own volume keys, in
 * the color of what's playing. Where the room says its level (a Sonos, a Google TV, a Vizio or LG)
 * the light stands as high as the sound and can be dragged. Where it can't, light runs the way the
 * sound went and the number counts your presses: it never makes a level up.
 */
@Composable
fun EdgeLight(hub: DeviceHub) {
    val volume by hub.roomVolume.collectAsState()
    val move by hub.volumeMove.collectAsState()
    val room by hub.activeTvId.collectAsState()
    EdgeLight(volume, move.takeIf { it.room == room } ?: VolumeMove(id = move.id), rememberRoomLight(hub), hub::volumeTo)
}

/** The color of what's on in this room, the same light its remote's keys give off. */
@Composable
private fun rememberRoomLight(hub: DeviceHub): Color {
    val now = shownNowPlaying(hub)
    val music by hub.frontMusic.collectAsState()
    val front = hub.smart?.takeIf { hub.isSmart }?.frontApp?.collectAsState()?.value
    val art = music?.artUrl ?: now?.let { padArt(it) }
    val glow = rememberArtGlow(art)?.getOrNull(1)
    val light = glow ?: if (music == null) padLogo(nowService(now?.app ?: front))?.glowColor else null
    return light?.let { asLight(it) } ?: RestingLight
}

@Composable
internal fun EdgeLight(volume: RoomVolume?, move: VolumeMove, color: Color, onLevel: (Int) -> Unit) {
    val motionOn = rememberMotionOn()
    val scope = rememberCoroutineScope()
    // A press from before this screen opened isn't news.
    val first = remember { mutableLongStateOf(move.id) }
    var up by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    // While you hold it, it shows what you asked for: the room may still be on its way there.
    var asked by remember { mutableStateOf<Int?>(null) }
    val run = remember { Animatable(1f) }
    val kick = remember { Animatable(0f) }
    LaunchedEffect(move.id, move.missed, held) {
        if (move.id == first.longValue && !held && !up) return@LaunchedEffect
        if (move.at == 0L && !held) { up = false; return@LaunchedEffect }
        up = true
        if (held) return@LaunchedEffect
        delay(VolumeMove.STAYS_MS)
        up = false
    }
    LaunchedEffect(move.id) {
        if (move.id == first.longValue || move.at == 0L) return@LaunchedEffect
        asked = null
        if (!motionOn) return@LaunchedEffect
        launch { kick.snapTo(1f); kick.animateTo(0f, tween(420, easing = LinearOutSlowInEasing)) }
        if (!move.mute) { run.snapTo(0f); run.animateTo(1f, tween(620, easing = LinearEasing)) }
    }
    val there by animateFloatAsState(if (up) 1f else 0f, if (motionOn) tween(if (up) 140 else 320, easing = Motion.Glide) else snap(), label = "edgeLight")
    val seen = remember { androidx.compose.runtime.derivedStateOf { there > 0.004f } }
    if (!up && !seen.value) return

    val known = volume
    val level = asked ?: known?.level ?: 0
    val max = known?.max ?: 100
    val muted = known?.muted == true && asked == null
    val share by animateFloatAsState((level / max.toFloat()).coerceIn(0f, 1f), if (motionOn) spring(0.62f, 260f) else snap(), label = "edgeLevel")
    val drained by animateFloatAsState(if (muted) 1f else 0f, if (motionOn) tween(260) else snap(), label = "edgeMute")
    val glow by animateColorAsState(if (move.missed) Palette.Red else color, tween(if (motionOn) 180 else 0), label = "edgeColor")
    val way = if (move.steps < 0) -1 else 1
    // At the end of the range a press only bumps it.
    val atEnd = known != null && !move.mute && if (way > 0) level >= max else level <= 0

    BoxWithConstraints(Modifier.fillMaxSize().testTag("edge-light")) {
        val top = maxHeight * TUBE_TOP
        val tall = maxHeight * TUBE_HEIGHT
        Box(
            Modifier.fillMaxSize().drawBehind {
                light(
                    top.toPx(), tall.toPx(), there, if (known == null) null else share * (1f - drained), drained, glow,
                    run.value, kick.value, way, bump = if (atEnd) sin(kick.value * PI.toFloat()) * way else 0f, held,
                )
            },
        )
        // What it says rides the light.
        Box(
            Modifier.fillMaxSize().layout { m, c ->
                val p = m.measure(Constraints(maxWidth = c.maxWidth, maxHeight = c.maxHeight))
                layout(c.maxWidth, c.maxHeight) {
                    val t = top.toPx(); val h = tall.toPx()
                    val y = if (known == null) t + h / 2f else (t + h * (1f - share * (1f - drained))).coerceIn(t + 16.dp.toPx(), t + h - 16.dp.toPx())
                    p.place(c.maxWidth - p.width - 30.dp.roundToPx() + ((1f - there) * 22.dp.toPx()).roundToInt(), (y - p.height / 2f).roundToInt())
                }
            }.graphicsLayer {
                alpha = there
                if (known == null) { val s = 1f + 0.12f * kick.value; scaleX = s; scaleY = s; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f) }
            },
        ) {
            when {
                move.missed -> Said("Didn't work", null)
                muted -> Said("Muted", AppIcons.VolumeOff)
                known != null -> Box(Modifier.testTag("edge-level").clearAndSetSemantics { contentDescription = "Volume $level" }) {
                    // It rolls for a press; under your finger it changes too fast to.
                    if (asked != null) Big("$level") else RollingCount(level) { Big("$it") }
                }
                // The TV was told, but it doesn't say whether that muted or unmuted it.
                move.mute -> Said("Mute", AppIcons.VolumeOff)
                move.n != 0 -> Box(Modifier.testTag("edge-steps").clearAndSetSemantics { contentDescription = "Volume ${if (move.n > 0) "up" else "down"} ${abs(move.n)}" }) {
                    Big((if (move.n > 0) "+" else "−") + abs(move.n))
                }
            }
        }
        // Take hold of the light and drag: it moves by how far you go, so it never jumps.
        if (up && known != null) {
            val now by rememberUpdatedState(level)
            val most by rememberUpdatedState(max)
            val pour by rememberUpdatedState(onLevel)
            Box(
                Modifier.align(Alignment.TopEnd).offset(y = top).width(36.dp).height(tall).testTag("edge-grab").systemGestureExclusion().pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        val from = now
                        var last = from
                        held = true
                        Haptics.click()
                        try {
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                c.consume()
                                if (!c.pressed) break
                                val to = (from + (down.position.y - c.position.y) / size.height * most).roundToInt().coerceIn(0, most)
                                if (to != last) { last = to; asked = to; Haptics.volumeStep(to, most); pour(to) }
                            }
                        } finally {
                            held = false
                            val left = last
                            scope.launch { delay(1_500); if (asked == left && !held) asked = null }
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun Big(text: String) = Text(text, color = Color.White, fontSize = 42.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1.5).sp, maxLines = 1)

@Composable
private fun Said(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector?) =
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (icon != null) Icon(icon, null, tint = Color.White, modifier = Modifier.size(28.dp))
        Text(text, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }

/** The tube, its light and the glow it throws on the screen. [level] null: not known, so light runs along it instead. */
private fun DrawScope.light(
    top: Float, tall: Float, there: Float, level: Float?, drained: Float, color: Color, run: Float, kick: Float, way: Int, bump: Float, held: Boolean,
) {
    val x = size.width - 14.dp.toPx() + (1f - there) * 22.dp.toPx()
    val half = 4.dp.toPx()
    val foot = top + tall
    val shift = bump * 5.dp.toPx()
    val hot = lerp(color, Color.White, 0.35f)
    val tip = lerp(color, Color.White, 0.82f)
    val gone = 1f - (1f - run) * (1f - run)
    // Where the light is brightest: the top of the level, or the bead on its way.
    val head = if (level != null) foot - tall * level - shift else if (way > 0) lerp(foot, top, gone) else lerp(top, foot, gone)

    // Shade first, so white reads over any poster: along the edge, and a pool behind the number.
    pool(Offset(size.width, top + tall / 2f), 150.dp.toPx(), tall * 0.78f, Color(0xFF060609), 0.86f * there)
    val say = if (level != null) head.coerceIn(top + 16.dp.toPx(), foot - 16.dp.toPx()) else top + tall / 2f
    pool(Offset(size.width - 58.dp.toPx(), say), 96.dp.toPx(), 70.dp.toPx(), Color(0xFF060609), 0.88f * there)
    // The glow spilling in from the edge.
    val strength = (if (level != null) 0.46f else 0.12f + 0.6f * sin(PI.toFloat() * run)) + 0.22f * kick
    val reach = if (level != null) tall * level / 2f + 60.dp.toPx() else 90.dp.toPx()
    pool(Offset(size.width, if (level != null) (head + foot) / 2f else head), 96.dp.toPx(), reach, color, strength * there * (1f - 0.8f * drained))

    val tube = RoundRect(Rect(x - half, top, x + half, foot), CornerRadius(half))
    val glass = Path().apply { addRoundRect(tube) }
    drawPath(glass, Color.White.copy(alpha = 0.18f * there))
    if (level != null) {
        if (level > 0.003f) {
            // Soft around the light, without a blur.
            for (i in 10 downTo 1) { val o = i * 1.2f.dp.toPx(); drawRoundRect(color.copy(alpha = 0.045f * there), Offset(x - half - o, head - o), Size(2 * (half + o), foot - head + 2 * o), CornerRadius(half + o)) }
            drawRoundRect(
                Brush.verticalGradient(0f to tip.copy(alpha = there), 0.25f to hot.copy(alpha = there), 1f to color.copy(alpha = there), startY = head, endY = foot),
                Offset(x - half, head), Size(2 * half, foot - head), CornerRadius(half),
            )
            drawCircle(tip.copy(alpha = there), half + 3.dp.toPx() * kick + if (held) 3.dp.toPx() else 0f, Offset(x, (head + half).coerceAtMost(foot - half)))
        }
    } else if (run < 1f) {
        val tail = 120.dp.toPx() * sin(PI.toFloat() * run.coerceIn(0.04f, 0.96f)) * way
        clipPath(glass) {
            drawRect(
                Brush.verticalGradient(0f to tip.copy(alpha = there), 0.3f to hot.copy(alpha = there), 1f to Color.Transparent, startY = head, endY = head + tail),
                Offset(x - half, minOf(head, head + tail)), Size(2 * half, abs(tail)),
            )
        }
        drawCircle(tip.copy(alpha = there * (1f - run * run * run)), half + 2.dp.toPx(), Offset(x, head.coerceIn(top + half, foot - half)))
    }
}

/** A soft oval of [color], strongest in the middle. */
private fun DrawScope.pool(at: Offset, wide: Float, high: Float, color: Color, alpha: Float) {
    if (alpha <= 0f || wide <= 0f || high <= 0f) return
    val a = alpha.coerceAtMost(1f)
    scale(1f, high / wide, pivot = at) {
        drawCircle(Brush.radialGradient(0f to color.copy(alpha = a), 0.3f to color.copy(alpha = a * 0.78f), 0.6f to color.copy(alpha = a * 0.34f), 0.82f to color.copy(alpha = a * 0.09f), 1f to color.copy(alpha = 0f), center = at, radius = wide), wide, at)
    }
}
