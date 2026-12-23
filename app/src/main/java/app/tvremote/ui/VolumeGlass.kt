package app.tvremote.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.tvremote.devices.Presses
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** How tall the glass stands once you've got hold of it; its whole height is 0 to the top. */
private val GlassHeight = 320.dp

/** The level a finger that has moved [up] dp from where it took hold is asking for. */
internal fun glassLevel(from: Int, up: Float, max: Int = 100): Int = (from + up / GlassHeight.value * max).roundToInt().coerceIn(0, max)

/**
 * The volume button where the exact level is known (a Sonos, or a TV that says): tap + or − as ever, or hold it and it
 * stretches into a tall glass, filled to the level. Drag to pour; let go and it's the button again.
 * It moves by how far you drag, so taking hold never makes the sound jump.
 */
@Composable
internal fun VolumeGlass(known: Int, width: Dp, height: Dp, onStep: (Int) -> Unit, max: Int = 100, muted: Boolean = false, onLevel: (Int) -> Unit) {
    // While you hold it, it shows what you asked for: a Sonos still on its way there would answer
    // with where it has got to, and the glass would jump under your finger.
    var asked by remember { mutableStateOf<Int?>(null) }
    val level = asked ?: known
    val now by rememberUpdatedState(level)
    val most by rememberUpdatedState(max)
    val step by rememberUpdatedState(onStep)
    val pour by rememberUpdatedState(onLevel)
    val scope = rememberCoroutineScope()
    val motionOn = rememberMotionOn()
    val grown = remember { Animatable(0f) }
    val k = rememberKeyLight()
    // Liquid: it runs a little past the level and rocks back.
    val full by animateFloatAsState(level / max.toFloat(), spring(dampingRatio = 0.5f, stiffness = 240f), label = "glass")
    fun stand(up: Boolean) {
        scope.launch {
            if (!up) delay(260)
            val to = if (up) 1f else 0f
            if (motionOn) grown.animateTo(to, spring(dampingRatio = if (up) 0.66f else 0.9f, stiffness = 340f)) else grown.snapTo(to)
        }
    }
    Box(
        Modifier.size(width, height).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val dir = if (down.position.y < size.height / 2f) 1 else -1
                k.press(Offset((down.position.x / size.width * 2f - 1f).coerceIn(-1f, 1f), 0f), dir)
                Haptics.volumeStep((now + dir).coerceIn(0, most), most)
                asked = null
                Presses.during(k::miss) { step(dir) }
                var y = down.position.y
                // Let go: that was a tap. Held, or already sliding: take hold of it.
                var up = false
                withTimeoutOrNull(380) {
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        if (c == null || !c.pressed) { c?.consume(); up = true; break }
                        c.consume()
                        y = c.position.y
                        if (abs(y - down.position.y) > 14.dp.toPx()) break
                    }
                }
                k.release()
                if (up) return@awaitEachGesture
                val from = now
                val y0 = y
                var last = from
                Haptics.heavy()
                stand(true)
                while (true) {
                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    c.consume()
                    if (!c.pressed) break
                    val to = glassLevel(from, (y0 - c.position.y) / density, most)
                    if (to != last) { last = to; asked = to; Haptics.volumeStep(to, most); pour(to) }
                }
                stand(false)
                val left = last
                scope.launch { delay(1_500); if (asked == left) asked = null }
            }
        }.keyUnder(k),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalKeyLight provides k) {
        Box(
            Modifier.keyCap(k).testTag("volume-glass").layout { m, _ ->
                val g = grown.value
                val w = (width.toPx() * (1f + 0.16f * g)).roundToInt()
                val h = lerp(height.toPx(), maxOf(GlassHeight, height).toPx(), g).roundToInt()
                val p = m.measure(Constraints.fixed(w, h))
                // Takes the button's room whatever its size, and stands up from its foot.
                layout(width.roundToPx(), height.roundToPx()) { p.place((width.roundToPx() - w) / 2, height.roundToPx() - h) }
            }.graphicsLayer { shadowElevation = 24.dp.toPx() * grown.value.coerceIn(0f, 1f); shape = Corners.Pill; clip = false }
                .drawBehind {
                    val g = grown.value.coerceIn(0f, 1f)
                    val body = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.width / 2))) }
                    drawPath(body, Brush.verticalGradient(listOf(lerp(Color(0xFF2A2A30), Color(0xFF26262E), g), lerp(Color(0xFF202025), Color(0xFF17171C), g))))
                    clipPath(body) {
                        if (g > 0.01f) {
                            val top = size.height * (1f - full.coerceIn(0f, 1f))
                            // The surface leans while the level is on the move.
                            val lean = ((level / max.toFloat() - full) * size.height * 0.9f).coerceIn(-16.dp.toPx(), 16.dp.toPx())
                            val pool = Path().apply {
                                moveTo(0f, top + lean * 0.5f)
                                cubicTo(size.width * 0.35f, top - lean, size.width * 0.65f, top + lean, size.width, top - lean * 0.5f)
                                lineTo(size.width, size.height); lineTo(0f, size.height); close()
                            }
                            drawPath(pool, Brush.verticalGradient(listOf(Color(0xFF52ABFF).copy(alpha = g), Palette.Accent.copy(alpha = g), Color(0xFF0554B0).copy(alpha = g)), top, size.height))
                            drawPath(pool, Color.White.copy(alpha = 0.35f * g), style = Stroke(1.5.dp.toPx()))
                            // Glass: a lit edge down one side.
                            drawRoundRect(Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.22f * g), Color.Transparent), 7.dp.toPx(), 18.dp.toPx()), Offset(8.dp.toPx(), 30.dp.toPx()), Size(9.dp.toPx(), size.height - 60.dp.toPx()), CornerRadius(5.dp.toPx()))
                        }
                    }
                    drawPath(body, Color.White.copy(alpha = 0.06f + 0.16f * g), style = Stroke(1.dp.toPx()))
                }.keyFace(k),
        ) {
            val away = Modifier.graphicsLayer { alpha = (1f - grown.value * 1.6f).coerceIn(0f, 1f) }
            ActingIcon(AppIcons.Add, "Volume up", moves = k.end < 0, modifier = Modifier.align(Alignment.TopCenter).then(away).padding(top = height * 0.15f))
            ActingIcon(AppIcons.Remove, "Volume down", moves = k.end > 0, modifier = Modifier.align(Alignment.BottomCenter).then(away).padding(bottom = height * 0.15f))
            // The number stays in the middle, and grows with the glass.
            Box(Modifier.align(Alignment.Center).graphicsLayer { val s = 1f + 1.5f * grown.value; scaleX = s; scaleY = s }) {
                val number: @Composable (Int) -> Unit = { Text("$it", color = lerp(Palette.TextDim, Color.White, grown.value.coerceIn(0f, 1f)), fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }
                // It rolls for a tap; under your finger it changes too fast to.
                if (grown.value > 0.02f) number(level) else if (muted) RockerLabel("MUTE") else RollingCount(level) { number(it) }
            }
        }
        }
    }
}
