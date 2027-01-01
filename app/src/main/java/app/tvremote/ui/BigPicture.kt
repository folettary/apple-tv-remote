package app.tvremote.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.search.WatchOption
import app.tvremote.devices.EpisodeItem
import app.tvremote.devices.SeriesStatus
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/*
 * The middle of a title page: one wide picture that melts into the page, with where you are and Play
 * on it, then a ticket for each app that has what's next. Every state of a title uses the same
 * picture (ready, starting, caught up, not out, rent or buy), so the page always has one shape.
 */

/** How tall the picture is at least; it grows with what's written on it (large text, long names). */
internal val ShowPicture = 270.dp
internal val MoviePicture = 230.dp

/** Always this much picture above the words. */
private val PictureHeadroom = 84.dp

/** The room beside the words, the same as the rest of the page. */
private val Side = 20.dp

/** Words over a picture: a soft dark edge, so they read on a bright one too. */
private fun TextStyle.onPicture() = copy(shadow = Shadow(Color.Black.copy(alpha = 0.8f), Offset(0f, 2f), 14f))

private val HeadStyle = TextStyle(fontFamily = Inter, fontFeatureSettings = NumberFeatures, fontSize = 25.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)

/** The name on the picture, the biggest words in this part of the page. */
@Composable
private fun PictureHead(text: String, modifier: Modifier = Modifier) = WordText(text, modifier, style = HeadStyle.onPicture(), color = Palette.Text)

@Composable
private fun PictureNote(text: String, modifier: Modifier = Modifier, color: Color = PictureDim, style: TextStyle = MaterialTheme.typography.bodyMedium) =
    Text(text, modifier, color = color, style = style.onPicture())

/** Quieter words on a picture: lighter than the page's own, which would sink into it. */
private val PictureDim = Color(0xFFD6D6DC)

/**
 * The picture, edge to edge, with [content] at its foot. It fades in under the description and out
 * under the words, however tall they are. [dawn]: for something still to come, the picture is dimmer
 * and the sun is coming up under it in the poster's color ([light]). [beam]: for theaters, it's lit
 * from above instead, by the projector.
 */
@Composable
internal fun BigPicture(url: String?, light: Color, modifier: Modifier = Modifier, dawn: Boolean = false, beam: Boolean = false, least: Dp = ShowPicture, content: @Composable ColumnScope.() -> Unit) {
    // Another episode's picture is loaded before it takes over, so there's never a gap between them.
    val context = LocalContext.current
    var shown by remember { mutableStateOf(url) }
    LaunchedEffect(url) { if (url != shown) { if (url != null) Prefetch.warm(context, listOf(url)); shown = url } }
    var words by remember { mutableIntStateOf(0) }
    Box(modifier.fillMaxWidth().heightIn(min = least)) {
        Box(
            Modifier.matchParentSize().drawWithContent {
                val top = ((size.height - words) / size.height).coerceIn(0.3f, 0.8f)
                melted(Brush.verticalGradient(0f to Color.Transparent, 0.18f to Color.Black, top to Color.Black, top + (1f - top) * 0.82f to Color.Transparent)) {
                    this@drawWithContent.drawContent()
                    // Darker behind the words.
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, top - 0.14f to Color.Transparent, top + 0.12f to Palette.Background.copy(alpha = 0.55f), 1f to Palette.Background))
                }
            },
        ) {
            Crossfade(shown, Modifier.fillMaxSize(), tween(420), label = "bigPicture") { u ->
                if (u != null) FadeImage(u, null, Modifier.fillMaxSize(), alpha = if (dawn || beam) 0.68f else 1f, alignment = BiasAlignment(0f, -0.35f)) {}
            }
        }
        // Behind the words, and with no picture at all: the poster's own light.
        if (beam) Glow(ProjectorLight, above = true, Modifier.matchParentSize())
        else if (dawn || shown == null) Glow(light, above = false, Modifier.matchParentSize())
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(top = PictureHeadroom).onSizeChanged { words = it.height }.padding(horizontal = Side),
            content = content,
        )
    }
}

/** The sun coming up at the picture's foot, or a projector's light from [above]. It ends softly, with no edge against the page. */
@Composable
private fun Glow(light: Color, above: Boolean, modifier: Modifier) = Box(
    modifier.drawBehind {
        val c = Offset(size.width / 2, size.height * if (above) 0.1f else 0.86f)
        val r = size.width * 0.62f
        val mask = if (above) Brush.verticalGradient(0f to Color.Transparent, 0.2f to Color.Black) else Brush.verticalGradient(0.72f to Color.Black, 1f to Color.Transparent)
        melted(mask) {
            scale(1f, 0.62f, c) {
                drawCircle(Brush.radialGradient(0f to light.copy(alpha = 0.56f), 0.45f to light.copy(alpha = 0.26f), 1f to light.copy(alpha = 0f), center = c, radius = r), r, c)
            }
        }
    },
)

/** Draws [what] on its own, then keeps only as much of it as [mask] is solid, so it fades into whatever is behind. */
private fun DrawScope.melted(mask: Brush, what: DrawScope.() -> Unit) {
    drawContext.canvas.saveLayer(Rect(Offset.Zero, size), Paint())
    what()
    drawRect(mask, blendMode = BlendMode.DstIn)
    drawContext.canvas.restore()
}

/** How far through the show you are: the same glowing line as the episode list and My List. */
@Composable
private fun PictureLight(done: Float, light: Color, modifier: Modifier = Modifier) {
    val lit by animateFloatAsState(done.coerceIn(0f, 1f), tween(700, easing = Motion.Glide), label = "pictureLight")
    Spacer(
        modifier.fillMaxWidth().height(LineHeight).drawBehind {
            drawRoundRect(Color.White.copy(alpha = 0.2f), cornerRadius = CornerRadius(size.height / 2))
            // Just started still shows a point of light.
            if (lit > 0f) glowLine(SolidColor(litLine(light)), 0f, maxOf(size.width * lit, size.height * 2), size.height / 2)
        },
    )
}

/** Stand-in for a [BigPicture] while the page loads: the same height, its words where they'll be. */
@Composable
internal fun BigPictureSkeleton(least: Dp = ShowPicture, withProgress: Boolean = false, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().heightIn(min = least)) {
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(top = PictureHeadroom).padding(horizontal = Side)) {
            SkeletonLines(HeadStyle, width = 0.62f)
            Spacer(Modifier.height(4.dp))
            SkeletonLines(MaterialTheme.typography.bodyMedium, width = 0.4f)
            if (withProgress) {
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(LineHeight).skeleton(RoundedCornerShape(50)))
                Spacer(Modifier.height(10.dp))
                SkeletonLines(MaterialTheme.typography.bodySmall, width = 0.5f)
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(52.dp).skeleton(Corners.Card))
        }
    }
}

// ---------------------------------------------------------------- shows

private val leadingDate = Regex("^(January|February|March|April|May|June|July|August|September|October|November|December) (\\d{1,2})(?:, \\d{4})?(?:\\s*[-–—:]\\s*(.+))?$", RegexOption.IGNORE_CASE)

/**
 * An episode's name without its own day in front of it ("December 19 - Timothée Chalamet" is
 * "Timothée Chalamet": the day is said beside it). Null when it has no name yet: "Episode 4", or
 * nothing but its day.
 */
internal fun episodeName(ep: EpisodeItem): String? {
    if (unnamed(ep)) return null
    val name = ep.title.trim()
    val m = leadingDate.find(name) ?: return name
    val isItsDay = listOfNotNull(ep.airDate, ep.tvDate).any { d ->
        (-1L..1L).any { val x = d.plusDays(it); x.month.name.equals(m.groupValues[1], ignoreCase = true) && x.dayOfMonth == m.groupValues[2].toInt() }
    }
    return if (isItsDay) m.groupValues[3].ifBlank { null } else name
}

/**
 * The episode to play next, on its own picture: its name, how far through the show you are, and Play
 * with Shuffle beside it. [label] says why it's this one when your place doesn't ("Start watching").
 */
@Composable
fun HeroEpisode(
    label: String?, ep: EpisodeItem, left: Int, progress: SeriesStatus? = null, note: String? = null, shuffle: (@Composable () -> Unit)? = null,
    picture: String? = ep.still, light: Color = LocalAccent.current, onPlay: (WatchOption) -> Unit,
) {
    val best = ep.options.firstOrNull() ?: return
    BigPicture(picture, light) {
        val fresh = ep.isNew && note == null
        if (label == null && fresh) Box(Modifier.padding(bottom = 5.dp)) { Badge("NEW") }
        if (label != null) LabelAndPill(
            label = { Text(label, style = MaterialTheme.typography.labelLarge.onPicture(), color = litLine(light)) },
            pill = if (fresh) ({ Badge("NEW") }) else null,
            modifier = Modifier.fillMaxWidth().padding(bottom = 3.dp),
        )
        // Marking it watched brings the next one: its name rises into place.
        androidx.compose.animation.AnimatedContent(
            episodeName(ep) ?: "Episode ${ep.number}",
            transitionSpec = {
                androidx.compose.animation.ContentTransform(
                    androidx.compose.animation.slideInVertically(tween(340, easing = Motion.Glide)) { it / 2 } + androidx.compose.animation.fadeIn(tween(240, delayMillis = 60)),
                    androidx.compose.animation.slideOutVertically(tween(200)) { -it / 3 } + androidx.compose.animation.fadeOut(tween(140)),
                    sizeTransform = androidx.compose.animation.SizeTransform(clip = false),
                )
            },
            label = "heroTitle",
        ) { PictureHead(it) }
        Spacer(Modifier.height(4.dp))
        val seen = progress?.takeIf { it.airedCount > 0 }
        // Only a recent day says something; "Released Mar 9" on a backlog episode doesn't.
        val day = if (seen == null && note == null) ep.airDate?.takeIf { !it.isBefore(LocalDate.now().minusDays(7)) }?.let(::friendlyDate) else null
        LabelAndPill(
            label = { PictureNote(listOfNotNull(ep.code, ep.minutes?.takeIf { it > 0 }?.let(::minutesText), day).joinToString(" · ")) },
            pill = seen?.let { s -> { RollingCount(s.watchedCount.coerceAtMost(s.airedCount)) { PictureNote("$it of ${s.airedCount} watched") } } },
            modifier = Modifier.fillMaxWidth(),
        )
        // Disney+ numbers it another way: what to look for there.
        ep.appNote?.let { PictureNote(it, style = MaterialTheme.typography.bodySmall) }
        if (seen != null) {
            PictureLight(seen.watchedCount.toFloat() / seen.airedCount, light, Modifier.padding(top = 10.dp, bottom = 9.dp))
            val newest = seen.latest?.takeIf { it.key != ep.key }
            PictureNote(if (newest != null) "$left to watch, newest is ${newest.code}" else "The newest one out", style = MaterialTheme.typography.bodySmall)
        } else if (note != null) PictureNote(note, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        var choosing by remember(ep.key) { mutableStateOf(false) }
        // No app to name: said plainly, like a movie's page does, never a Play button that goes nowhere.
        if (best.unlisted) PictureNote("Not streaming right now")
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { PlayPill(best) { if (playChoices(ep).size == 2) choosing = true else onPlay(best) } }
            shuffle?.invoke()
        }
        if (best.included) AlsoOn(ep.options.filter { it.included }.drop(1), onPick = onPlay)
        Leaving(choosing) { PlayChoiceDialog(ep, onDismiss = { choosing = false }) { choosing = false; onPlay(it) } }
    }
}

private val longDay = DateTimeFormatter.ofPattern("EEEE, MMM'\u00A0'd")

/** "Saturday, Jan 23", or "today" / "tomorrow", to go after a word ("Back", "Premieres"). */
internal fun dayAfterWord(d: LocalDate, today: LocalDate = LocalDate.now()): String = when (ChronoUnit.DAYS.between(today, d)) {
    0L -> "today"
    1L -> "tomorrow"
    in 2L..200L -> d.format(longDay)
    else -> friendlyDate(d)
}

/** Nothing left to watch: when it's back, that you're caught up, and what you saw last. */
@Composable
internal fun CaughtUpPicture(latest: EpisodeItem, watched: Boolean, next: EpisodeItem?, picture: String?, light: Color, celebrate: Boolean = false, shuffle: (@Composable () -> Unit)? = null) {
    BigPicture(picture, light, dawn = true) {
        val back = next?.outDay
        // Which episode, how long until then and where are on the tickets right under this.
        PictureHead(if (back != null) "Back ${dayAfterWord(back)}" else "You're caught up")
        Row(Modifier.padding(top = 12.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            CaughtUpSeal(celebrate)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (back != null) Text("You're caught up", style = MaterialTheme.typography.titleSmall.onPicture(), fontWeight = FontWeight.SemiBold, color = Palette.Green)
                val which = listOfNotNull(latest.code, episodeName(latest), latest.airDate?.let(::friendlyDate)).joinToString(" · ")
                PictureNote("${if (watched) "Watched" else "Latest"} $which", style = MaterialTheme.typography.bodySmall)
            }
            shuffle?.let { Spacer(Modifier.width(12.dp)); it() }
        }
    }
}

/** Something still to come: its day, how long until then, and the app it's coming to. */
@Composable
internal fun ComingPicture(head: String, note: String?, wait: String?, app: WatchOption?, appNote: String?, picture: String?, light: Color, least: Dp = ShowPicture) {
    BigPicture(picture, light, dawn = true, least = least) {
        PictureHead(head)
        val soon: (@Composable () -> Unit)? = wait?.let { { PictureNote(it, color = litLine(light), style = MaterialTheme.typography.labelLarge) } }
        if (note != null || soon != null) LabelAndPill(
            label = { if (note != null) PictureNote(note) else soon?.invoke() },
            pill = soon.takeIf { note != null },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
        if (app != null || appNote != null) Row(Modifier.padding(top = 12.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            app?.let { ServiceBadge(it, 36); Spacer(Modifier.width(11.dp)) }
            Column(Modifier.weight(1f)) {
                app?.let { Text("On ${it.serviceName}", style = MaterialTheme.typography.titleSmall.onPicture(), fontWeight = FontWeight.SemiBold) }
                appNote?.let { PictureNote(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

/**
 * A movie on its way to theaters, or only in theaters: that day ([opens]), lit from above like its
 * poster in My List, and under it that there's no day to watch it at home yet.
 */
@Composable
internal fun TheatersPicture(opens: LocalDate, minutes: Int?, picture: String?, today: LocalDate = LocalDate.now()) {
    val days = ChronoUnit.DAYS.between(today, opens)
    BigPicture(picture, ProjectorLight, beam = true, least = MoviePicture) {
        PictureHead(if (days > 0) "In theaters ${dayAfterWord(opens, today)}" else "In theaters now")
        val since = if (days > 1) "In $days days" else if (days == 1L) friendlyDay(opens) else if (days == 0L) "Opened today" else "Since ${friendlyDate(opens)}"
        PictureNote(listOfNotNull(since, minutes?.takeIf { it > 0 }?.let(::minutesText)).joinToString(" · "), Modifier.padding(top = 4.dp))
        Row(Modifier.padding(top = 12.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.Home, null, tint = PictureDim, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("At home", style = MaterialTheme.typography.titleSmall.onPicture(), fontWeight = FontWeight.SemiBold)
                PictureNote("No date announced yet", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun friendlyDay(d: LocalDate) = d.format(longDay)

// ---------------------------------------------------------------- tickets

/** What a [Ticket] says: an app (or a plain TV), its day in bold, and the rest under it. */
internal class Stop(
    val service: app.tvremote.core.search.StreamingService?, val name: String, val head: String?, val sub: String,
    /** How close it is, 0 to 1: how far the sun is up on its ticket. */
    val near: Float = 0f, val onClick: (() -> Unit)? = null,
    /** Its button; null when there's nothing to set or press. */
    val action: (@Composable (Modifier) -> Unit)? = null,
)

/** Two side by side, or one under another once the words are too big for half the width. */
@Composable
internal fun <T> TicketGrid(items: List<T>, ticket: @Composable (T, wide: Boolean, Modifier) -> Unit) {
    val perRow = if (LocalDensity.current.fontScale < 1.25f) 2 else 1
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(perRow).forEach { row ->
            // As tall as the taller one, so their buttons line up.
            if (row.size == 2) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { ticket(it, false, Modifier.weight(1f).fillMaxHeight()) }
            } else ticket(row.single(), true, Modifier.fillMaxWidth())
        }
    }
}

/** A card with the day coming up at its foot. */
internal fun Modifier.ticket(light: Color, near: Float): Modifier = clip(Corners.Card).background(Palette.Surface)
    .drawBehind {
        if (near > 0f) drawRect(Brush.verticalGradient(0.35f to light.copy(alpha = 0f), 1f to light.copy(alpha = 0.10f + 0.26f * near)))
    }
    .border(1.dp, Color.White.copy(alpha = 0.08f), Corners.Card)

/** One app's ticket for what's next. The whole ticket does what its button does. */
@Composable
internal fun Ticket(stop: Stop, light: Color, wide: Boolean, modifier: Modifier = Modifier) {
    // With large text the button goes under the words, not beside them.
    val beside = wide && LocalDensity.current.fontScale < 1.25f
    Column(
        modifier.testTag("ticket:${stop.name}").then(if (stop.onClick != null) Modifier.tactile(Corners.Card, onClick = stop.onClick) else Modifier)
            .ticket(light, stop.near).padding(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (stop.service != null) AppIconImage(stop.service, Corners.Small, Modifier.size(34.dp).semantics { contentDescription = stop.service.displayName }, fallbackText = 9.sp)
            else Box(Modifier.size(34.dp).clip(Corners.Small).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
                Icon(AppIcons.Tv, null, tint = Palette.TextDim, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                stop.head?.let { Text(smallMeridiem(it), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Palette.Text) }
                if (stop.sub.isNotBlank()) Text(smallMeridiem(stop.sub), style = MaterialTheme.typography.bodySmall, color = if (stop.head == null) Palette.Text else PictureDim)
            }
            if (beside) stop.action?.let { Spacer(Modifier.width(10.dp)); it(Modifier) }
        }
        if (!beside) stop.action?.let { Spacer(Modifier.height(10.dp)); Spacer(Modifier.weight(1f)); it(Modifier.fillMaxWidth()) }
    }
}

/** What the tickets are for: "Next S2 E8 · its name", and how long until the first of them. */
@Composable
internal fun NextHeader(text: String, wait: String?, light: Color) {
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        WordText(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (wait != null) {
            Spacer(Modifier.width(12.dp))
            Text(wait, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = litLine(light), maxLines = 1, softWrap = false)
        }
    }
}

// ---------------------------------------------------------------- movies

/** Ways to pay for it, by app: a ticket each, with a button for every way and its price. */
@Composable
internal fun PayTickets(options: List<WatchOption>, light: Color, onPick: (WatchOption) -> Unit) {
    val apps = remember(options) { options.groupBy { it.serviceId to it.channel }.values.toList() }
    TicketGrid(apps) { ways, wide, modifier ->
        val first = ways.first()
        val beside = wide && ways.size == 1 && LocalDensity.current.fontScale < 1.25f
        Column(modifier.ticket(light, 0f).padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ServiceBadge(first, 34)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(first.serviceName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    first.channel?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim) }
                }
                if (beside) { Spacer(Modifier.width(10.dp)); PayButton(first) { onPick(first) } }
            }
            if (!beside) {
                Spacer(Modifier.height(10.dp))
                Spacer(Modifier.weight(1f))
                val side = wide && LocalDensity.current.fontScale < 1.25f
                if (side) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { ways.forEach { w -> PayButton(w, Modifier.weight(1f)) { onPick(w) } } }
                else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { ways.forEach { w -> PayButton(w, Modifier.fillMaxWidth()) { onPick(w) } } }
            }
        }
    }
}

private val Gold = Color(0xFFFFD479)

@Composable
private fun PayButton(way: WatchOption, modifier: Modifier = Modifier, onClick: () -> Unit) = AppButton(onClick = onClick, modifier = modifier.playDim(), style = ButtonStyle.Secondary, small = true) {
    Text(when (way.kind) { "rent" -> "Rent"; "buy" -> "Buy"; "addon" -> "Add-on"; else -> "Subscribe" })
    // The price comes a moment later: it opens in beside the word.
    androidx.compose.animation.AnimatedVisibility(
        way.price != null, enter = androidx.compose.animation.expandHorizontally(tween(260, easing = Motion.Glide)) + androidx.compose.animation.fadeIn(tween(220)),
    ) { Text(way.price?.let(::priceText).orEmpty(), Modifier.padding(start = 7.dp), color = Gold, maxLines = 1, softWrap = false) }
}

/**
 * [mine] are your apps that have it, in your order: the first is the Play button, the rest are
 * their logos under it, so it's clear which one Play uses.
 */
@Composable
internal fun PlayAndAlso(mine: List<WatchOption>, modifier: Modifier = Modifier, onPick: (WatchOption) -> Unit) {
    val first = mine.firstOrNull() ?: return
    Column(modifier) {
        PlayPill(first) { onPick(first) }
        AlsoOn(mine.drop(1), onPick = onPick)
    }
}

/** "Also on" and the logos of your other apps that have it. A tap plays it there instead. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun AlsoOn(options: List<WatchOption>, onPick: (WatchOption) -> Unit) {
    if (options.isEmpty()) return
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp).testTag("alsoOn"), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(Modifier.heightIn(min = 48.dp).padding(end = 6.dp), contentAlignment = Alignment.CenterStart) { PictureNote("Also on") }
        options.forEach { opt ->
            val where = listOfNotNull(opt.serviceName, opt.channel).joinToString(", ")
            // A small logo with room around it for a finger.
            Box(
                Modifier.playDim().size(48.dp).tactile(Corners.Small) { onPick(opt) }.semantics { contentDescription = "Play on $where" },
                contentAlignment = Alignment.Center,
            ) { ServiceBadge(opt, 34) }
        }
    }
}

/** What the picture says of a movie out now, and its Play button. Paid ways are [PayTickets] under it. */
@Composable
internal fun MoviePictureCard(options: List<WatchOption>, minutes: Int?, picture: String?, light: Color, onPick: (WatchOption) -> Unit) {
    val mine = options.filter { it.included }
    BigPicture(picture, light, least = MoviePicture) {
        PictureHead(if (mine.isNotEmpty()) "Ready to watch" else if (options.isEmpty()) "Not streaming right now" else if (options.any { it.kind == "rent" || it.kind == "buy" }) "Rent or buy" else "Not on your apps")
        // None of your apps has it: said, so a list of prices doesn't read as the norm.
        val note = listOfNotNull(
            minutes?.takeIf { it > 0 }?.let(::minutesText),
            if (mine.isEmpty() && options.isNotEmpty()) "Not on any of your apps right now" else null,
        ).joinToString(" · ")
        if (note.isNotEmpty()) PictureNote(note, Modifier.padding(top = 4.dp))
        if (mine.isNotEmpty()) PlayAndAlso(mine, Modifier.padding(top = 12.dp), onPick)
    }
}
