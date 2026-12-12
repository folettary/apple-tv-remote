package app.tvremote.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tvremote.TvRemoteApp
import app.tvremote.devices.LinkStatus

/** Round remote button with haptic feedback, a press animation and optional long press. */
@Composable
fun RemoteButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    shape: Shape = CircleShape,
    tint: Color = Palette.Text,
    background: Color? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    RemoteButtonContent(label, size, modifier, shape, background, onLongClick, onClick) {
        Icon(icon, contentDescription = null, tint = tint)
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
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val haptics = TvRemoteApp.instance.prefs.haptics
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, spring(stiffness = Spring.StiffnessMediumLow), label = "press")
    Box(
        modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .then(
                if (background != null) Modifier.background(background)
                else Modifier.background(Brush.verticalGradient(listOf(Color(0xFF2A2A30), Color(0xFF202025))))
                    .border(1.dp, Color.White.copy(alpha = 0.06f), shape),
            )
            .semantics { contentDescription = label }
            .combinedClickable(
                interactionSource = interaction,
                indication = ripple(),
                onClick = {
                    if (haptics) Haptics.click()
                    onClick()
                },
                onLongClick = onLongClick?.let { lc ->
                    {
                        if (haptics) Haptics.heavy()
                        lc()
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
fun StatusDot(label: String, status: LinkStatus) {
    val color = when (status) {
        LinkStatus.CONNECTED -> Color(0xFF4CD964)
        LinkStatus.CONNECTING -> Color(0xFFFFCC00)
        LinkStatus.OFFLINE -> Color(0xFFFF6B6B)
        LinkStatus.NOT_SET_UP -> Color(0xFF6B7280)
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

/**
 * Swipe down to refresh, the one way to ask for fresh data anywhere in the app (no refresh
 * buttons, no hint text). The spinner stays at least a moment, so a quick answer still reads as
 * "checked" instead of a flicker.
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
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = spinning,
        onRefresh = { held = true; Haptics.tick(); onRefresh() },
        modifier = modifier,
        state = state,
        indicator = {
            androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator(
                state = state, isRefreshing = spinning, modifier = Modifier.align(Alignment.TopCenter),
                containerColor = Palette.SurfaceHigh, color = Palette.Accent,
            )
        },
        content = content,
    )
}
