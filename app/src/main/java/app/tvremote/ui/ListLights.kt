package app.tvremote.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.tvremote.core.search.WatchOption
import kotlinx.coroutines.delay
import kotlin.random.Random

/*
 * My List's lights. Every section keeps its plain posters and adds one small light that says what
 * the section is about, in the poster's own color:
 *
 *  - Continue watching: a glowing line under the poster, as long as how far you are.
 *  - This week: a line of light over the day you're looking at (WeekRow.kt).
 *  - Start watching: still in its wrap, which catches the light as the page moves.
 *  - Shuffles: a light that can't sit still between a mix's shows (MixMaker.kt).
 *  - Coming up: a ring around the poster that closes on the day it's out.
 *  - Caught up & watched: lights off.
 *  - In theaters: in the projector's beam.
 *
 * The lights are drawn, never blurred, and nothing here runs while the page sits still, apart from
 * the shuffle light and the projector, which only move while they're on screen.
 */

/** The light on a [LitCard]. */
internal sealed interface ListLight {
    /** How far you are, 0 to 1. */
    class Progress(val at: Float) : ListLight
    /** Over the day in focus: how much of it this poster gets, 0 to 1. */
    class Day(val amount: () -> Float) : ListLight
    /** Still wrapped. */
    data object Wrap : ListLight
    /** Closes as the date nears: [closed] of the way around. */
    class Ring(val closed: Float) : ListLight
    data object None : ListLight
}

/** How much of a Coming up ring is lit [days] before the date: a sliver at 80 days or more, closed on the day. */
internal fun ringClosed(days: Long): Float = (1f - days / 80f).coerceIn(0.03f, 1f)

/** "14 days", "1 day", and past three months "5 mo", so it always fits beside the date. */
internal fun daysLeft(days: Long): String = when {
    days <= 0L -> "Out now"
    days == 1L -> "1 day"
    days < 100L -> "$days days"
    else -> "${(days + 15) / 30} mo"
}

/** Past this text size a card's two short captions stack instead of sitting side by side. */
private const val STACK_AT = 1.2f

/**
 * A poster in one of My List's lit sections: the art with its app on it, the section's [light],
 * and one line under it ([left], and [right] at the far end). A section whose cards have a right
 * side passes [pair], so every card in it is the same height.
 */
@Composable
internal fun LitCard(
    poster: String?, title: String, light: ListLight,
    left: String, right: String? = null, pair: Boolean = false,
    /** A short note on the poster's top corner: when the next episode is out. */
    flag: String? = null,
    corner: String? = null,
    apps: List<WatchOption> = emptyList(),
    paid: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val color by animateColorAsState(rememberPosterLight(poster), tween(260), label = "light")
    val focus = if (light is ListLight.Day) Modifier.graphicsLayer { alpha = 0.5f + 0.5f * light.amount() } else Modifier
    Column(modifier.then(focus).clickable(onClick = onClick)) {
        val lit = when (light) {
            is ListLight.Progress -> Modifier.glowUnder { color }
            is ListLight.Ring -> Modifier.closingRing(light.closed) { color }.padding(RingRoom)
            else -> Modifier
        }
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).then(lit)) {
            val over = when (light) {
                is ListLight.Day -> Modifier.dayWash({ color }, light.amount)
                ListLight.Wrap -> Modifier.wrapSheen()
                else -> Modifier
            }
            // Press and hold: the poster leans toward your finger and catches the light (pressTilt).
            Box(Modifier.fillMaxSize().pressTilt(Corners.Control).clip(Corners.Control).background(Palette.SurfaceHigh)) {
                PosterArt(poster, title, Modifier.fillMaxSize().then(over))
                if (flag != null) PosterFlag(flag.uppercase(), Modifier.align(Alignment.TopStart).padding(6.dp))
                if (corner != null) CornerRibbon(corner)
                AppsOnArt(apps, paid)
            }
        }
        if (light is ListLight.Progress) {
            Spacer(Modifier.height(TubeGap))
            Box(Modifier.fillMaxWidth().height(LineHeight).progressTube(light.at) { color })
        }
        Spacer(Modifier.height(7.dp))
        Captions(left, right, pair)
    }
}

/** The apps it's on (two at most) and the $ for rent or buy, on the poster's bottom right. */
@Composable
private fun BoxScope.AppsOnArt(apps: List<WatchOption>, paid: Boolean) {
    val shown = apps.distinctBy { it.serviceName }.take(2)
    if (shown.isEmpty() && !paid) return
    Row(Modifier.align(Alignment.BottomEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (paid) PaidStamp()
        shown.forEach { ServiceBadge(it, 22) }
    }
}

/** "NEW SHOW" across the poster's top corner. */
@Composable
internal fun BoxScope.CornerRibbon(text: String) {
    Box(Modifier.align(Alignment.TopEnd).fillMaxWidth(0.8f), contentAlignment = Alignment.TopEnd) {
        FitText(
            text, style = TagText, fontSize = 11.sp, color = Color.Black,
            modifier = Modifier.clip(RoundedCornerShape(bottomStart = 8.dp)).background(Palette.Amber).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/**
 * The line under a poster. Side by side at normal text sizes, stepping down a little when a long
 * pair needs it ("S22 E10" and "104 left" on a narrow phone); one under the other with large text.
 */
@Composable
private fun Captions(left: String, right: String?, pair: Boolean) {
    val stacked = LocalDensity.current.fontScale > STACK_AT
    if (!pair) {
        FitText(left, style = CaptionStrong, color = Palette.Text)
        return
    }
    if (stacked) {
        FitText(left, style = CaptionStrong, color = Palette.Text)
        FitText(right ?: " ", style = CaptionStrong, color = Palette.TextDim)
        return
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val size = remember(left, right, maxWidth, density) {
            val gap = with(density) { 5.dp.roundToPx() }
            fun wide(s: Float) = listOfNotNull(left, right).sumOf { measurer.measure(it, CaptionStrong.copy(fontSize = s.sp), softWrap = false, maxLines = 1).size.width + 1 } + gap
            generateSequence(CaptionStrong.fontSize.value) { it - 0.5f }.takeWhile { it >= 10f }.firstOrNull { wide(it) <= constraints.maxWidth } ?: 10f
        }
        // The line keeps its full height when its words are smaller, so a row's cards stay even.
        Text(" ", style = CaptionStrong, maxLines = 1)
        Row(Modifier.fillMaxWidth().align(Alignment.CenterStart)) {
            Text(left, style = CaptionStrong, fontSize = size.sp, color = Palette.Text, maxLines = 1, softWrap = false)
            Spacer(Modifier.weight(1f))
            if (right != null) Text(right, style = CaptionStrong, fontSize = size.sp, color = Palette.TextDim, maxLines = 1, softWrap = false)
        }
    }
}

// ------------------------------------------------------------------------- the lights

/** How thick every line of light is. */
internal val LineHeight = 4.dp
internal val TubeGap = 11.dp

/** Room for the ring between the card's edge and its poster. */
private val RingRoom = 5.dp

/** The lit part of a line, in a poster's [color]. */
internal fun litLine(color: Color) = lerp(color, Color.White, 0.22f)

/** How far a line's glow reaches, and how strong each step of it is: enough of them that it fades without edges. */
private const val HALO = 14
private val Halo = (0 until HALO).map { i -> 24f * (1f - i / HALO.toFloat()) to 0.012f + 0.05f * i / HALO }

/** A glowing line [from]..[to] with its middle at [y], painted with [paint] (a color, or a row of them), [lit] of the way on. */
internal fun DrawScope.glowLine(paint: Brush, from: Float, to: Float, y: Float, lit: Float = 1f) {
    if (to <= from || lit <= 0f) return
    val h = LineHeight.toPx()
    for ((reach, strength) in Halo) {
        val r = reach.dp.toPx() / 2f
        drawRoundRect(paint, Offset(from - r, y - h / 2 - r), Size(to - from + 2 * r, h + 2 * r), CornerRadius(h / 2 + r), alpha = strength * lit)
    }
    drawRoundRect(paint, Offset(from, y - h / 2), Size(to - from, h), CornerRadius(h / 2), alpha = lit)
    // Hotter along the middle, like a real tube.
    drawRoundRect(Color.White.copy(alpha = 0.38f * lit), Offset(from + 1.dp.toPx(), y - h / 6), Size((to - from - 2.dp.toPx()).coerceAtLeast(0f), h / 3), CornerRadius(h / 6))
}

private fun Modifier.progressTube(at: Float, color: () -> Color) = drawBehind {
    drawRoundRect(Color.White.copy(alpha = 0.12f), cornerRadius = CornerRadius(size.height / 2))
    // You've started it and there's some left, so it's never quite empty and never quite full.
    glowLine(SolidColor(litLine(color())), 0f, size.width * at.coerceIn(0.06f, 0.94f), size.height / 2)
}

/** A soft pool of the poster's color under it. */
private fun Modifier.glowUnder(color: () -> Color) = drawBehind {
    val c = color()
    val middle = Offset(size.width / 2, size.height)
    withTransform({ scale(1f, 0.22f, middle) }) {
        val r = size.width * 0.6f
        drawCircle(Brush.radialGradient(0.45f to c.copy(alpha = 0.5f), 1f to c.copy(alpha = 0f), center = middle, radius = r), r, middle)
    }
}

/** Light falling on the poster from the line above it. */
private fun Modifier.dayWash(color: () -> Color, amount: () -> Float) = drawWithContent {
    drawContent()
    val a = amount()
    if (a <= 0f) return@drawWithContent
    val c = color()
    drawRect(
        Brush.verticalGradient(0f to lerp(Color.White, c, 0.65f), 0.14f to c.copy(alpha = 0.55f), 0.44f to c.copy(alpha = 0f)),
        alpha = a, blendMode = BlendMode.Screen,
    )
}

/** The poster's edge as a track, lit clockwise from the top center: [closed] of the way around. */
private fun Modifier.closingRing(closed: Float, color: () -> Color) = drawWithCache {
    val line = 3.dp.toPx()
    val edge = Rect(Offset.Zero, size).deflate(line / 2)
    val r = Corners.Control.topStart.toPx(size, this) + RingRoom.toPx() - line / 2
    fun corner(x: Float, y: Float) = Rect(x, y, x + 2 * r, y + 2 * r)
    val whole = Path().apply {
        moveTo(edge.center.x, edge.top)
        arcTo(corner(edge.right - 2 * r, edge.top), -90f, 90f, false)
        arcTo(corner(edge.right - 2 * r, edge.bottom - 2 * r), 0f, 90f, false)
        arcTo(corner(edge.left, edge.bottom - 2 * r), 90f, 90f, false)
        arcTo(corner(edge.left, edge.top), 180f, 90f, false)
        close()
    }
    val lit = if (closed >= 1f) whole else Path().also { PathMeasure().apply { setPath(whole, false) }.let { m -> m.getSegment(0f, m.length * closed, it) } }
    onDrawBehind {
        drawPath(whole, Color.White.copy(alpha = 0.13f), style = Stroke(line))
        val c = litLine(color())
        for ((reach, strength) in Halo) drawPath(lit, c.copy(alpha = strength), style = Stroke(line + reach.dp.toPx() * 0.7f, cap = StrokeCap.Round))
        drawPath(lit, c, style = Stroke(line, cap = StrokeCap.Round))
    }
}

/**
 * Shrink wrap: a sheen across the art that slides as the poster moves on the screen, so it's the
 * page you're moving that catches the light. With "Remove animations" on it stays where it is.
 */
private fun Modifier.wrapSheen(): Modifier = composed {
    val moves = rememberMotionOn()
    var at by remember { mutableStateOf(Offset.Zero) }
    (if (moves) Modifier.onGloballyPositioned { at = it.positionInWindow() } else Modifier).drawWithContent {
        drawContent()
        // Once across the art for every 420dp it travels.
        val s = if (moves) ((at.x * 1.6f - at.y * 0.5f) / 420.dp.toPx()).mod(1f) else 0.42f
        val a = s * 1.9f
        if (a - 0.6f < 1.05f && a - 0.14f > -0.05f) {
            val dx = 0.927f
            val dy = 0.375f
            val across = size.width * dx + size.height * dy
            fun on(p: Float) = Offset(size.width / 2 + dx * across * (p - 0.5f), size.height / 2 + dy * across * (p - 0.5f))
            drawRect(
                Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0f), 0.22f to Color.White.copy(alpha = 0.08f), 0.48f to Color.White.copy(alpha = 0.52f),
                    0.61f to Color(0x40A9E5FF), 0.74f to Color(0x2EFFC4F0), 1f to Color(0x00FFC4F0),
                    start = on(a - 0.6f), end = on(a - 0.14f),
                ),
                blendMode = BlendMode.Screen,
            )
        }
        drawRoundRect(Color.White.copy(alpha = 0.18f), cornerRadius = CornerRadius(12.dp.toPx()), style = Stroke(1.dp.toPx()))
    }
}

/** Lights off: a poster you're done with sits in the dark, and lights up under your finger. */
internal fun Modifier.lightsOff(lit: () -> Float) = drawWithContent {
    drawContent()
    drawRect(Color.Black.copy(alpha = 0.58f * (1f - lit())))
}

// ------------------------------------------------------------------------- moving on its own

/**
 * Runs [step] again and again, [wait] ms apart, but only while the thing it moves is on the screen
 * and the app is open. Put the returned modifier on it. Nothing runs with "Remove animations" on.
 */
@Composable
internal fun whileSeen(key: Any?, wait: () -> Long, step: suspend () -> Unit): Modifier {
    if (!rememberMotionOn()) return Modifier
    val seen = remember { booleanArrayOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by rememberUpdatedState(step)
    LaunchedEffect(key) {
        while (true) {
            delay(wait())
            if (seen[0] && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) now()
        }
    }
    return Modifier.onGloballyPositioned { seen[0] = !it.boundsInWindow().isEmpty }
}

// ------------------------------------------------------------------------- In theaters

/** A movie that's only in theaters for now, in the projector's light. */
internal class TheaterMovie(val id: String, val title: String, val poster: String?, val since: String, val open: () -> Unit)

/** One movie fills the page's width; several are cards in a row you swipe. */
@Composable
internal fun TheatersRow(movies: List<TheaterMovie>) {
    if (movies.size == 1) return TheaterCard(movies[0], Modifier.fillMaxWidth())
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val row = rememberLazyListState()
        // Wide enough to read, with the next one showing.
        val card: Dp = maxWidth * 0.82f
        LazyRow(
            Modifier.requiredWidth(maxWidth + 40.dp).pageRow(row).testTag("strip:theaters"), state = row, userScrollEnabled = false,
            contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(StripGap),
        ) { items(movies, key = { it.id }) { TheaterCard(it, Modifier.animateItem().width(card)) } }
    }
}

@Composable
private fun TheaterCard(m: TheaterMovie, modifier: Modifier) {
    // The lamp flickers now and then, as they do.
    val lamp = remember { Animatable(1f) }
    val flicker = whileSeen(m.id, { Random.nextLong(3_000, 6_000) }) {
        lamp.animateTo(0.72f, tween(90)); lamp.animateTo(1f, tween(140)); lamp.animateTo(0.84f, tween(70)); lamp.animateTo(1f, tween(260))
    }
    Row(
        modifier.tactile(Corners.Card, onClick = m.open).background(Palette.Surface).then(flicker)
            .drawBehind {
                // Several beams, each a little narrower, so its edges are soft.
                for (n in 0 until 14) {
                    val k = n / 14f
                    val beam = Path().apply {
                        moveTo(size.width, size.height * (0.10f + 0.02f * k)); lineTo(size.width, size.height * (0.16f - 0.02f * k))
                        lineTo(0f, size.height * (1.15f - 0.42f * k)); lineTo(0f, size.height * (-0.12f + 0.42f * k)); close()
                    }
                    drawPath(beam, Brush.horizontalGradient(listOf(Color(0x02DFE9FF), Color(0x0ADFE9FF))), alpha = lamp.value)
                }
            }
            .heightIn(min = 132.dp).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.width(70.dp).aspectRatio(2f / 3f).drawBehind {
                val r = size.height * 0.75f
                drawCircle(Brush.radialGradient(0.3f to Color(0x66CFE0FF), 1f to Color(0x00CFE0FF), radius = r), r)
            }.clip(Corners.Small).background(Palette.SurfaceHigh),
        ) { PosterArt(m.poster, m.title, Modifier.fillMaxSize()) }
        Column(Modifier.weight(1f)) {
            WordText(m.title, style = CardTitle, color = Palette.Text)
            Spacer(Modifier.height(4.dp))
            Text(m.since, style = CaptionText.copy(fontSize = 13.sp), color = Palette.TextDim)
        }
    }
}

private val CardTitle = SectionTitle.copy(fontSize = 18.sp, lineHeight = 22.sp)

/** Space between posters in a swipe row: enough to tell one card's caption from the next one's. */
internal val StripGap = 10.dp

/** In a section opened as a grid the cards stand on their own: This week's then say their day. */
internal val LocalInGrid = staticCompositionLocalOf { false }
