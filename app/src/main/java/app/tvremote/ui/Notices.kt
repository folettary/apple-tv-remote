package app.tvremote.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One message on screen: what it says, how many times in a row it came, and its button if any. */
private class Notice(
    val text: String,
    val count: Int,
    val error: Boolean,
    val actionLabel: String? = null,
    val action: (() -> Unit)? = null,
    val id: Long = System.nanoTime(),
)

/**
 * The app's messages: one dark pill near the top, never a queue. A new message replaces the one
 * showing; the same message again adds a count ("×3") instead of waiting its turn, so taps on a
 * device that can't be reached don't leave half a minute of old errors behind. Errors carry a red
 * dot. A message with a button (Undo) stays a little longer. Tap the pill to put it away.
 */
@Composable
fun NoticeHost(hub: DeviceHub, modifier: Modifier = Modifier) {
    var current by remember { mutableStateOf<Notice?>(null) }
    // What the pill shows while it slides away (current is already null by then).
    var last by remember { mutableStateOf<Notice?>(null) }
    LaunchedEffect(Unit) {
        launch {
            hub.messages.collect { msg ->
                val c = current
                current = if (c != null && c.text == msg && c.action == null) Notice(msg, c.count + 1, c.error)
                else Notice(msg, 1, hub.isError(msg))
            }
        }
        launch {
            hub.offers.collect { o -> current = Notice(o.text, 1, false, o.actionLabel, o.action) }
        }
    }
    val n = current
    if (n != null) last = n
    LaunchedEffect(n?.id) {
        if (n == null) return@LaunchedEffect
        // A new error is felt as well as seen: two short taps (not again for each repeat).
        if (n.error && n.count == 1) Haptics.fail()
        delay(if (n.action != null) ActionMs else 3500L)
        if (current?.id == n.id) current = null
    }
    AnimatedVisibility(
        visible = n != null,
        modifier = modifier,
        // Drops in and settles with a small bounce; leaves the way it came.
        enter = fadeIn(tween(140)) + slideInVertically(Motion.bouncy()) { -it } + scaleIn(Motion.bouncy(), initialScale = 0.86f),
        exit = fadeOut(tween(180)) + slideOutVertically(tween(240, easing = Motion.Glide)) { -it } + scaleOut(tween(240, easing = Motion.Glide), targetScale = 0.9f),
    ) {
        val shown = n ?: last ?: return@AnimatedVisibility
        val shape = Corners.Large
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 520.dp)
                .clip(shape).background(Palette.SurfaceHighest).border(1.dp, Palette.Outline, shape)
                .clickable(remember { MutableInteractionSource() }, indication = null) { current = null }
                .padding(start = 16.dp, end = if (shown.actionLabel != null) 6.dp else 16.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A new message rolls up into the same pill as the old one leaves.
            androidx.compose.animation.AnimatedContent(
                shown.text to shown.error, Modifier.weight(1f, fill = false),
                transitionSpec = {
                    (slideInVertically(tween(300, easing = Motion.Glide)) { it / 2 } + fadeIn(tween(200, delayMillis = 50))) togetherWith
                        (slideOutVertically(tween(200)) { -it / 2 } + fadeOut(tween(120)))
                },
                label = "notice",
            ) { (text, error) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (error) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Palette.Red))
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(text, color = Palette.Text, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (shown.count > 1) {
                Spacer(Modifier.width(8.dp))
                RollingCount(shown.count) { Text("×$it", color = Palette.TextDim, style = MaterialTheme.typography.labelMedium) }
            }
            val label = shown.actionLabel
            val action = shown.action
            if (label != null && action != null) {
                Spacer(Modifier.width(6.dp))
                Text(
                    label, color = Palette.Accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(Corners.Card)
                        .clickable { Haptics.click(); current = null; action() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
                TimeRing(shown.id, ActionMs)
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}

/** How long a message with a button (Undo) stays. */
private const val ActionMs = 6000L

/**
 * How long Undo is still there: a small ring that empties. It's drawn from the clock, so it can't
 * drift from the message's own time. Not shown with Remove animations on (it wouldn't move).
 */
@Composable
private fun TimeRing(id: Long, totalMs: Long) {
    if (!rememberMotionOn()) return
    val left by androidx.compose.runtime.produceState(1f, id) {
        var from = -1L
        while (value > 0f) androidx.compose.animation.core.withInfiniteAnimationFrameMillis { t ->
            if (from < 0) from = t
            value = (1f - (t - from) / totalMs.toFloat()).coerceIn(0f, 1f)
        }
    }
    androidx.compose.foundation.Canvas(Modifier.size(16.dp)) {
        val w = 2.dp.toPx()
        val box = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
        val at = androidx.compose.ui.geometry.Offset(w / 2f, w / 2f)
        val line = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawArc(Palette.Text.copy(alpha = 0.14f), 0f, 360f, false, at, box, style = line)
        drawArc(Palette.Accent, -90f, 360f * left, false, at, box, style = line)
    }
}

/** The My List tab's index (where added posters fly to). */
internal const val MY_LIST_TAB = 4

/** One tab of [TabBar]. */
class TabItem(val label: String, val icon: ImageVector, val index: Int)

/**
 * The bottom tabs, in the app's own style: a hairline on top, the app's line icons, the selected
 * tab lit in the accent color with a soft pill behind its icon, and shorter than Android's stock bar.
 */
@Composable
fun TabBar(items: List<TabItem>, selected: Int, frost: Frost? = null, onSelect: (Int) -> Unit) {
    // Where each tab's icon sits in the row, so one pill can glide between them.
    val spots = remember { androidx.compose.runtime.mutableStateMapOf<Int, androidx.compose.ui.geometry.Rect>() }
    val density = androidx.compose.ui.platform.LocalDensity.current
    var rowAt by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val spot = spots[selected]?.translate(-rowAt.x, -rowAt.y)
    // Frosted glass over the page scrolling under it (solid where blur isn't available).
    val ground = if (frost != null) Modifier.frosted(frost) else Modifier.background(Palette.Background)
    Column(Modifier.fillMaxWidth().then(ground).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(if (frost?.on == true) Color.White.copy(alpha = 0.07f) else Palette.Outline))
        Box(Modifier.fillMaxWidth().height(58.dp).onGloballyPositioned { rowAt = it.positionInRoot() }) {
            // The soft blue pill slides to the selected tab and settles with a small overshoot.
            if (spot != null) {
                val x by androidx.compose.animation.core.animateFloatAsState(spot.left, Motion.bouncy(), label = "pillX")
                Box(
                    Modifier
                        .offset { androidx.compose.ui.unit.IntOffset(x.toInt(), spot.top.toInt()) }
                        .size(with(density) { spot.width.toDp() }, with(density) { spot.height.toDp() })
                        .clip(RoundedCornerShape(50))
                        .background(Palette.Accent.copy(alpha = 0.16f))
                        .testTag("tab-pill"),
                )
            }
            Row(Modifier.fillMaxWidth().fillMaxHeight()) {
                items.forEach { item ->
                    val on = item.index == selected
                    Column(
                        Modifier.weight(1f).fillMaxHeight()
                            .clickable(remember { MutableInteractionSource() }, indication = null) { Haptics.tick(); onSelect(item.index) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                    ) {
                        val tint by androidx.compose.animation.animateColorAsState(if (on) Palette.Accent else Palette.TextDim, label = "tabTint")
                        // The newly picked icon gives a small bump.
                        val bump = remember { androidx.compose.animation.core.Animatable(1f) }
                        LaunchedEffect(on) {
                            if (on && spots.isNotEmpty()) {
                                bump.animateTo(1.16f, androidx.compose.animation.core.tween(90))
                                bump.animateTo(1f, Motion.pop())
                            }
                        }
                        // My List also bumps when a poster added elsewhere lands in it.
                        if (item.index == MY_LIST_TAB) {
                            val landed = MyListFlight.landed.intValue
                            LaunchedEffect(landed) {
                                if (landed > 0) {
                                    bump.animateTo(1.3f, androidx.compose.animation.core.tween(110))
                                    bump.animateTo(1f, Motion.pop())
                                }
                            }
                        }
                        Box(
                            Modifier
                                .onGloballyPositioned { c ->
                                    spots[item.index] = c.boundsInRoot()
                                    if (item.index == MY_LIST_TAB) MyListFlight.target = c.boundsInWindow()
                                }
                                .testTag("tab-icon-${item.index}")
                                .padding(horizontal = 16.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                item.icon, null, tint = tint,
                                modifier = Modifier.size(23.dp).graphicsLayer { scaleX = bump.value; scaleY = bump.value },
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            item.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                            color = if (on) Palette.Text else Palette.TextDim, maxLines = 1, softWrap = false,
                        )
                    }
                }
            }
        }
    }
}
