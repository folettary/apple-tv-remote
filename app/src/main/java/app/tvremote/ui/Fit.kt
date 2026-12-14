package app.tvremote.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Text that never gets cut off. Every label in the app either wraps, grows its box, or shrinks
 * to fit. A short list of texts may end in "…" on purpose (an overview with "More", the house
 * name under the TV button): those carry [mayShorten], which the build check (ClipGuardTest)
 * allows. Anything else cut short or clipped fails the build.
 */

/** Marks a text that may end in "…" by design. */
val MayShorten = SemanticsPropertyKey<Boolean>("MayShorten")

fun Modifier.mayShorten(): Modifier = semantics { this[MayShorten] = true }

/**
 * One line that steps its size down until it fits the width it's given (to [min]), for strips,
 * flags and tags whose box can't grow sideways. Only past [min] does it end in "…".
 */
@Composable
fun FitText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    min: TextUnit = 8.sp,
) {
    val measurer = rememberTextMeasurer()
    val base = if (fontSize != TextUnit.Unspecified) fontSize else style.fontSize.takeIf { it != TextUnit.Unspecified } ?: 14.sp
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val max = constraints.maxWidth
        val size = remember(text, style, base, max, density) {
            if (!constraints.hasBoundedWidth) return@remember base
            var s = base.value
            while (s > min.value && measurer.measure(text, style.copy(fontSize = s.sp), softWrap = false, maxLines = 1).size.width > max) s -= 0.5f
            s.sp
        }
        Text(text, style = style.copy(fontSize = size), color = color, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A card's header label with a pill on its right ("CONTINUE WATCHING" · "3 TO WATCH"). When both
 * don't fit side by side (large text, narrow phone), the pill moves under the label instead of
 * squeezing it into broken words.
 */
@Composable
fun LabelAndPill(label: @Composable () -> Unit, pill: (@Composable () -> Unit)?, modifier: Modifier = Modifier, gap: Dp = 8.dp) {
    Layout(content = { label(); pill?.invoke() }, modifier = modifier) { parts, c ->
        val gapPx = gap.roundToPx()
        val loose = c.copy(minWidth = 0, minHeight = 0)
        val p = parts.getOrNull(1)?.measure(loose)
        val labelNatural = parts[0].maxIntrinsicWidth(c.maxHeight)
        val side = p == null || !c.hasBoundedWidth || labelNatural + gapPx + p.width <= c.maxWidth
        if (side) {
            val room = if (c.hasBoundedWidth) (c.maxWidth - (p?.let { it.width + gapPx } ?: 0)).coerceAtLeast(0) else labelNatural
            val l = parts[0].measure(loose.copy(maxWidth = room))
            val w = if (c.hasBoundedWidth) c.maxWidth else l.width + (p?.let { it.width + gapPx } ?: 0)
            val h = maxOf(l.height, p?.height ?: 0)
            layout(w, h) {
                l.place(0, (h - l.height) / 2)
                p?.place(w - p.width, (h - p.height) / 2)
            }
        } else {
            val l = parts[0].measure(loose)
            val p2 = p!!
            layout(c.maxWidth, l.height + gapPx / 2 + p2.height) {
                l.place(0, 0)
                p2.place(0, l.height + gapPx / 2)
            }
        }
    }
}
