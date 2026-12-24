package app.tvremote.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/*
 * Everything that starts something playing is a lamp: a play mark lit in the color of the poster it
 * belongs to ([rememberPosterLight], the same light as its progress line and ring). On a wide button
 * its light falls across the dark; pressed, it floods it. Rent and buy stay gray, and Play and Pause
 * for what's already on are the remote's own.
 */

/** The light of the title whose page this is, for the Play buttons on it. */
internal val LocalPlayLight = compositionLocalOf { Moonlight }

private val Ink = Color(0xFF0B0A0C)
private val Unlit = Color(0xFF17171B)

/** The light a press lets out: over the button, held, then gone. */
internal class Flood(private val scope: CoroutineScope, private val motionOn: Boolean) {
    private val at = Animatable(1f)
    /** How far it has spread, 0 to 1. */
    val spread get() = (at.value / 0.45f).coerceAtMost(1f)
    /** How strong it still is. */
    val strength get() = if (at.value >= 1f) 0f else ((1f - at.value) / 0.4f).coerceAtMost(1f)

    fun go() { if (motionOn) scope.launch { at.snapTo(0f); at.animateTo(1f, tween(850, easing = Motion.Glide)) } }
}

@Composable
internal fun rememberFlood(): Flood {
    val scope = rememberCoroutineScope()
    val motionOn = rememberMotionOn()
    return remember(scope, motionOn) { Flood(scope, motionOn) }
}

/** A word on a lamp button: light on the dark, dark once the flood is over it. */
@Composable
internal fun lampInk(flood: Flood): Color = lerp(Palette.Text, Ink, flood.strength * ((flood.spread - 0.4f) / 0.4f).coerceIn(0f, 1f))

/** The dark face of a lamp button. Its light is drawn by the [LampMark] on it, and stops at its edge. */
internal fun Modifier.lampFace(shape: Shape): Modifier = clip(shape).background(Unlit).border(1.dp, Color.White.copy(alpha = 0.11f), shape)

/**
 * The lit play mark. [reach] is how far its light falls on the button it sits on, whose shape clips
 * it. It goes under the button's words, so it can stand after them.
 */
@Composable
internal fun LampMark(light: Color, size: Dp, reach: Dp, flood: Flood? = null, icon: ImageVector = AppIcons.PlayArrow, modifier: Modifier = Modifier) {
    Box(
        modifier.zIndex(-1f).size(size).drawBehind {
            val far = reach.toPx()
            val r = this.size.minDimension / 2f
            val lit = litLine(light)
            if (far > 0f) drawCircle(
                Brush.radialGradient(
                    0f to lerp(Unlit, light, 0.62f), 0.32f to lerp(Unlit, light, 0.30f), 0.62f to lerp(Unlit, light, 0.09f), 1f to Unlit.copy(alpha = 0f), radius = far,
                ), far,
            )
            if (flood != null && flood.strength > 0f) drawCircle(lit, r + (maxOf(far, r) * 1.1f - r) * flood.spread, alpha = flood.strength)
            // Fades out all the way, so no edge shows.
            val halo = r + 9.dp.toPx()
            drawCircle(Brush.radialGradient(r / halo * 0.9f to lit.copy(alpha = 0.5f), 1f to lit.copy(alpha = 0f), radius = halo), halo)
            drawCircle(Brush.radialGradient(0f to lerp(light, Color.White, 0.65f), 0.58f to lit, 1f to light, center = Offset(center.x, center.y - r * 0.24f), radius = r * 1.24f), r)
        },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(size * 0.54f), tint = Ink) }
}

/** A lamp on its own: Play in a search result, on an episode's picture, on a mix. */
@Composable
internal fun PlayLamp(light: Color, size: Dp, label: String, modifier: Modifier = Modifier, icon: ImageVector = AppIcons.PlayArrow, onClick: () -> Unit) {
    val p = rememberPress()
    Box(
        modifier.press(p).size(size).semantics { contentDescription = label; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        LampMark(light, size, 0.dp, icon = icon)
        Box(Modifier.size(size).clip(CircleShape).pressClick(p, onClick = onClick))
    }
}

/** [AppButton]'s sizes and shapes, for one that starts something playing. */
@Composable
internal fun PlayButton(
    label: String,
    modifier: Modifier = Modifier,
    light: Color = LocalPlayLight.current,
    small: Boolean = false,
    pill: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector = AppIcons.PlayArrow,
    onClick: () -> Unit,
) {
    val p = rememberPress()
    val flood = rememberFlood()
    val shape = if (pill) Corners.Pill else if (small) Corners.Control else Corners.Card
    Row(
        modifier.press(p).alpha(if (enabled) 1f else 0.4f).heightIn(min = if (small) 38.dp else 50.dp).lampFace(shape)
            .pressClick(p, enabled) { flood.go(); onClick() }
            .padding(start = if (small) 6.dp else 8.dp, end = if (small) 12.dp else 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        LampMark(light, if (small) 26.dp else 32.dp, if (small) 170.dp else 230.dp, flood, icon)
        Spacer(Modifier.width(if (small) 8.dp else 10.dp))
        Text(
            label, Modifier.weight(1f, fill = false), color = lampInk(flood), textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold,
            style = if (small) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall,
        )
    }
}
