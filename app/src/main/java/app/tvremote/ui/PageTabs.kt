package app.tvremote.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * The big page titles at the top of Discover and My List. They follow your finger: as the
 * next page slides in, its title grows and brightens while the old one shrinks and dims.
 * Tapping a title slides to that page; tapping the one you're on calls [onReselect]. A light tick marks each page change.
 */
@Composable
fun PageTabs(labels: List<String>, pager: PagerState, modifier: Modifier = Modifier, onReselect: ((Int) -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.drop(1).collect { Haptics.tick() } }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val style = MaterialTheme.typography.headlineMedium
    // With large text or a narrow phone, every title shrinks together just enough that the
    // widest moment (any one page's title at full size) still fits beside the TV button.
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
    val k = androidx.compose.runtime.remember(labels, constraints.maxWidth, style, density) {
        if (!constraints.hasBoundedWidth) return@remember 1f
        // Android scales big text less than small, so half the size isn't half as wide: measured at each try.
        fun w(t: String, size: Float) = measurer.measure(t, style.copy(fontSize = size.sp), softWrap = false, maxLines = 1).size.width.toFloat()
        val gaps = with(density) { 18.dp.toPx() } * (labels.size - 1)
        fun fits(k: Float): Boolean {
            val small = labels.map { w(it, 21f * k) }
            return labels.indices.maxOf { i -> small.sum() - small[i] + w(labels[i], 28f * k) } <= constraints.maxWidth - gaps
        }
        generateSequence(1f) { it - 0.04f }.takeWhile { it > 0.36f }.firstOrNull(::fits) ?: 0.36f
    }
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        labels.forEachIndexed { i, label ->
            // 1 when this page is fully on screen, 0 when it's a page or more away.
            val on = 1f - abs(pager.currentPage + pager.currentPageOffsetFraction - i).coerceAtMost(1f)
            Text(
                label,
                style = MaterialTheme.typography.headlineMedium,
                fontSize = ((21f + 7f * on) * k).sp,
                color = lerp(Palette.TextDim, Palette.Text, on),
                maxLines = 1, softWrap = false, overflow = TextOverflow.Visible,
                modifier = Modifier.clip(Corners.Small)
                    .clickable { if (i == pager.currentPage && onReselect != null) onReselect(i) else scope.launch { pager.animateScrollToPage(i) } }
                    .padding(vertical = 2.dp),
            )
        }
    }
    }
}
