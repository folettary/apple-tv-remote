package app.tvremote.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * How pages load: one skeleton shaped like the page, held until the page has what it needs
 * (or [LocalRevealCapMs] passes), then one reveal that fades the sections in from the top.
 * Anything that arrives later fills the place its skeleton kept for it.
 */

/** How long a page may hold its skeleton for the rest before it shows what it has. */
val LocalRevealCapMs = staticCompositionLocalOf { 600L }

private const val SweepMs = 1300L
/** The gap between one section's fade and the next one's, top to bottom. */
private const val StaggerMs = 35L
private const val FadeMs = 220
/** Sections that become ready this soon after the page opens join its top-to-bottom wave. */
private const val WaveWindowMs = 250L

private val SkeletonBase = Color(0xFF1A1A1E)
private val SkeletonGlow = Color(0xFF26262C)

/** One clock for every skeleton on screen: all frames share a time, so they sweep as one. */
@Composable
private fun sweepPhase(): State<Float> = produceState(0f) {
    while (true) withInfiniteAnimationFrameMillis { value = (it % SweepMs) / SweepMs.toFloat() }
}

/**
 * Fills a spot with the loading shimmer. The sweep is laid across the whole screen, not each
 * piece, so a page of skeletons reads as one surface with one light passing over it.
 */
fun Modifier.skeleton(shape: Shape = Corners.Small): Modifier = composed {
    val phase = sweepPhase()
    val w = LocalConfiguration.current.screenWidthDp * LocalDensity.current.density
    val origin = remember { mutableStateOf(Offset.Zero) }
    this.onGloballyPositioned { origin.value = it.positionInWindow() }
        .clip(shape)
        .drawBehind {
            drawRect(SkeletonBase)
            val o = origin.value
            val band = w * 0.45f
            val cx = -band + phase.value * (w + 2 * band)
            drawRect(
                Brush.linearGradient(
                    listOf(SkeletonBase.copy(alpha = 0f), SkeletonGlow, SkeletonBase.copy(alpha = 0f)),
                    start = Offset(cx - band - o.x, -o.y),
                    end = Offset(cx + band - o.x, band * 0.7f - o.y),
                ),
            )
        }
}

/** A text style's line height in dp at the current text size (so a skeleton grows with large text). */
@Composable
fun lineHeightOf(style: TextStyle): Dp {
    val d = LocalDensity.current
    val lh: TextUnit = if (style.lineHeight.isSpecified) style.lineHeight else (if (style.fontSize.isSpecified) style.fontSize else 14.sp) * 1.4f
    return with(d) { lh.toDp() }
}

private val TextUnit.isSpecified get() = this != TextUnit.Unspecified

/**
 * Skeleton lines standing in for [lines] lines of [style] text, each as tall as a real line,
 * so the text lands where the skeleton was. The last of several is shorter, like a paragraph.
 */
@Composable
fun SkeletonLines(style: TextStyle, modifier: Modifier = Modifier, lines: Int = 1, width: Float = 1f, lastWidth: Float = 0.6f) {
    val lh = lineHeightOf(style)
    Column(modifier) {
        repeat(lines) { i ->
            Box(Modifier.fillMaxWidth(if (lines > 1 && i == lines - 1) lastWidth else width).height(lh), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.fillMaxWidth().height(lh * 0.55f).skeleton(RoundedCornerShape(50)))
            }
        }
    }
}

/** Whether a page shows its content yet, and whether it was ready the moment it opened. */
@Stable
class RevealState internal constructor(val instant: Boolean) {
    var open by mutableStateOf(instant)
        internal set
    /** Until then, sections that appear fade in one after another, top to bottom. */
    internal var waveUntil = 0L
    internal fun inWave() = android.os.SystemClock.uptimeMillis() < waveUntil
    internal fun startWave() { waveUntil = android.os.SystemClock.uptimeMillis() + WaveWindowMs }
}

/**
 * Holds a page's skeleton until [ready] (everything it needs, pictures included) or the cap,
 * then opens it. A page that already has what it needs ([instant], e.g. opened before and
 * cached) opens at once, with no skeleton and no fade. When [stage] changes on an open page
 * (a late answer came in), what appears with it fades in too, rather than popping.
 */
@Composable
fun rememberReveal(key: Any?, ready: Boolean, instant: Boolean = ready, stage: Any? = null): RevealState {
    val cap = LocalRevealCapMs.current
    val state = remember(key) { RevealState(instant) }
    val lastStage = remember(key) { arrayOf(stage) }
    if (lastStage[0] != stage) {
        lastStage[0] = stage
        if (state.open) state.startWave()
    }
    val now by rememberUpdatedState(ready)
    LaunchedEffect(key) {
        if (state.open) return@LaunchedEffect
        // The cap bounds real data loading, independently of how fast UI frames advance.
        withContext(Dispatchers.Default) {
            withTimeoutOrNull(cap) { snapshotFlow { now }.first { it } }
        }
        state.startWave()
        state.open = true
    }
    return state
}

/**
 * One section of a page: its [skeleton] until the page opens and the section is [ready], then
 * its [content], faded in at its turn ([order], top to bottom). A section that's ready when it's
 * first drawn on an open page (scrolled to, or the page was cached) just shows.
 */
@Composable
fun Revealed(
    reveal: RevealState,
    order: Int,
    ready: Boolean = true,
    modifier: Modifier = Modifier,
    skeleton: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val show = reveal.open && ready
    val a = remember { Animatable(if (show && !reveal.inWave()) 1f else 0f) }
    LaunchedEffect(show) {
        if (show && a.value < 1f) {
            if (reveal.inWave()) delay(order.coerceIn(0, 10) * StaggerMs)
            a.animateTo(1f, tween(FadeMs, easing = FastOutSlowInEasing))
        }
    }
    Box(modifier) {
        if (!show) skeleton()
        else Box(Modifier.graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 8.dp.toPx() }) { content() }
    }
}
