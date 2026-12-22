package app.tvremote.ui

import kotlinx.coroutines.launch
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.core.animateFloat
import app.tvremote.devices.Presses
import androidx.compose.runtime.CompositionLocalProvider
import app.tvremote.devices.LinkStatus

/** Round remote key: sinks and lights up as you touch it (Backlit.kt), with an optional long press. */
@Composable
fun RemoteButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    shape: Shape = CircleShape,
    tint: Color = Palette.Text,
    background: Color? = null,
    iconSize: Dp = 24.dp,
    /** The light under it, when it has a color of its own; else the remote's (see Backlit.kt). */
    glow: Color? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    RemoteButtonContent(label, size, modifier, shape, background, onLongClick, icon = icon.name, glow = glow, onClick = onClick) {
        ActingIcon(icon, null, tint = tint, size = iconSize)
    }
}

/** The button shell used by [RemoteButton]; [content] is drawn in the middle. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RemoteButtonContent(
    label: String,
    size: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    background: Color? = null,
    onLongClick: (() -> Unit)? = null,
    /** The name of the icon it wears, if it's one of ours: the touchpad moves along with some. */
    icon: String? = null,
    glow: Color? = null,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val k = rememberKeyLight(icon, glow)
    Box(
        modifier
            .size(size)
            .pressesKey(k)
            .semantics { contentDescription = label }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { k.act(onClick) },
                onLongClick = onLongClick?.let { lc -> { Haptics.heavy(); if (k.held) k.again(); Presses.during(k::miss, lc) } },
            )
            .keyUnder(k),
    ) {
        Box(Modifier.fillMaxSize().keyCap(k).keyGround(shape, background).keyFace(k), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalKeyLight provides k) { content() }
        }
    }
}

/**
 * Swipe down to refresh, the one way to ask for fresh data anywhere in the app (no refresh
 * buttons, no hint text). No stock spinner: the content slides down with the finger and three
 * accent dots light up one by one in the gap; once all three are lit, letting go refreshes and
 * they ripple until the data is back. The dots stay at least a moment, so a quick answer still
 * reads as "checked" instead of a flicker.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PullRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val state = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    var held by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(held) { if (held) { kotlinx.coroutines.delay(700); held = false } }
    val spinning = refreshing || held
    val gap = 52.dp
    // When the refresh ends the list springs home with a small overshoot past the top, and the
    // dots pop away, instead of everything just sliding back.
    val settle = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    val popAway = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(1f) }
    var wasSpinning by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val motionOn = rememberMotionOn()
    androidx.compose.runtime.LaunchedEffect(spinning) {
        if (spinning) { wasSpinning = true; popAway.snapTo(1f); return@LaunchedEffect }
        if (!wasSpinning || !motionOn) return@LaunchedEffect
        wasSpinning = false
        kotlinx.coroutines.coroutineScope {
            launch { popAway.snapTo(0f); popAway.animateTo(1f, androidx.compose.animation.core.tween(320, easing = Motion.Glide)) }
            settle.animateTo(-7f, androidx.compose.animation.core.tween(170, delayMillis = 120, easing = Motion.Glide))
            settle.animateTo(0f, Motion.bouncy())
        }
    }
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = spinning,
        onRefresh = { held = true; Haptics.tick(); onRefresh() },
        modifier = modifier.clipToBounds(),
        state = state,
        indicator = { RefreshDots(state, spinning, gap, popAway.value, Modifier.align(Alignment.TopCenter)) },
    ) {
        // The content rides down with the pull (and sits lowered while refreshing), opening a
        // gap at the top for the dots instead of a disc floating over the posters.
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                translationY = state.distanceFraction.coerceIn(0f, 1.5f) * gap.toPx() + settle.value.dp.toPx()
            },
        ) { content() }
    }
}

/** The three dots in the pull gap: fill in as the pull reaches the threshold, then ripple. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun RefreshDots(
    state: androidx.compose.material3.pulltorefresh.PullToRefreshState,
    refreshing: Boolean,
    gap: Dp,
    popAway: Float,
    modifier: Modifier,
) {
    val wave = androidx.compose.animation.core.rememberInfiniteTransition(label = "refreshDots")
    val phase by wave.animateFloat(
        0f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing),
        ),
        label = "phase",
    )
    Row(
        modifier
            .height(gap)
            .graphicsLayer {
                val f = state.distanceFraction
                alpha = (f * 2.5f).coerceIn(0f, 1f)
                // Rides with the content so the dots stay centred in the gap.
                translationY = (f.coerceIn(0f, 1.5f) - 1f) * gap.toPx() * 0.5f
            },
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { i ->
            Box(
                Modifier
                    .size(9.dp)
                    .graphicsLayer {
                        val lit = if (refreshing) {
                            // A wave travelling left to right: each dot peaks a third of a beat later.
                            val t = ((phase - i / 3f) % 1f + 1f) % 1f
                            0.5f + 0.5f * kotlin.math.cos(t * 2f * kotlin.math.PI.toFloat())
                        } else {
                            (state.distanceFraction * 3f - i).coerceIn(0f, 1f)
                        }
                        // Just finished: each dot swells and fades out ([popAway] 0 to 1).
                        val gone = if (popAway < 1f) popAway else 0f
                        val s = (if (refreshing) 0.7f + 0.45f * lit else 0.6f + 0.4f * lit) * (1f + 0.7f * gone)
                        scaleX = s; scaleY = s
                        // While loading the dots also hop, so the wave reads as a ripple.
                        if (refreshing) translationY = -4.dp.toPx() * lit
                        alpha = (0.25f + 0.75f * lit) * (if (popAway < 1f) 1f - popAway else 1f)
                    }
                    .clip(CircleShape)
                    .background(Palette.Accent),
            )
        }
    }
}
