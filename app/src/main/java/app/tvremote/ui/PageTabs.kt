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
 * Tapping a title slides to that page. A light tick marks each page change.
 */
@Composable
fun PageTabs(labels: List<String>, pager: PagerState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.drop(1).collect { Haptics.tick() } }
    Row(modifier, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        labels.forEachIndexed { i, label ->
            // 1 when this page is fully on screen, 0 when it's a page or more away.
            val on = 1f - abs(pager.currentPage + pager.currentPageOffsetFraction - i).coerceAtMost(1f)
            Text(
                label,
                style = MaterialTheme.typography.headlineMedium,
                fontSize = (21f + 7f * on).sp,
                color = lerp(Palette.TextDim, Palette.Text, on),
                maxLines = 1, softWrap = false, overflow = TextOverflow.Visible,
                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                    .clickable { scope.launch { pager.animateScrollToPage(i) } }
                    .padding(vertical = 2.dp),
            )
        }
    }
}
