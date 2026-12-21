package app.tvremote.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How far a held poster leans, in degrees, at its very edge. */
private const val MAX_TILT = 9f

/**
 * Press and hold a poster and it leans toward your finger in 3D, a soft sheen sits where you
 * touch, and a shadow lifts it off the page, the way Apple TV posters move under focus. Let go
 * and it springs flat. Only watches the touch (never takes it), so a tap still opens the poster
 * and a drag still scrolls; a scroll that starts lays it flat again. Still with Remove animations on.
 */
fun Modifier.pressTilt(shape: Shape): Modifier = composed {
    if (!rememberMotionOn()) return@composed this
    val tiltX = remember { Animatable(0f) }
    val tiltY = remember { Animatable(0f) }
    val lift = remember { Animatable(0f) }
    val spot = remember { androidx.compose.runtime.mutableStateOf(Offset.Unspecified) }
    val scope = rememberCoroutineScope()
    val settle = spring<Float>(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)
    fun aim(p: Offset, w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        val nx = ((p.x / w) * 2f - 1f).coerceIn(-1f, 1f)
        val ny = ((p.y / h) * 2f - 1f).coerceIn(-1f, 1f)
        spot.value = p
        scope.launch { tiltY.animateTo(nx * MAX_TILT, tween(220)) }
        scope.launch { tiltX.animateTo(-ny * MAX_TILT, tween(220)) }
    }
    fun release() {
        scope.launch { tiltX.animateTo(0f, settle) }
        scope.launch { tiltY.animateTo(0f, settle) }
        scope.launch { lift.animateTo(0f, tween(260)) }
    }
    this
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                var at = down.position
                var holding = false
                // Only a real hold tilts; a quick tap or a flick never does.
                val hold: Job = scope.launch {
                    delay(220)
                    holding = true
                    Haptics.tick()
                    launch { lift.animateTo(1f, tween(220)) }
                    aim(at, w, h)
                }
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    // The list took the drag (a scroll): lay it flat and let go.
                    val moved = change.position - down.position
                    if (change.isConsumed && moved.getDistance() > viewConfiguration.touchSlop) break
                    at = change.position
                    if (holding) aim(at, w, h)
                }
                hold.cancel()
                if (holding || lift.value > 0f) release()
            }
        }
        .graphicsLayer {
            rotationX = tiltX.value
            rotationY = tiltY.value
            cameraDistance = 14f * density
            val l = lift.value
            scaleX = 1f + 0.03f * l
            scaleY = 1f + 0.03f * l
            shadowElevation = 14.dp.toPx() * l
            this.shape = shape
            clip = true
        }
        .drawWithContent {
            drawContent()
            val l = lift.value
            val p = spot.value
            if (l > 0f && p != Offset.Unspecified) {
                val r = size.maxDimension * 0.75f
                drawCircle(
                    Brush.radialGradient(listOf(Color.White.copy(alpha = 0.28f * l), Color.White.copy(alpha = 0.08f * l), Color.Transparent), center = p, radius = r),
                    radius = r, center = p,
                )
            }
        }
}
