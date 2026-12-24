package app.tvremote.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SweepGradientShader
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.tvremote.core.search.WatchOption
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.min
import kotlin.random.Random
import kotlinx.coroutines.delay

/*
 * My List's lights. Every section keeps its plain posters and adds one small light that says what
 * the section is about, in the poster's own color:
 *
 *  - Continue watching: a ring around the card that fills as you watch and fades out at both
 *    ends, with the next episode's date in a break at its bottom when there's one on the way.
 *  - This week: a line of light over the day you're looking at (WeekRow.kt).
 *  - Start watching: still in its wrap, which catches the light as the page moves.
 *  - Shuffles: a light that can't sit still between a mix's shows (MixMaker.kt).
 *  - Coming up: sunrise. Light climbs from behind the card, and is all around it on the day.
 *    A movie coming to theaters is lit from above instead, by the projector: that's not a day you can
 *    watch it at home.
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
    /** Coming up behind the poster: [near] is 0 for no date yet, 1 on the day. */
    class Sunrise(val near: Float) : ListLight
    /** Coming to theaters: white light from above, [near] as for [Sunrise]. */
    class Projector(val near: Float) : ListLight
    data object None : ListLight
}

/** How far up a Coming up title's sun is [days] before the date: barely at 80 days or more, all the way on the day. */
internal fun sunAt(days: Long): Float = (1f - days / 80f).coerceIn(0.03f, 1f)

/** "14 days", "1 day", and past three months "5 mo", so it always fits beside the date. */
internal fun daysLeft(days: Long): String = when {
    days <= 0L -> "Out now"
    days == 1L -> "1 day"
    days < 100L -> "$days days"
    else -> "${(days + 15) / 30} mo"
}

/**
 * A poster in one of My List's sections: the card with the section's [light], and on its strip
 * ([PosterCard]) one line: [left], [right] in a quieter color, the $ and its apps. A section whose cards have
 * a second part passes [pair], so every card in it is the same height.
 */
@Composable
internal fun LitCard(
    poster: String?, title: String, light: ListLight,
    left: String, right: String? = null, pair: Boolean = false,
    leftShort: String = left, rightShort: String? = null,
    /** What [right] means, for a screen reader, when the word alone doesn't say. */
    rightSays: String? = null,
    /** When the next episode is out, in the break at the ring's bottom ("Mon"), and its shorter form. */
    next: String? = null, nextShort: String? = null,
    apps: List<WatchOption> = emptyList(),
    paid: Boolean = false,
    /** [left] or [right] is about paying ("Rent now"), so it's gold ([PosterLine]). */
    gold: Boolean = false, rightGold: Boolean = false,
    /** Its date is the day it opens in theaters: a projector where the app would be, and its light from above. */
    theaters: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val color by animateColorAsState(rememberPosterLight(poster), tween(260), label = "light")
    val focus = if (light is ListLight.Day) Modifier.graphicsLayer { alpha = 0.5f + 0.5f * light.amount() } else Modifier
    Column(modifier.then(focus).clickable(onClick = onClick)) {
        val lit = when (light) {
            is ListLight.Sunrise -> Modifier.sunrise(light.near) { color }
            is ListLight.Projector -> Modifier.projectorLight { 0.45f + 0.55f * light.near }
            else -> if (theaters) Modifier.projectorLight { 1f } else Modifier
        }
        // The ring's bottom runs through the middle of a line of words, so the date can sit in it, off the card.
        // Every card has that line, so a row's cards stay level.
        val dateLine = if (light is ListLight.Progress) lineHeightOf(NextWords) else 0.dp
        var broken by remember(next) { mutableStateOf(0) }
        Box(if (light is ListLight.Progress) Modifier.fillMaxWidth().progressRing(light.at, dateLine / 2, if (next != null) broken else 0) { color }.padding(RingRoom, RingRoom, RingRoom, dateLine) else Modifier.fillMaxWidth().then(lit)) {
            PosterCard(
                poster, title,
                onArt = when (light) {
                    ListLight.Wrap -> Modifier.wrapSheen()
                    is ListLight.Sunrise -> Modifier.beforeDawn(light.near)
                    else -> Modifier
                },
                edge = if (light == ListLight.Wrap) Modifier.wrapEdge() else Modifier,
                artModifier = if (light is ListLight.Day) Modifier.dayWash({ color }, light.amount) else Modifier,
                inRing = light is ListLight.Progress,
            ) {
                PosterLine(
                    left, short = leftShort, more = right, moreShort = rightShort, pair = pair, moreSays = rightSays,
                    apps = apps, gold = gold, moreGold = rightGold, theaters = theaters, paidKnown = paid, paid = if (paid) ({ PaidStamp(inFoot = true) }) else null,
                )
            }
            if (light is ListLight.Progress && next != null) BoxWithConstraints(Modifier.align(Alignment.BottomCenter).offset(y = dateLine)) {
                FitText(
                    next, Modifier.widthIn(max = maxWidth * 0.8f).onSizeChanged { broken = it.width }.semantics { contentDescription = "Next episode $next" },
                    style = NextWords, color = Palette.Text.copy(alpha = 0.85f), shorter = nextShort,
                )
            }
        }
    }
}

private val NextWords = CaptionStrong.copy(fontSize = 10.5.sp, lineHeight = 13.sp)

// ------------------------------------------------------------------------- the lights

/** How tall the line with the ring's bottom and the next date is. */
@Composable
internal fun ringDateHeight() = lineHeightOf(NextWords)

/** How thick every line of light is. */
internal val LineHeight = 4.dp

/** Room for the ring between the ring and the card in it. */
internal val RingRoom = 4.dp

/** How thick the ring is. */
private val RingLine = 2.5.dp

/** The lit part of a line, in a poster's [color]. */
internal fun litLine(color: Color) = lerp(color, Color.White, 0.22f)

/** How far a line's glow reaches, and how strong each step of it is: enough of them that it fades without edges. */
private const val HALO = 14
private val Halo = (0 until HALO).map { i -> 24f * (1f - i / HALO.toFloat()) to 0.008f + 0.033f * i / HALO }

/** A glowing line [from]..[to] with its middle at [y], painted with [paint] (a color, or a row of them), [lit] of the way on. [end] is how much of the glow goes on past its right end, for a line with words close after it. */
internal fun DrawScope.glowLine(paint: Brush, from: Float, to: Float, y: Float, lit: Float = 1f, end: Float = 1f) {
    if (to <= from || lit <= 0f) return
    val h = LineHeight.toPx()
    for ((reach, strength) in Halo) {
        val r = reach.dp.toPx() / 2f
        drawRoundRect(paint, Offset(from - r, y - h / 2 - r), Size(to - from + r + r * end, h + 2 * r), CornerRadius(h / 2 + r), alpha = strength * lit)
    }
    drawRoundRect(paint, Offset(from, y - h / 2), Size(to - from, h), CornerRadius(h / 2), alpha = lit)
    // Hotter along the middle, like a real tube.
    drawRoundRect(Color.White.copy(alpha = 0.38f * lit), Offset(from + 1.dp.toPx(), y - h / 6), Size((to - from - 2.dp.toPx()).coerceAtLeast(0f), h / 3), CornerRadius(h / 6))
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

/** How much of a line's glow the ring has: it's gone by the next card's ring, [StripGap] away. */
private const val RING_GLOW = 0.5f

/** How much of the way around each end of the ring takes to fade. */
private const val RING_FADE = 0.13f

/** 0 to 1, starting and ending gently. */
private fun ease(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

/** How lit a ring filled to [at] is, [f] of the way around: it comes on gently from the top and fades out toward [at]. */
internal fun ringLight(at: Float, f: Float): Float {
    val fade = min(RING_FADE, at * 0.45f)
    return min(ease(f / fade), ease((at - f) / fade))
}

/**
 * The ring around a card as a track, lit clockwise from the top center for [at] of the way, its
 * bottom [low] above this box's bottom edge, with a break [gap] pixels wide there for the date.
 */
private fun Modifier.progressRing(at: Float, low: Dp, gap: Int, color: () -> Color) = drawWithCache {
    val line = RingLine.toPx()
    val edge = Rect(line / 2, line / 2, size.width - line / 2, size.height - low.toPx())
    val r = Corners.Control.topStart.toPx(size, this) + RingRoom.toPx() - line / 2
    fun corner(x: Float, y: Float) = Rect(x, y, x + 2 * r, y + 2 * r)
    val ring = Path().apply {
        moveTo(edge.center.x, edge.top)
        arcTo(corner(edge.right - 2 * r, edge.top), -90f, 90f, false)
        arcTo(corner(edge.right - 2 * r, edge.bottom - 2 * r), 0f, 90f, false)
        arcTo(corner(edge.left, edge.bottom - 2 * r), 90f, 90f, false)
        arcTo(corner(edge.left, edge.top), 180f, 90f, false)
        close()
    }
    val measure = PathMeasure().apply { setPath(ring, false) }
    val shown = at.coerceIn(0.08f, 0.96f)
    // Light by the angle from the middle: a point every 1/200 of the way around.
    val steps = 200
    val half = if (gap > 0) gap / 2f + 3.dp.toPx() else 0f
    val angles = FloatArray(steps + 1)
    val open = FloatArray(steps + 1)
    for (n in 0..steps) {
        val p = measure.getPosition(measure.length * n / steps)
        angles[n] = when (n) { 0 -> 0f; steps -> 1f; else -> ((Math.toDegrees(atan2(p.x - edge.center.x, edge.center.y - p.y).toDouble()) + 360) % 360 / 360).toFloat() }
        open[n] = if (half == 0f || p.y < edge.bottom - 1f) 1f else ease((abs(p.x - edge.center.x) - half) / 5.dp.toPx())
    }
    fun around(c: Color, alpha: (Int) -> Float) = ShaderBrush(
        SweepGradientShader(edge.center, List(steps + 1) { c.copy(alpha = alpha(it) * open[it]) }, angles.toList())
            // A sweep starts at the right; the ring starts at the top.
            .apply { setLocalMatrix(android.graphics.Matrix().apply { setRotate(-90f, edge.center.x, edge.center.y) }) },
    )
    val track = around(Color.White) { 0.13f }
    val lit = around(litLine(color())) { ringLight(shown, it / steps.toFloat()) }
    onDrawBehind {
        drawPath(ring, track, style = Stroke(line))
        for ((reach, strength) in Halo) drawPath(ring, lit, alpha = strength, style = Stroke(line + reach.dp.toPx() * RING_GLOW))
        drawPath(ring, lit, style = Stroke(line))
    }
}

/** Where a sun [near] its day has come to on a poster [height] tall: below the first it's all light, above the second none. */
private fun skyline(near: Float, height: Float): Pair<Float, Float> {
    val up = near * 1.22f - 0.12f
    return height * (1f - (up - 0.08f)) to height * (1f - (up + 0.26f))
}

/** How far the sunrise reaches sideways, as a share of how far it reaches up and down. */
private const val SUN_SIDE = 0.6f

/** Light climbing from behind the poster, from its bottom edge to all the way around on the day. */
private fun Modifier.sunrise(near: Float, color: () -> Color) = drawWithCache {
    val c = litLine(color())
    val (all, none) = skyline(near, size.height)
    val sky = Brush.verticalGradient(listOf(c.copy(alpha = 0f), c.copy(alpha = 0.5f), c), startY = none, endY = all)
    val r = Corners.Control.topStart.toPx(size, this)
    onDrawBehind {
        if (near <= 0f) return@onDrawBehind
        fun glow(out: Float, side: Float, strength: Float) =
            drawRoundRect(sky, Offset(-side, -out), Size(size.width + 2 * side, size.height + 2 * out), CornerRadius(r + side, r + out), alpha = strength)
        // Sideways it stops short of the next poster in the row; there's more room above and below.
        for ((reach, strength) in Halo) (reach.dp.toPx() * 0.4f).let { glow(it, it * SUN_SIDE, strength * 2.4f) }
        glow(1.dp.toPx(), 1.dp.toPx(), 0.6f)
    }
}

/** The projector's light: cool white, never a poster's own color. */
internal val ProjectorLight = Color(0xFFCFE0FF)

/** Light falling on a card from above, the other way around from [sunrise]: gone before its strip. [strength] is read while drawing. */
internal fun Modifier.projectorLight(strength: () -> Float) = drawWithCache {
    val c = lerp(ProjectorLight, Color.White, 0.4f)
    val beam = Brush.verticalGradient(0f to c, 0.16f to c, 0.42f to c.copy(alpha = 0.4f), 0.66f to c.copy(alpha = 0f), startY = 0f, endY = size.height)
    val r = Corners.Control.topStart.toPx(size, this)
    onDrawBehind {
        val k = strength()
        if (k <= 0f) return@onDrawBehind
        fun glow(out: Float, side: Float, a: Float) =
            drawRoundRect(beam, Offset(-side, -out), Size(size.width + 2 * side, size.height + 2 * out), CornerRadius(r + side, r + out), alpha = (a * k).coerceAtMost(1f))
        for ((reach, a) in Halo) (reach.dp.toPx() * 0.4f).let { glow(it, it * SUN_SIDE, a * 2.4f) }
        glow(1.dp.toPx(), 1.dp.toPx(), 0.7f)
    }
}

/** The part of a poster the sun hasn't reached is still in the half dark, but always readable. */
private fun Modifier.beforeDawn(near: Float) = drawWithCache {
    val (all, none) = skyline(near, size.height)
    val dark = Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Black.copy(alpha = 0f)), startY = none, endY = all)
    onDrawWithContent { drawContent(); drawRect(dark) }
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
    }
}

/** The wrap's thin edge, around the poster and its strip together. */
private fun Modifier.wrapEdge() = drawWithContent {
    drawContent()
    drawRoundRect(Color.White.copy(alpha = 0.18f), cornerRadius = CornerRadius(12.dp.toPx()), style = Stroke(1.dp.toPx()))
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
            contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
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

/**
 * Space between posters side by side, everywhere. Small, so the posters are as big as they can be: a card
 * holds its own words, and every light here fades out before it gets to the next poster.
 */
internal val StripGap = 6.dp

/** In a section opened as a grid the cards stand on their own: This week's then say their day. */
internal val LocalInGrid = staticCompositionLocalOf { false }
