package app.tvremote.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The light under your finger on the swipe pad: a soft glow with no edge of its own, as if the pad
 * were glass lit from below. It leans back along a swipe, the pad's rim catches it when you come
 * near, a tap makes it swell once, and it's gone a moment after you let go.
 *
 * It's one light, never a list of past touches: the dots it replaced could be left behind for good
 * when a touch landed just as they were being cleared (TouchLightTest).
 */
internal class TouchLight(private val scope: CoroutineScope, private val motionOn: Boolean) {
    var at by mutableStateOf(Offset.Zero)
        private set

    /** How bright: 0 dark, 1 while the finger is down. */
    val level = Animatable(0f)
    /** Runs after the finger and catches up when it rests: what's between them is the lean. */
    val tail = Animatable(Offset.Zero, Offset.VectorConverter)
    /** A tap's swell, 0 to 1 (1 at rest). */
    val swell = Animatable(1f)
    var swellAt by mutableStateOf(Offset.Zero)
        private set

    private var down = false
    private var shining: Job? = null

    fun touch(p: Offset) {
        at = p
        if (!down) {
            down = true
            scope.launch { tail.snapTo(p) }
            shining?.cancel()
            shining = scope.launch { level.animateTo(1f, tween(70)) }
        } else scope.launch { if (motionOn) tail.animateTo(p, spring(1f, 260f)) else tail.snapTo(p) }
    }

    /** Fades out, but the quickest tap lights up fully first. */
    fun lift() {
        if (!down) return
        down = false
        shining?.cancel()
        shining = scope.launch {
            if (level.value < 1f) level.animateTo(1f, tween(60))
            level.animateTo(0f, tween(300, easing = LinearOutSlowInEasing))
        }
    }

    fun tap(p: Offset) {
        if (!motionOn) return
        swellAt = p
        scope.launch { swell.snapTo(0f); swell.animateTo(1f, tween(420, easing = LinearOutSlowInEasing)) }
    }
}

@Composable
internal fun rememberTouchLight(motionOn: Boolean): TouchLight {
    val scope = rememberCoroutineScope()
    return remember { TouchLight(scope, motionOn) }
}

/** [t] over everything on the pad, in [color]; [corner] is the pad's own, [strength] dims all but a tap's swell. */
internal fun DrawScope.touchLight(t: TouchLight, color: Color, corner: Dp, strength: Float = 1f) {
    val l = t.level.value * strength
    if (l > 0.004f) {
        // The rim nearest the finger lights up.
        val rim = 1.5.dp.toPx()
        drawRoundRect(
            Brush.radialGradient(
                0f to lerp(color, Color.White, 0.35f).copy(alpha = 0.95f * l), 0.4f to color.copy(alpha = 0.45f * l), 1f to color.copy(alpha = 0f),
                center = t.at, radius = 150.dp.toPx(),
            ),
            Offset(rim / 2f, rim / 2f), Size(size.width - rim, size.height - rim), CornerRadius(corner.toPx() - rim / 2f), style = Stroke(rim),
        )
        val back = t.tail.value - t.at
        val lean = min(back.getDistance(), 110.dp.toPx())
        val angle = if (lean < 1f) 0f else atan2(back.y, back.x) * 180f / PI.toFloat()
        glow(t.at, angle, lean, 104.dp.toPx(), color, 0.36f * l)
        glow(t.at, angle, lean * 0.55f, 46.dp.toPx(), lerp(color, Color.White, 0.45f), 0.34f * l)
    }
    val s = t.swell.value
    if (s < 1f) glow(t.swellAt, 0f, 0f, 70.dp.toPx() + 95.dp.toPx() * s, color, 0.34f * (1f - s))
}

/** Light that melts into nothing at [r], drawn out by [lean] behind [at]. */
internal fun DrawScope.glow(at: Offset, angle: Float, lean: Float, r: Float, color: Color, alpha: Float) = withTransform({
    rotate(angle, at)
    translate(lean / 2f, 0f)
    scale(1f + lean / (2f * r), 1f - 0.22f * (lean / (lean + r)), at)
}) {
    drawCircle(
        Brush.radialGradient(
            0f to color.copy(alpha = alpha), 0.2f to color.copy(alpha = alpha * 0.84f), 0.4f to color.copy(alpha = alpha * 0.5f),
            0.6f to color.copy(alpha = alpha * 0.2f), 0.8f to color.copy(alpha = alpha * 0.05f), 1f to color.copy(alpha = 0f),
            center = at, radius = r,
        ),
        r, at, blendMode = BlendMode.Screen,
    )
}
