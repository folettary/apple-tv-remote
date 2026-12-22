package app.tvremote.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The longest any icon takes to act out its key, in ms. */
internal const val ACT_MS = 720f

/** One stroke of an icon mid-act, on the icons' 24 grid. [draw] is how much of its length shows. */
internal data class Pose(
    val dx: Float = 0f, val dy: Float = 0f, val turn: Float = 0f, val scale: Float = 1f, val alpha: Float = 1f,
    val draw: Float = 1f, val fill: Float = 0f, val fillColor: Color = Color.White,
)

private val Rest = Pose()
private val Out = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
/** Runs a little past its end and settles. */
private val Over = CubicBezierEasing(0.3f, 1.6f, 0.5f, 1f)

private fun part(t: Float, start: Float, ms: Float) = ((t - start) / ms).coerceIn(0f, 1f)

/** Quickly there, then easing back. */
private fun bump(t: Float, start: Float, ms: Float): Float {
    val p = part(t, start, ms)
    return if (p < 0.35f) Out.transform(p / 0.35f) else 1f - Over.transform((p - 0.35f) / 0.65f)
}

/** How stroke [i] of [n] of the icon called [name] sits [t] ms into its act. */
internal fun pose(name: String, i: Int, n: Int, t: Float): Pose {
    if (t >= ACT_MS) return Rest
    fun run(way: Float, turn: Int) = bump(t, turn * 80f, 380f).let { Pose(dx = way * 4.5f * it, alpha = (1f - 0.7f * it).coerceIn(0f, 1f)) }
    return when (name) {
        // Slides out where it points and comes back in from the other side.
        "ArrowBackIos" -> part(t, 0f, 480f).let { p ->
            if (p < 0.4f) Pose(dx = -8f * (p / 0.4f), alpha = 1f - p / 0.4f) else ((p - 0.4f) / 0.6f).let { Pose(dx = 8f * (1f - Out.transform(it)), alpha = it) }
        }
        // The screen flashes on; the lights go on behind the door.
        "Tv" -> if (i == 1) Pose(fill = 0.85f * bump(t, 0f, 620f).coerceIn(0f, 1f)) else Rest
        "Home" -> if (i == 0) Pose(fill = bump(t, 0f, 700f).coerceIn(0f, 1f), fillColor = Color(0xFFFFD98A)) else Rest
        "PowerSettingsNew" -> if (i == 0) Pose(dy = 3f * bump(t, 0f, 420f)) else Pose(draw = Out.transform(part(t, 0f, 620f)))
        "Apps" -> Pose(scale = 1f - 0.5f * bump(t, i * 60f, 380f))
        "Asterisk" -> Pose(turn = 120f * Over.transform(part(t, 0f, 620f)))
        "Settings" -> Pose(turn = 120f * Over.transform(part(t, 0f, 640f)))
        "Replay" -> Pose(turn = -360f * Out.transform(part(t, 0f, ACT_MS)))
        "Replay10" -> if (i < 2) Pose(turn = -360f * Out.transform(part(t, 0f, ACT_MS))) else Rest
        "Forward10" -> if (i < 2) Pose(turn = 360f * Out.transform(part(t, 0f, ACT_MS))) else Rest
        // Its keys go down one after another; the board (last) stays.
        "Keyboard" -> if (i == n - 1) Rest else bump(t, i * 45f, 260f).let { Pose(dy = 1.4f * it, alpha = (1f - 0.9f * it).coerceIn(0f, 1f)) }
        "Menu" -> Pose(dx = 4f * bump(t, intArrayOf(65, 130, 0)[i.coerceAtMost(2)].toFloat(), 400f))
        "FastRewind" -> run(-1f, 1 - i)
        "FastForward" -> run(1f, 1 - i)
        // The cross is struck through again.
        "VolumeOff" -> if (i == 0) Rest else Pose(draw = Out.transform(part(t, (i - 1) * 110f, 240f)))
        "KeyboardArrowLeft" -> Pose(dx = -4f * bump(t, 0f, 340f))
        "KeyboardArrowRight" -> Pose(dx = 4f * bump(t, 0f, 340f))
        "KeyboardArrowUp" -> Pose(dy = -4f * bump(t, 0f, 340f))
        "KeyboardArrowDown" -> Pose(dy = 4f * bump(t, 0f, 340f))
        "Add" -> bump(t, 0f, 340f).let { Pose(dy = -2.5f * it, scale = 1f + 0.22f * it) }
        "Remove" -> bump(t, 0f, 340f).let { Pose(dy = 2.5f * it, scale = 1f + 0.22f * it) }
        else -> Pose(scale = 1f - 0.16f * bump(t, 0f, 340f))
    }
}

/** Icons whose strokes each shrink around themselves instead of the icon's middle. */
private val OwnMiddle = setOf("Apps")

private class Part(val path: Path, val filled: Boolean, val width: Float) {
    val middle = path.getBounds().center
    val measure by lazy { PathMeasure().also { it.setPath(path, false) } }
    val piece = Path()
}

/**
 * One of [AppIcons] on a remote key: takes on a little of the key's light while it's pressed, and
 * acts out what the key does (see [pose]). Outside a key it's just the icon. [moves] false keeps it
 * still, for the end of a rocker you aren't pressing.
 */
@Composable
internal fun ActingIcon(icon: ImageVector, label: String?, modifier: Modifier = Modifier, tint: Color = Palette.Text, size: Dp = 24.dp, moves: Boolean = true) {
    val k = LocalKeyLight.current
    val parts = remember(icon) {
        icon.root.filterIsInstance<VectorPath>().map { Part(it.pathData.toPath(), it.fill != null, it.strokeLineWidth) }
    }
    Canvas(modifier.size(size).then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)) {
        val t = if (k == null || !moves) ACT_MS else k.act.value
        val l = if (k == null || !moves) 0f else k.light.value
        val color = if (l > 0f) lerp(tint, lerp(k!!.color, Color.White, 0.45f), l) else tint
        scale(this.size.minDimension / 24f, Offset.Zero) {
            parts.forEachIndexed { i, p ->
                val pose = pose(icon.name, i, parts.size, t)
                val pivot = if (icon.name in OwnMiddle) p.middle else Offset(12f, 12f)
                withTransform({
                    translate(pose.dx, pose.dy)
                    if (pose.turn != 0f) rotate(pose.turn, pivot)
                    if (pose.scale != 1f) scale(pose.scale, pose.scale, pivot)
                }) {
                    if (pose.fill > 0f) drawPath(p.path, pose.fillColor.copy(alpha = pose.fill), style = Fill)
                    if (p.filled) drawPath(p.path, color, pose.alpha, Fill)
                    val shape = if (pose.draw >= 1f) p.path else p.piece.also { it.reset(); p.measure.getSegment(0f, p.measure.length * pose.draw, it, true) }
                    if (pose.draw > 0f) drawPath(shape, color, pose.alpha, Stroke(p.width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
}
