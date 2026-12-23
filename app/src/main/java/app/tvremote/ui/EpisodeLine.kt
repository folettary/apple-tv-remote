package app.tvremote.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tvremote.core.search.WatchOption
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.EpisodeItem
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/*
 * A season's episodes on the title page. No cards: one line of light runs down the season through
 * the episode numbers, lit in the poster's color through everything you've watched, and stops at
 * the next one for you, which is open with its picture. Tapping a number ticks it, and the light
 * runs on. Episodes that aren't out say how long you have to wait, their numbers warming up as the
 * day gets closer.
 */

/** From the screen's edge to the numbers' boxes, and how wide those are (also their touch target). */
private val LineStart = 14.dp
private val NodeBox = 46.dp
private val NodeSize = 34.dp
/** Where an episode's words start; what unfolds under one lines up with them. */
internal val EpisodeTextStart = LineStart + NodeBox + 12.dp
private val RowHeight = 58.dp
/** The title page's space between items, which the line crosses to the next number. */
private val ItemGap = 14.dp
/** A number's middle, from the top of its row. */
private val NodeMiddle = RowHeight / 2

/** "Episode 3" is only a stand-in until the real name is known. */
internal fun unnamed(ep: EpisodeItem): Boolean = ep.title.isBlank() || ep.title.trim().equals("Episode ${ep.number}", ignoreCase = true)

/** "54 min", "1h 20m", never split over two lines. */
internal fun minutesText(min: Int): String = if (min < 60) "$min\u00A0min" else "${min / 60}h" + (if (min % 60 > 0) "\u00A0${min % 60}m" else "")

/** An episode's bold line and the quieter one under it. */
internal data class EpisodeWords(val head: String, val sub: String, val wait: String?)

/**
 * What a row says. A named episode leads with its name; one without a name yet leads with its date.
 * [EpisodeWords.wait] is how long until it's out, from two days off ("Today" and "Tomorrow" are in
 * the date itself). [app] is only given when where it plays is worth saying.
 */
internal fun episodeWords(ep: EpisodeItem, app: String?, today: LocalDate = LocalDate.now()): EpisodeWords {
    val date = ep.airDate?.let { if (ep.aired) friendlyDate(it) else friendlyWhen(it, ep.outAt) }
    val more = listOfNotNull(ep.minutes?.takeIf { ep.aired && it > 0 }?.let(::minutesText), app)
    val days = if (ep.aired) null else ep.outDay?.let { ChronoUnit.DAYS.between(today, it) }
    val byDate = unnamed(ep) && date != null
    val lead = if (byDate) listOf("Episode ${ep.number}") else listOfNotNull("E${ep.number}", date ?: "No date yet".takeIf { !ep.aired })
    return EpisodeWords(
        head = if (byDate) date!! else ep.title.ifBlank { "Episode ${ep.number}" },
        sub = (lead + more).joinToString(" · "),
        wait = days?.takeIf { it >= 2 }?.let(::daysLeft),
    )
}

/** Where [ep] plays, when that's not simply the season's [usual] app: another app, a channel, a price, Disney+'s own number. */
internal fun appWords(ep: EpisodeItem, usual: String?): String? {
    val best = ep.options.firstOrNull()?.takeIf { ep.aired } ?: return null
    ep.appNote?.let { return it }
    if (!best.included) return "${best.serviceName} · ${best.label}"
    best.channel?.let { return "${best.serviceName} · $it" }
    return best.serviceName.takeIf { it != usual }
}

/** The app most of a season's episodes play on. */
internal fun usualApp(season: List<EpisodeItem>): String? =
    season.filter { it.aired }.mapNotNull { it.options.firstOrNull()?.serviceName }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

/** How warm the number of an episode [days] off is: 1 on the day, barely at 40 days or more. */
private fun warmth(days: Long?): Float = days?.let { (1f - it / 40f).coerceIn(0.08f, 1f) } ?: 0f

/**
 * The line from this episode's number down to the next one's, lit once [watched]. Goes around the
 * whole item, so it also passes whatever unfolds under the row. None after the [last].
 */
@Composable
internal fun Modifier.episodeLine(watched: Boolean, last: Boolean, light: Color): Modifier {
    val lit by animateFloatAsState(if (watched) 1f else 0f, tween(520, easing = Motion.Glide), label = "line")
    if (last) return this
    return drawBehind {
        val x = (LineStart + NodeBox / 2).toPx()
        val from = NodeMiddle.toPx()
        val to = size.height + (ItemGap + NodeMiddle).toPx()
        val w = LineHeight.toPx()
        drawRoundRect(Color.White.copy(alpha = 0.13f), Offset(x - w / 2, from), Size(w, to - from), CornerRadius(w / 2))
        // The same light as My List's lines, standing up.
        if (lit > 0f) rotate(90f, Offset.Zero) { glowLine(SolidColor(litLine(light)), from, from + (to - from) * lit, -x) }
    }
}

@Composable
internal fun EpisodeRow(
    ep: EpisodeItem,
    /** Null when there's nothing to tick: not out yet, or not in My List. */
    watched: Boolean?,
    onToggleWatched: (Boolean) -> Unit,
    onPlay: (WatchOption) -> Unit,
    hub: DeviceHub,
    title: String,
    light: Color,
    usualApp: String?,
    startExpanded: Boolean = false,
    still: String? = ep.still,
    upNext: Boolean = false,
) {
    var expanded by remember(ep.key, startExpanded) { mutableStateOf(startExpanded) }
    var choosing by remember(ep.key) { mutableStateOf(false) }
    // A picture that didn't load is left out, here and in the open episode.
    var broken by remember(still) { mutableStateOf(false) }
    val art = still?.takeIf { !broken }
    val best = if (ep.aired) ep.options.firstOrNull() else null
    hub.prefs.changes.collectAsState().value
    val app = appWords(ep, usualApp)
    val listable = ep.aired && shownOptions(ep.options, hub.prefs.hidePaidWhenMine).isNotEmpty()
    val canExpand = ep.summary != null || art != null || listable
    val play = { if (best != null) { if (playChoices(ep).size == 2) choosing = true else onPlay(best) } }
    val words = episodeWords(ep, app)
    val bigText = LocalDensity.current.fontScale > 1.25f

    Column(Modifier.fillMaxWidth().padding(end = 20.dp, bottom = 8.dp)) {
        Row(Modifier.padding(start = LineStart).heightIn(min = RowHeight), verticalAlignment = Alignment.Top) {
            EpisodeNumber(ep, watched, upNext, light) { Haptics.tick(); onToggleWatched(watched != true) }
            Spacer(Modifier.width(4.dp))
            // Rounded only for the press; the words keep clear of its corners (they cut the A of "Airs").
            Column(
                Modifier.weight(1f).clip(Corners.Small).clickable(enabled = canExpand) { expanded = !expanded }
                    .heightIn(min = RowHeight).padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    WordText(
                        words.head, modifier = Modifier.weight(1f, fill = false), fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodyLarge, color = if (watched == true) Palette.Text.copy(alpha = 0.72f) else Palette.Text,
                    )
                    if (ep.isNew && watched != true) { Spacer(Modifier.width(8.dp)); Badge("NEW") }
                }
                Text(smallMeridiem(words.sub), Modifier.padding(top = 2.dp), color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
            }
            Box(Modifier.heightIn(min = RowHeight), contentAlignment = Alignment.CenterEnd) {
                if (words.wait != null) Text(
                    words.wait, color = lerp(Palette.TextDim, litLine(light), 0.35f + 0.65f * warmth(daysTo(ep))),
                    fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium,
                )
                // Closed: a small picture that plays it. Open, the big one below does.
                if (best != null) {
                    if (art == null) PlayDot(42.dp, best.included, Modifier.playDim(), play)
                    else androidx.compose.animation.AnimatedVisibility(
                        !expanded, enter = fadeIn(tween(240, delayMillis = 80)) + expandHorizontally(tween(300, easing = Motion.Glide)),
                        exit = fadeOut(tween(120)) + shrinkHorizontally(tween(300, easing = Motion.Glide)),
                    ) { EpisodeThumb(art, if (bigText) 88.dp else 112.dp, dim = watched == true, onBroken = { broken = true }, onPlay = play) }
                }
            }
        }
        AnimatedVisibility(expanded && canExpand, enter = UnfoldIn, exit = FoldOut) {
            Column(Modifier.padding(start = EpisodeTextStart, top = 6.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                art?.let { EpisodePicture(it, light, glow = upNext, plays = best != null, onBroken = { broken = true }, onPlay = play) }
                ep.summary?.let { Text(it, color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium) }
                // Every way to watch, the play button's app first: with it left out, an episode on
                // Netflix and MGM+ showed only "Play on Prime Video" here and looked like it had no Netflix.
                // One app, the season's usual one: tapping the picture plays it, so a second play button
                // is left out. Any other single app is still named (From's season 4, only on MGM+ in Prime Video).
                if (listable && (art == null || app != null || ep.options.size > 1)) WatchOptions(hub, ep.options, title, onPick = onPlay)
            }
        }
    }
    Leaving(choosing) { PlayChoiceDialog(ep, onDismiss = { choosing = false }) { choosing = false; onPlay(it) } }
}

private fun daysTo(ep: EpisodeItem): Long? = if (ep.aired) null else ep.outDay?.let { ChronoUnit.DAYS.between(LocalDate.now(ZoneId.systemDefault()), it) }

/**
 * The episode's number on the line. Watched: filled with light, a check drawn in (at once when the
 * page opens with it watched). Next for you: a bright ring. Not out yet: a ring that warms up.
 */
@Composable
private fun EpisodeNumber(ep: EpisodeItem, watched: Boolean?, upNext: Boolean, light: Color, onToggle: () -> Unit) {
    val on = watched == true
    val fill by animateFloatAsState(if (on) 1f else 0f, Motion.pop(), label = "fill")
    val draw by animateFloatAsState(if (on) 1f else 0f, tween(if (on) 260 else 120, delayMillis = if (on) 90 else 0, easing = Motion.Glide), label = "check")
    val next by animateFloatAsState(if (upNext) 1f else 0f, tween(420, easing = Motion.Glide), label = "next")
    val warm = if (ep.aired) 0f else warmth(daysTo(ep))
    val tube = litLine(light)
    val says = "Episode ${ep.number}" + when { watched == null -> ""; on -> ", watched"; else -> ", not watched" }
    Box(
        Modifier.size(width = NodeBox, height = RowHeight).testTag("number:${ep.number}").clip(Corners.Control)
            .then(if (watched != null) Modifier.clickable(onClick = onToggle) else Modifier).semantics { contentDescription = says },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(NodeSize).drawBehind {
                val r = size.minDimension / 2f
                val lit = fill.coerceIn(0f, 1f)
                val glow = maxOf(lit * 0.7f, next, warm * 0.7f)
                // Fades out before the box's edge, 6dp away.
                if (glow > 0f) for (i in 1..6) drawCircle(tube, r + i.dp.toPx(), alpha = 0.075f * glow)
                drawCircle(Palette.Background, r)
                drawCircle(Palette.Surface, r, alpha = 1f - next)
                val line = 2.dp.toPx() + 1.dp.toPx() * next
                drawCircle(lerp(lerp(Palette.Outline, tube, warm), tube, next), r - line / 2f, style = Stroke(line))
                if (fill > 0f) drawCircle(tube, r * fill.coerceIn(0f, 1.1f))
                if (draw > 0f) {
                    val w = size.width
                    val check = Path().apply { moveTo(w * 0.31f, w * 0.52f); lineTo(w * 0.45f, w * 0.65f); lineTo(w * 0.70f, w * 0.38f) }
                    val measure = PathMeasure().apply { setPath(check, false) }
                    val part = Path()
                    measure.getSegment(0f, measure.length * draw, part, true)
                    drawPath(part, Palette.Background, style = Stroke(2.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            // Sized to its circle, not to the phone's text size; a four-digit number still fits.
            val number = ep.number.toString()
            val size = with(LocalDensity.current) { (when (number.length) { 1, 2 -> 14.dp; 3 -> 12.dp; else -> 10.dp }).toSp() }
            if (fill < 0.5f) Text(
                number, color = lerp(Palette.TextDim, Palette.Text, maxOf(next, warm * 0.6f)), maxLines = 1, softWrap = false,
                style = TagText.copy(fontSize = size, lineHeight = size, letterSpacing = androidx.compose.ui.unit.TextUnit.Unspecified),
            )
        }
    }
}

@Composable
private fun PlayDot(size: Dp, included: Boolean, modifier: Modifier = Modifier, onPlay: () -> Unit) {
    val p = rememberPress()
    Box(
        modifier.press(p).size(size).clip(CircleShape).background(if (included) Palette.Text else Palette.SurfaceHighest).pressClick(p, onClick = onPlay),
        contentAlignment = Alignment.Center,
    ) { Icon(AppIcons.PlayArrow, "Play", Modifier.size(size * 0.5f), tint = if (included) Palette.Background else Palette.Text) }
}

/** The small picture at the end of a closed row. Tapping it plays the episode. */
@Composable
private fun EpisodeThumb(url: String, width: Dp, dim: Boolean, onBroken: () -> Unit, onPlay: () -> Unit) {
    val p = rememberPress()
    val shade by animateFloatAsState(if (dim) 0.5f else 0f, tween(420), label = "dim")
    Box(
        Modifier.testTag("thumb").playDim().press(p).width(width).aspectRatio(16f / 9f).clip(Corners.Control).background(Palette.SurfaceHigh).pressClick(p, onClick = onPlay),
        contentAlignment = Alignment.Center,
    ) {
        FadeImage(url.replace("/t/p/w780/", "/t/p/w300/"), null, Modifier.fillMaxSize()) { SideEffect(onBroken) }
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = shade) }.border(1.dp, Color.White.copy(alpha = 0.12f), Corners.Control))
        Box(Modifier.size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
            Icon(AppIcons.PlayArrow, "Play", Modifier.size(16.dp), tint = Palette.Text)
        }
    }
}

/** The open episode's picture, wide like the TV, its light on the page when it's the next one. Plays it, once it's out. */
@Composable
private fun EpisodePicture(url: String, light: Color, glow: Boolean, plays: Boolean, onBroken: () -> Unit, onPlay: () -> Unit) {
    val p = rememberPress()
    Box(
        Modifier.testTag("picture").fillMaxWidth().then(if (plays) Modifier.press(p) else Modifier).drawBehind {
            if (glow) for (i in 1..8) {
                val out = (i * 2).dp.toPx()
                drawRoundRect(light, Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out), CornerRadius(16.dp.toPx() + out), alpha = 0.035f)
            }
        }.aspectRatio(16f / 9f).clip(Corners.Card).background(Palette.SurfaceHigh).then(if (plays) Modifier.pressClick(p, onClick = onPlay) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        FadeImage(url, null, Modifier.fillMaxSize()) { SideEffect(onBroken) }
        Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.14f), Corners.Card))
        if (plays) Box(Modifier.playDim().size(54.dp).clip(CircleShape).background(Palette.Text), contentAlignment = Alignment.Center) {
            Icon(AppIcons.PlayArrow, "Play", Modifier.size(26.dp), tint = Palette.Background)
        }
    }
}

/** A closed [EpisodeRow]'s skeleton: number, title and date lines, picture. */
@Composable
internal fun EpisodeRowSkeleton(modifier: Modifier = Modifier) {
    Row(modifier.padding(start = LineStart, end = 20.dp, bottom = 8.dp).fillMaxWidth().heightIn(min = RowHeight), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(NodeBox), contentAlignment = Alignment.Center) { Box(Modifier.size(NodeSize).skeleton(CircleShape)) }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            SkeletonLines(MaterialTheme.typography.bodyLarge, width = 0.7f)
            SkeletonLines(MaterialTheme.typography.bodySmall, width = 0.5f)
        }
        Box(Modifier.width(112.dp).aspectRatio(16f / 9f).skeleton(Corners.Control))
    }
}
