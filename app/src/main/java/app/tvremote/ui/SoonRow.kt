package app.tvremote.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.search.SearchHit
import app.tvremote.devices.DeviceHub
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/*
 * Coming soon, in the same light as My List's This week: each date sits on top of its own posters
 * with a line as wide as they are, in their colors, and the row you're looking at glows. Nothing
 * covers the art; what it is and where it's coming go in a line under the poster.
 */

private val soonWeekday = DateTimeFormatter.ofPattern("EEE d")
private val soonDate = DateTimeFormatter.ofPattern("MMM d")

/** The name over a date's posters: "Today", "Tomorrow", the weekday and day for the next two weeks ("Fri 25"), then "Jan 14". */
internal fun soonDay(d: LocalDate, today: LocalDate = LocalDate.now()): String = when (ChronoUnit.DAYS.between(today, d)) {
    0L -> "Today"
    1L -> "Tomorrow"
    else -> soonDayShort(d, today)
}

/** The same with no words, for when "Tomorrow" doesn't fit over a single poster: "Thu 24". */
internal fun soonDayShort(d: LocalDate, today: LocalDate = LocalDate.now()): String =
    d.format(if (ChronoUnit.DAYS.between(today, d) in 0..13) soonWeekday else soonDate)

/** What's coming, in full and as short as it gets: a new season, a new show or a movie. */
internal fun soonKind(hit: SearchHit): Pair<String, String> = when {
    hit.season != null -> "Season ${hit.season}" to "S${hit.season}"
    hit.show.isSeries -> "New show" to "New"
    else -> "Movie" to "Movie"
}

/** A row's posters by date, in order: neighbors out on the same day share one name and one line. */
internal fun soonDays(row: List<SearchHit>): List<List<SearchHit>> =
    row.fold(mutableListOf<MutableList<SearchHit>>()) { days, hit ->
        if (days.isNotEmpty() && days.last().last().releaseDate == hit.releaseDate) days.last() += hit else days += mutableListOf(hit)
        days
    }

/**
 * How lit a row is, 0 to 1: full where you're reading, fading out over the rows above and below.
 * That spot is near the top when the page is at its top and moves down as it nears its end, so the
 * first and last rows get their turn too. [top] and [height] are the row's on the screen, [view] is
 * the page's height, [above] and [below] are how far there is to scroll either way (all in the same unit).
 */
internal fun soonLit(top: Float, height: Float, view: Float, above: Float, below: Float, reach: Float): Float {
    if (height <= 0f || (above <= 0f && below <= 0f)) return 1f
    val start = (1f - above / reach).coerceIn(0f, 1f)
    val end = (1f - below / reach).coerceIn(0f, 1f) * (1f - start)
    val spot = view * (0.42f - 0.18f * start + 0.38f * end)
    return (1.45f - abs(top + height / 2 - spot) / (height * 0.68f)).coerceIn(0f, 1f)
}

/** [soonLit] for the row with this [key]. Read it while drawing, so scrolling never composes the rows again. */
internal fun LazyListState.soonLit(key: Any, reach: Float): Float {
    val info = layoutInfo
    val seen = info.visibleItemsInfo
    val row = seen.firstOrNull { it.key == key } ?: return 0f
    val view = (info.viewportEndOffset - info.afterContentPadding).toFloat()
    val first = seen.first()
    val last = seen.last()
    val above = if (first.index == 0) (-first.offset).toFloat().coerceAtLeast(0f) else reach
    val below = if (last.index == info.totalItemsCount - 1) (last.offset + last.size - view).coerceAtLeast(0f) else reach
    return soonLit(row.offset.toFloat(), row.size.toFloat(), view, above, below, reach)
}

/** Up to three posters under their dates. [lit] is how lit the row is; [tile] adds each poster's own motion. */
@Composable
internal fun SoonRow(
    hub: DeviceHub, row: List<SearchHit>, lit: () -> Float, tile: @Composable (Int, SearchHit) -> Modifier,
    onLongClick: (SearchHit) -> Unit, onOpen: (SearchHit) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = RowGap)) {
        val card = (maxWidth - StripGap * 2) / 3
        var at = 0
        Row(horizontalArrangement = Arrangement.spacedBy(StripGap)) {
            soonDays(row).forEach { day ->
                val from = at
                at += day.size
                val width = card * day.size + StripGap * (day.size - 1)
                Column(Modifier.width(width).testTag("soon:${day[0].releaseDate}")) {
                    DayHead(day, card, width, lit)
                    Row(horizontalArrangement = Arrangement.spacedBy(StripGap)) {
                        day.forEachIndexed { i, hit -> key(hit.show.id) {
                            SoonTile(hub, hit, Modifier.width(card).then(tile(from + i, hit)), onLongClick = { onLongClick(hit) }) { onOpen(hit) }
                        } }
                    }
                }
            }
        }
    }
}

/** The date and its line of light, painted so each part has the color of the poster under it. */
@Composable
private fun DayHead(day: List<SearchHit>, card: Dp, width: Dp, lit: () -> Float) {
    val colors = day.map { litLine(rememberPosterLight(it.show.poster)) }
    val date = day[0].releaseDate?.let { d -> runCatching { LocalDate.parse(d.take(10)) }.getOrNull() }
    val name = date?.let { soonDay(it) } ?: "Later"
    val short = date?.let { soonDayShort(it) } ?: name
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val (words, size) = remember(name, short, width, density) {
        val room = with(density) { width.toPx() }
        fun fits(t: String, s: Float) = measurer.measure(t, SoonDayName.copy(fontSize = s.sp), softWrap = false, maxLines = 1).size.width <= room - 1
        val sizes = generateSequence(SoonDayName.fontSize.value) { it - 0.5f }
        listOf(name to 14f, short to 7f).firstNotNullOfOrNull { (t, least) -> sizes.takeWhile { it >= least }.firstOrNull { fits(t, it) }?.let { t to it } } ?: (short to 7f)
    }
    BasicText(
        words, maxLines = 1, softWrap = false, style = SoonDayName.copy(fontSize = size.sp), color = { lerp(DayDim, Color.White, lit()) },
        modifier = Modifier.semantics { heading() }.height(lineHeightOf(SoonDayName)),
    )
    Spacer(Modifier.height(NameGap))
    Box(Modifier.fillMaxWidth().height(LineHeight).drawBehind {
        val paint = if (colors.size == 1) SolidColor(colors[0]) else {
            val c = card.toPx()
            val step = c + StripGap.toPx()
            Brush.horizontalGradient(*colors.flatMapIndexed { i, color ->
                listOf((i * step + c * 0.27f) / this.size.width to color, (i * step + c * 0.73f) / this.size.width to color)
            }.toTypedArray())
        }
        val k = lit()
        drawRoundRect(Color.White.copy(alpha = 0.11f), cornerRadius = CornerRadius(this.size.height / 2))
        // Always a little of its color, so you see which posters it belongs to before it lights up.
        drawRoundRect(paint, cornerRadius = CornerRadius(this.size.height / 2), alpha = 0.45f * (1f - k))
        glowLine(paint, 0f, this.size.width, this.size.height / 2, k)
    })
    Spacer(Modifier.height(LineGap))
}

/** One title: the whole poster, and under it what it is, the check when it's in My List, the $ and its apps. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SoonTile(hub: DeviceHub, hit: SearchHit, modifier: Modifier, onLongClick: () -> Unit, onClick: () -> Unit) {
    val saved by hub.library.items.collectAsState()
    val inList = remember(saved, hit.show.id) { hub.library.find(hit.show) != null }
    WarmWhenShown(hit.show.id, hit.show.isSeries)
    Column(modifier.combinedClickable(onLongClick = onLongClick, onLongClickLabel = "More", onClick = onClick)) {
        // Press and hold: the poster leans toward your finger and catches the light (pressTilt).
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).pressTilt(Corners.Control).clip(Corners.Control).background(Palette.SurfaceHigh).testTag("art")) {
            PosterArt(hit.show.poster, hit.show.title, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(CaptionGap))
        SoonCaption(hub, hit, inList)
    }
}

/** Side by side at normal text sizes; the marks go under the words with large text. */
@Composable
private fun SoonCaption(hub: DeviceHub, hit: SearchHit, inList: Boolean) {
    val (kind, short) = soonKind(hit)
    // Only to rent or buy, or headed to your app but out to rent now: known here, or looked up.
    val paidKnown = if (hit.options.isNotEmpty() && hit.included.isEmpty()) true else null
    val apps = hit.included.distinctBy { it.serviceName }
    val stacked = LocalDensity.current.fontScale > STACK_AT
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("caption")) {
        val taken = Mark * ((if (inList) 1 else 0) + (if (paidKnown == true) 1 else 0))
        val words = if (stacked) 0.dp else with(density) { measurer.measure(kind, SoonWords, softWrap = false, maxLines = 1).size.width.toDp() } + 2.dp
        // The words come first; more than one app only when there's room for it.
        val shown = apps.take(((maxWidth - words - taken) / Mark).toInt().coerceIn(1, 3))
        val marks: @Composable () -> Unit = {
            if (inList) InListCheck(MarkSize)
            PaidStampFor(hub, hit.show.id, hit.show.imdbId, known = paidKnown, inFoot = true)
            shown.forEach { ServiceBadge(it, MarkSize.value.toInt()) }
        }
        if (stacked) Column {
            FitText(kind, style = SoonWords, color = Palette.Text, shorter = short)
            Spacer(Modifier.height(3.dp))
            Row(Modifier.height(MarkSize), horizontalArrangement = Arrangement.spacedBy(MarkGap)) { marks() }
        } else Row(Modifier.heightIn(min = MarkSize), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MarkGap)) {
            FitText(kind, Modifier.weight(1f), style = SoonWords, color = Palette.Text, shorter = short)
            marks()
        }
    }
}

/** A date group's title, like My List's sections: "This week" and its dates, or a month and how many. */
@Composable
internal fun SoonHeader(title: String, note: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(bottom = 2.dp).heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 4.dp, height = 18.dp).clip(Corners.Pill).background(Palette.Accent))
        Spacer(Modifier.width(10.dp))
        Text(title, style = SoonGroupTitle, color = Palette.Text)
        Spacer(Modifier.width(8.dp))
        Text(note, style = CaptionText, color = Palette.TextDim)
    }
}

/** [SoonHeader] before it's in. */
@Composable
internal fun SoonHeaderSkeleton(modifier: Modifier = Modifier) {
    Row(modifier.padding(bottom = 2.dp).heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 4.dp, height = 18.dp).skeleton(Corners.Pill))
        Spacer(Modifier.width(10.dp))
        SkeletonLines(SoonGroupTitle, Modifier.width(110.dp))
    }
}

/** A [SoonRow] before it's in: same heights, so nothing moves when it arrives. */
@Composable
internal fun SoonRowSkeleton(modifier: Modifier = Modifier) {
    val stacked = LocalDensity.current.fontScale > STACK_AT
    Row(modifier.padding(bottom = RowGap), horizontalArrangement = Arrangement.spacedBy(StripGap)) {
        repeat(3) {
            Column(Modifier.weight(1f)) {
                SkeletonLines(SoonDayName, width = 0.5f)
                Spacer(Modifier.height(NameGap))
                Box(Modifier.fillMaxWidth().height(LineHeight).skeleton(Corners.Pill))
                Spacer(Modifier.height(LineGap))
                Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).skeleton(Corners.Control))
                Spacer(Modifier.height(CaptionGap))
                Box(Modifier.heightIn(min = MarkSize), contentAlignment = Alignment.CenterStart) { SkeletonLines(SoonWords, width = 0.6f) }
                if (stacked) Spacer(Modifier.height(3.dp + MarkSize))
            }
        }
    }
}

private val SoonDayName: TextStyle = SectionTitle.copy(fontSize = 15.sp, lineHeight = 20.sp)
private val SoonGroupTitle: TextStyle = SectionTitle.copy(fontSize = 18.sp, lineHeight = 24.sp)
private val SoonWords: TextStyle = CaptionStrong.copy(fontSize = 12.5.sp, lineHeight = 16.sp)
private val DayDim = Color(0xFF85858F)
private val NameGap = 5.dp
private val LineGap = 10.dp
private val CaptionGap = 7.dp
private val RowGap = 8.dp
private val MarkSize = 16.dp
private val MarkGap = 4.dp
private val Mark = MarkSize + MarkGap

/** Past this text size the words and the marks stack instead of sitting side by side. */
private const val STACK_AT = 1.2f
