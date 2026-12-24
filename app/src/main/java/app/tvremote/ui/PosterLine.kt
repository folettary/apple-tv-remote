package app.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.search.WatchOption

/**
 * The words on a poster's strip, everywhere: My List, Coming soon, Discover and actor pages. One size
 * for all of them, small enough that nearly every line fits: only one that doesn't gets smaller.
 */
internal val PosterWords: TextStyle = CaptionStrong.copy(fontSize = 11.sp, lineHeight = 16.sp)

/** The quieter words, and gold, bright enough to read on any poster's glass. */
private val Quiet = Color.White.copy(alpha = 0.78f)
private val Gold = Color(0xFFFFD84A)

/** The day over a poster (This week, Coming soon). It shares its line with the light. */
internal val DayWords: TextStyle = SectionTitle.copy(fontSize = 14.5.sp, lineHeight = 18.sp)

/** Between a day's name and its light, the least light there is, and the room under them. */
internal val DayGap = 8.dp
internal val DayLight = 12.dp
internal val DayBottom = 7.dp

private val MarkSize = 16.dp
private val MarkGap = 4.dp
private val Mark = MarkSize + MarkGap
private val ArrowSize = 10.dp

/** The smallest a line gets before it says less. */
private const val LEAST = 8f

/** Past this text size the words and the marks stack instead of sitting side by side. */
private const val STACK_AT = 1.2f

/**
 * The one line on a poster's strip ([PosterCard]), so nothing ever covers the art: what it is or where you are
 * ([words]), a quieter second part ([more], "14 left"), and right after them its apps, the check when
 * it's in My List, and the $ for rent or buy ([paid]; last, so one that's looked up moves nothing).
 * Words about paying are [gold], with an arrow to the app it comes to later: "Rent now → Peacock".
 * When the day comes first, it's [more] that's about paying ([moreGold]): "Jan 12 Rent now → Peacock".
 * A $ beside an app means the same, so it goes before the app with the same arrow.
 * It's all kept together at the start. The words come first, always at the same size: only a line that
 * doesn't fit whole gets smaller, and only one that still doesn't is shortened. A second app only shows
 * when there's room.
 * A movie coming to [theaters] has a small projector where its app would be.
 * With large text the parts go under each other; [pair] keeps [more]'s line even for a card without
 * one, so a row's cards are the same height.
 */
@Composable
internal fun PosterLine(
    words: String, modifier: Modifier = Modifier, short: String = words,
    more: String? = null, moreShort: String? = null, pair: Boolean = more != null, moreSays: String? = null,
    apps: List<WatchOption> = emptyList(), inList: Boolean = false,
    /** Draws the $ (or nothing, while that's being looked up); [paidKnown] when it's sure to show. */
    paid: (@Composable () -> Unit)? = null, paidKnown: Boolean = false, gold: Boolean = false,
    theaters: Boolean = false, moreGold: Boolean = false,
) {
    val stacked = LocalDensity.current.fontScale > STACK_AT
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val options = apps.distinctBy { it.serviceName }
    val coinFirst = paidKnown && options.isNotEmpty() && more == null
    val goldFirst = (gold || moreGold) && options.isNotEmpty()
    val ink = if (gold) Gold else Palette.Text
    val moreInk = if (moreGold) Gold else Quiet
    val says = if (moreSays != null) Modifier.semantics { contentDescription = moreSays } else Modifier
    BoxWithConstraints(modifier.fillMaxWidth().testTag("caption")) {
        fun wide(t: String, s: Float) = with(density) { measurer.measure(t, PosterWords.copy(fontSize = s.sp), softWrap = false, maxLines = 1).size.width.toDp() + 1.dp }
        val coins = Mark * ((if (inList) 1 else 0) + (if (paidKnown) 1 else 0) + (if (theaters) 1 else 0))
        // On the narrowest posters the $ simply goes before the app; the words need the arrow's room.
        val arrow = goldFirst || (coinFirst && wide(short, LEAST) + ArrowSize + MarkGap <= maxWidth - coins - Mark)
        val taken = coins + (if (arrow) ArrowSize + MarkGap else 0.dp)
        val base = PosterWords.fontSize.value
        // Both parts at one size, beside at least one app.
        val (line, size) = remember(words, short, more, moreShort, options.size, taken, maxWidth, density) {
            val room = maxWidth - taken - (if (options.isEmpty()) 0.dp else Mark)
            fun fits(l: Pair<String, String?>, s: Float) = wide(l.first, s) + (l.second?.let { wide(it, s) + MarkGap } ?: 0.dp) <= room
            val forms = listOfNotNull(words to more, moreShort?.let { words to it }, (short to (moreShort ?: more)).takeIf { short != words })
            fun sizes(least: Float) = generateSequence(base) { it - 0.5f }.takeWhile { it >= least }
            fun pick(least: Float) = forms.firstNotNullOfOrNull { l -> sizes(least).firstOrNull { fits(l, it) }?.let { l to it } }
            pick(LEAST) ?: pick(7f) ?: (forms.last() to 7f)
        }
        val used = if (stacked) 0.dp else wide(line.first, size) + (line.second?.let { wide(it, size) + MarkGap } ?: 0.dp)
        val shown = options.take(((maxWidth - used - taken) / Mark).toInt().coerceIn(1, 3))
        val marks: @Composable () -> Unit = {
            if (coinFirst) paid?.invoke()
            if (arrow) Icon(AppIcons.ArrowForward, "then on", tint = Quiet, modifier = Modifier.size(ArrowSize))
            if (theaters) Icon(AppIcons.Projector, "In theaters", tint = ProjectorLight, modifier = Modifier.size(MarkSize))
            shown.forEach { ServiceBadge(it, MarkSize.value.toInt()) }
            if (inList) InListCheck(MarkSize)
            if (!coinFirst) paid?.invoke()
        }
        if (stacked) Column {
            // A line that had to get smaller is still as tall, so a row's cards end level.
            val tall = Modifier.heightIn(min = lineHeightOf(PosterWords))
            Box(tall, contentAlignment = Alignment.CenterStart) { FitText(words, style = PosterWords, color = ink, shorter = short) }
            if (pair) Box(tall, contentAlignment = Alignment.CenterStart) { FitText(more ?: " ", says, style = PosterWords, color = moreInk, shorter = moreShort) }
            Spacer(Modifier.height(3.dp))
            Row(Modifier.height(MarkSize), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MarkGap)) { marks() }
        } else Row(Modifier.heightIn(min = maxOf(MarkSize, lineHeightOf(PosterWords))), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MarkGap)) {
            // FitText gives way when a looked-up $ joins the line.
            if (more == null) FitText(line.first, Modifier.weight(1f, fill = false), style = PosterWords, fontSize = size.sp, color = ink, shorter = short)
            else {
                Text(line.first, style = PosterWords, fontSize = size.sp, color = ink, maxLines = 1, softWrap = false)
                Text(line.second.orEmpty(), Modifier.weight(1f, fill = false).then(says), style = PosterWords, fontSize = size.sp, color = moreInk, maxLines = 1, softWrap = false)
            }
            marks()
        }
    }
}

/** [PosterLine] before it's in: the same height, so nothing moves when it arrives. */
@Composable
internal fun PosterLineSkeleton(pair: Boolean = false) {
    val stacked = LocalDensity.current.fontScale > STACK_AT
    Column {
        Box(Modifier.heightIn(min = MarkSize), contentAlignment = Alignment.CenterStart) { SkeletonLines(PosterWords, width = 0.6f) }
        if (stacked && pair) SkeletonLines(PosterWords, width = 0.4f)
        if (stacked) Spacer(Modifier.height(3.dp + MarkSize))
    }
}

/**
 * "Already in My List": a green dot with a black check, sized like the app logos beside it. Its
 * size is in dp, like the logos, so large text never pushes it out of the line.
 */
@Composable
fun InListCheck(size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(Palette.Green), contentAlignment = Alignment.Center) {
        Icon(AppIcons.Check, "In My List", tint = Color.Black, modifier = Modifier.size(size * 0.7f))
    }
}
