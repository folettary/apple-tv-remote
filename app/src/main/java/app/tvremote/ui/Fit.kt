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
 * One line that never gets cut off, for strips, flags and tags whose box can't grow sideways.
 * When it doesn't fit it steps its size down a little, then tries [shorter] ("FRI · 3 DAYS" to
 * "FRI"), then shrinks as far as a little under its normal-text-size size (so with large text it
 * can always get back to what fits at normal size). Only if even that can't fit does it end in "…".
 */
@Composable
fun FitText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    shorter: String? = null,
    /** Use [shorter] even if the full text fits (its row already switched to the short form). */
    forceShort: Boolean = false,
    /** The widest text in the same row: if that one needs its short form here, this one uses it too. */
    alsoFit: String? = null,
    /** Called when this one ends up in its short form, so the rest of its row can follow. */
    onShort: (() -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    val base = if (fontSize != TextUnit.Unspecified) fontSize else style.fontSize.takeIf { it != TextUnit.Unspecified } ?: 14.sp
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val max = constraints.maxWidth
        val (shown, size) = remember(text, shorter, style, base, max, density, forceShort, alsoFit) {
            if (!constraints.hasBoundedWidth) return@remember text to base
            val floor = base.value * 0.85f / density.fontScale.coerceAtLeast(1f)
            fun fits(t: String, s: Float) = measurer.measure(t, style.copy(fontSize = s.sp), softWrap = false, maxLines = 1).size.width <= max - 1
            fun largest(t: String, lowest: Float): Float? {
                var s = base.value
                while (s >= lowest) { if (fits(t, s)) return s; s -= 0.5f }
                return null
            }
            // A little smaller first; then the short form at full size ("98 LEFT" reads better
            // than a tiny "98 TO WATCH"); only then either one as small as the floor.
            val short = shorter?.takeIf { it != text }
            val rowShort = short != null && (forceShort || (alsoFit != null && alsoFit != text && largest(alsoFit, maxOf(floor, base.value * 0.9f)) == null))
            if (rowShort) largest(short!!, floor)?.let { return@remember short to it.sp }
            largest(text, maxOf(floor, base.value * 0.9f))?.let { return@remember text to it.sp }
            short?.let { t -> largest(t, floor)?.let { return@remember t to it.sp } }
            largest(text, floor)?.let { return@remember text to it.sp }
            (short ?: text) to floor.sp
        }
        if (onShort != null && shorter != null && shown == shorter && shorter != text) androidx.compose.runtime.SideEffect { onShort() }
        Text(shown, style = style.copy(fontSize = size), color = color, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * One wording per row of posters: once any tag in a row needs its short form ("1017 LEFT"), every
 * tag in that row uses it, instead of "54 TO WATCH" next to "1017 LEFT". Rows are named by [LocalRowKey].
 */
class RowTags { val short = androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
val LocalRowTags = androidx.compose.runtime.staticCompositionLocalOf<RowTags?> { null }
val LocalRowKey = androidx.compose.runtime.staticCompositionLocalOf<String?> { null }
/** The widest tag in the row (the biggest count), so a row can pick its wording before it's swiped. */
val LocalRowWidest = androidx.compose.runtime.staticCompositionLocalOf<String?> { null }

/** A shorter form of a strip's text, for when the full one can't fit: "FRI · 3 DAYS" to "FRI", "12 TO WATCH" to "12 LEFT", "JAN 10 '27" to "JAN 10". */
fun shorterTag(text: String): String? = when {
    " · " in text -> text.substringBefore(" · ")
    text.endsWith(" TO WATCH") -> text.removeSuffix(" TO WATCH") + " LEFT"
    Regex(" '\\d\\d$").containsMatchIn(text) -> text.substringBeforeLast(" '")
    else -> null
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

/**
 * Text that wraps only between words, never inside one ("MIS-ADVENTURE / S", "Abdul-Mat / een").
 * A hyphen inside a word is offered as a place to wrap ("Abdul- / Mateen II"). If a word still
 * doesn't fit its box (a narrow cast card, large text), the text steps down in size until every
 * word fits whole, down to 70% of its size (with large text, to a little under its normal-text
 * size, as [FitText] does); only past that does it hyphenate the word.
 * For text that can wrap onto more than one line; one-line labels use [FitText].
 */
@Composable
fun WordText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: androidx.compose.ui.text.font.FontWeight? = null,
    textAlign: androidx.compose.ui.text.style.TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val shown = remember(text) { wrapAtHyphens(text) }
    val base0 = style.merge(TextStyle(fontWeight = fontWeight, textAlign = textAlign ?: androidx.compose.ui.text.style.TextAlign.Unspecified))
    val base = if (base0.fontSize == TextUnit.Unspecified) base0.copy(fontSize = 14.sp) else base0
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val max = constraints.maxWidth
        val fitted = remember(shown, base, max, maxLines, density) {
            if (!constraints.hasBoundedWidth) return@remember base
            fun at(scale: Float) = base.copy(
                fontSize = base.fontSize * scale,
                lineHeight = if (base.lineHeight.isSp) base.lineHeight * scale else base.lineHeight,
                letterSpacing = if (base.letterSpacing.isSp) base.letterSpacing * scale else base.letterSpacing,
            )
            fun whole(s: TextStyle) = !measurer.measure(
                shown, s, maxLines = maxLines, overflow = overflow,
                constraints = androidx.compose.ui.unit.Constraints(maxWidth = max),
            ).breaksWord(shown)
            val floor = minOf(0.7f, 0.9f / density.fontScale.coerceAtLeast(1f))
            var scale = 1f
            while (scale >= floor) { if (whole(at(scale))) return@remember at(scale); scale -= 0.04f }
            // Even the floor can't hold the word whole: a proper hyphen beats a bare cut.
            at(floor).copy(hyphens = androidx.compose.ui.text.style.Hyphens.Auto)
        }
        Text(shown, style = fitted, color = color, maxLines = maxLines, overflow = overflow)
    }
}

/** A zero-width break after each hyphen between letters, so a wrap can fall there ("Abdul-" / "Mateen"). */
internal fun wrapAtHyphens(text: String): String =
    if ('-' !in text) text else Regex("(?<=\\p{L})-(?=\\p{L})").replace(text, "-\u200B")

private fun Char.inWord() = isLetterOrDigit() || this == '\'' || this == '\u2019'

/** Whether any line of this layout ends inside a word (a letter on both sides of the wrap). */
fun androidx.compose.ui.text.TextLayoutResult.breaksWord(text: String = layoutInput.text.text): Boolean =
    (0 until lineCount - 1).any { i ->
        if (isLineEllipsized(i)) return@any false
        val e = getLineEnd(i)
        e in 1 until text.length && text[e - 1].inWord() && text[e].inWord()
    }
