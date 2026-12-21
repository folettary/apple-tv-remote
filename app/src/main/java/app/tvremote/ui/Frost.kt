package app.tvremote.ui

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Frosted glass: a bar that shows what scrolls under it, blurred, instead of a hard edge. The
 * page marks itself with [frostSource] (its drawing is kept in a layer as it draws), and the bar
 * paints that layer behind itself, blurred and tinted, with [frosted].
 *
 * Real blur needs Android 12; older phones (and the JVM tests) get the same bar nearly solid, and
 * pages don't run under the tab bar there (see [Frost.on]).
 */
class Frost internal constructor(internal val content: GraphicsLayer?, internal val blurred: GraphicsLayer?) {
    /** True when blur works here: the page may run under the bar. */
    val on: Boolean get() = content != null

    /** Where the page's top-left corner is in the window, so a bar elsewhere lines the picture up. */
    internal var origin by mutableStateOf(Offset.Zero)
}

/** Whether this phone can blur what's behind a bar (Android 12+, not the JVM tests). */
internal val frostWorks: Boolean get() = Build.VERSION.SDK_INT >= 31 && Build.FINGERPRINT != "robolectric"

@Composable
fun rememberFrost(): Frost {
    if (!frostWorks) return remember { Frost(null, null) }
    val content = rememberGraphicsLayer()
    val blurred = rememberGraphicsLayer()
    return remember(content, blurred) { Frost(content, blurred) }
}

/** The page whose content shows, blurred, through [frosted] bars. */
fun Modifier.frostSource(frost: Frost): Modifier {
    val layer = frost.content ?: return this
    return this
        .onGloballyPositioned { frost.origin = it.positionInWindow() }
        .drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }
}

/**
 * Paints the [frost] page behind this bar: blurred by [blur], then washed with [tint] so text on
 * the bar stays readable over any poster. Without blur: [tint] nearly solid.
 */
@Composable
fun Modifier.frosted(frost: Frost, tint: Color = Palette.Background, blur: Dp = 24.dp): Modifier {
    val content = frost.content
    val blurred = frost.blurred
    if (content == null || blurred == null) return this.drawBehind { drawRect(tint.copy(alpha = 0.97f)) }
    var at by remember { mutableStateOf(Offset.Zero) }
    return this
        .onGloballyPositioned { at = it.positionInWindow() }
        .drawBehind {
            val r = blur.toPx()
            blurred.renderEffect = BlurEffect(r, r, TileMode.Clamp)
            blurred.record(size = content.size) { drawLayer(content) }
            val dx = frost.origin.x - at.x
            val dy = frost.origin.y - at.y
            clipRect { translate(dx, dy) { drawLayer(blurred) } }
            drawRect(tint.copy(alpha = 0.72f))
        }
}

/**
 * How much of the page's foot sits under the frosted tab bar: lists add it to their bottom
 * padding so their last row can still scroll clear of the bar. 0 where the page stops above it.
 */
val LocalUnderBar = staticCompositionLocalOf { 0.dp }
