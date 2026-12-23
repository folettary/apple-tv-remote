package app.tvremote.ui

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.tvremote.devices.SavedTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One day of This week that has something, and what's out on it. */
internal class WeekDay(val date: LocalDate, val titles: List<SavedTitle>)

private val dayLong = DateTimeFormatter.ofPattern("EEEE")
private val dayShort = DateTimeFormatter.ofPattern("EEE")
private val dayDate = DateTimeFormatter.ofPattern("MMM d")

/** "Today", "Tomorrow", "Friday"; a week from today is "Next Fri", so it's never taken for today. */
internal fun dayName(d: LocalDate, today: LocalDate = LocalDate.now()): String = when (val n = ChronoUnit.DAYS.between(today, d)) {
    in Long.MIN_VALUE..0L -> "Today"
    1L -> "Tomorrow"
    in 2L..6L -> d.format(dayLong)
    7L -> "Next ${d.format(dayShort)}"
    else -> d.format(dayDate)
}

/** The same, as short as it gets, for large text and single posters: "Fri", "Dec 30". */
internal fun dayNameShort(d: LocalDate, today: LocalDate = LocalDate.now()): String = when (ChronoUnit.DAYS.between(today, d)) {
    in Long.MIN_VALUE..0L -> "Today"
    in 1L..6L -> d.format(dayShort)
    else -> d.format(dayDate)
}

/**
 * Where everything in This week sits and which day the light is on, in pixels, from how far the row
 * is swiped. Each day is as wide as its posters ([counts]) and comes to rest where you'd look for
 * it: the first at the left, the last at the right, the rest in between.
 */
internal class WeekPlan(counts: List<Int>, val card: Int, val gap: Int, private val dayGap: Int, val pad: Int, private val view: Int, step: Int) {
    val days = counts.size
    val width = counts.map { it * card + (it - 1) * gap }
    /** Each day's left edge, before any swiping. */
    val left = width.runningFold(0) { x, w -> x + w + dayGap }.dropLast(1)
    private val all = left.last() + width.last() + 2 * pad
    /** Every day is on the screen at once: nothing to swipe through, so every day is lit. */
    val fits = all <= view
    /** Room added at the end so there's always enough of a swipe to reach every day. */
    val extra = if (fits) 0 else max(0, 2 * step * (days - 1) - (all - view))
    private val most = if (fits) 0f else (all + extra - view).toFloat()

    /** How far the row is swiped when each day is at rest, and how much further a day wider than the screen goes. */
    val rest: List<Float>
    private val end: List<Float>

    init {
        val near = pad + card / 2f
        val r = FloatArray(days) { n ->
            val spot = lerp(near, view - near, if (days > 1) n / (days - 1f) else 0f)
            // All of it on the screen, when it can be.
            val whole = left[n] + width[n] + 2f * pad - view
            (if (whole > left[n]) left[n].toFloat() else (pad + left[n] + width[n] / 2f - spot).coerceIn(whole, left[n].toFloat())).coerceIn(0f, most)
        }
        // In order, with a real swipe between each, inside what the row can do.
        for (i in 1 until days) r[i] = max(r[i], r[i - 1] + step)
        var lim = most
        for (i in days - 1 downTo 0) { r[i] = min(r[i], lim); lim = r[i] - step }
        r[0] = 0f
        rest = r.toList()
        end = r.mapIndexed { n, x -> min(x + max(0, width[n] - view + 2 * pad), if (n + 1 < days) max(x, r[n + 1] - step) else most) }
    }

    /** The day in focus at [s], in between two while the light moves over. */
    fun focus(s: Float): Float {
        for (i in 1 until days) if (s <= rest[i]) return i - 1 + ((s - end[i - 1]) / (rest[i] - end[i - 1])).coerceIn(0f, 1f)
        return days - 1f
    }

    /** How lit day [n] is. */
    fun lit(n: Int, s: Float): Float = if (fits) 1f else (1f - abs(focus(s) - n)).coerceIn(0f, 1f)

    /** The light's two ends on the screen. The front runs ahead and the back catches up, so it stretches over like a drop. */
    fun light(s: Float): Pair<Float, Float> {
        val v = focus(s)
        val a = v.toInt().coerceIn(0, max(0, days - 2))
        val b = min(a + 1, days - 1)
        val f = v - a
        fun l(n: Int) = pad + left[n] - s
        return lerp(l(a), l(b), (f * 1.6f - 0.6f).coerceIn(0f, 1f)) to lerp(l(a) + width[a], l(b) + width[b], (f * 1.6f).coerceIn(0f, 1f))
    }

    /** Where the row settles when it's let go at [s]: on a day, or anywhere inside a day wider than the screen. */
    fun settle(s: Float): Float {
        if (fits) return 0f
        val n = focus(s).roundToInt()
        return s.coerceIn(rest[n], max(rest[n], end[n]))
    }

    /** Where a swipe from [from] that would glide to [to] comes to rest; a flick ([way]) always gets you to the next day. */
    fun land(from: Float, to: Float, way: Int): Float {
        val at = settle(to.coerceIn(0f, most))
        val n = focus(from).roundToInt()
        val inside = from >= rest[n] && from <= end[n] && end[n] > rest[n]
        if (way == 0 || inside || focus(at).roundToInt() != n || (at - from) * way > 0f) return at
        return rest[(n + way).coerceIn(0, days - 1)]
    }
}

/** How far the row is swiped. Reading it in a draw follows the finger without drawing the row's cards again. */
private fun LazyListState.swiped(plan: WeekPlan): Float =
    layoutInfo.visibleItemsInfo.firstOrNull()?.let { (plan.left.getOrElse(it.index) { 0 } - it.offset).toFloat() } ?: 0f

/** Glides like any row, but always comes to rest on a day. */
private class DayGlide(private val state: LazyListState, private val plan: WeekPlan, private val decay: DecayAnimationSpec<Float>, private val flick: Float) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        val from = state.swiped(plan)
        val way = if (abs(initialVelocity) < flick) 0 else if (initialVelocity > 0) 1 else -1
        val to = plan.land(from, from + decay.calculateTargetValue(0f, initialVelocity), way)
        if (abs(to - from) < 0.5f) return 0f
        var at = 0f
        // Only the speed that's going its way, so it never swings back first.
        val speed = if (initialVelocity * (to - from) > 0f) initialVelocity else 0f
        AnimationState(0f, speed).animateTo(to - from, spring(stiffness = Spring.StiffnessLow, visibilityThreshold = 0.5f)) {
            scrollBy(value - at)
            at = value
        }
        return 0f
    }
}

/**
 * This week, a day at a time. Each day's name sits on its own posters, with a dim track from there to
 * the last of them; the day in focus is lit by a line of light on that track, which slides on to the
 * next day as you swipe. The line takes each poster's color above that poster. Days with
 * nothing on take no room. [card] draws a title, given how lit it is.
 */
@Composable
internal fun WeekRow(
    days: List<WeekDay>, cardWidth: (Dp) -> Dp, spots: UnfoldSpots,
    card: @Composable (SavedTitle, () -> Float, Modifier) -> Unit,
) {
    val colors = days.flatMap { it.titles }.map { t -> litLine(rememberPosterLight(t.poster)) }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = cardWidth(maxWidth)
        val counts = days.map { it.titles.size }
        val plan = remember(counts, width, maxWidth, density) {
            with(density) { WeekPlan(counts, width.roundToPx(), StripGap.roundToPx(), DaysApart.roundToPx(), 20.dp.roundToPx(), (maxWidth + 40.dp).roundToPx(), 24.dp.roundToPx()) }
        }
        val state = rememberLazyListState()
        val decay = rememberSplineBasedDecay<Float>()
        val glide = remember(plan, decay) { DayGlide(state, plan, decay, with(density) { 200.dp.toPx() }) }
        fun go(n: Int) = scope.launch { state.animateScrollBy(plan.rest[n] - state.swiped(plan), tween(520, easing = Motion.Glide)) }

        // Stopped mid-way (a finger laid on it, a title gone from the row): on to the nearest day.
        var held by remember { mutableStateOf(false) }
        LaunchedEffect(plan) {
            snapshotFlow { state.isScrollInProgress || held }.collect { busy ->
                if (busy) return@collect
                delay(180)
                val s = state.swiped(plan)
                if (state.isScrollInProgress || held || abs(plan.settle(s) - s) < 1.5f) return@collect
                try { state.animateScrollBy(plan.settle(s) - s, spring(stiffness = Spring.StiffnessLow)) } catch (_: CancellationException) { ensureActive() }
            }
        }

        // Names: every day's in full, or every day's short, whichever fits the narrowest.
        val measurer = rememberTextMeasurer()
        val (names, size) = remember(days.map { it.date }, plan, density) {
            // Each leaves room for some light beside it.
            val light = with(density) { (DayGap + DayLight).roundToPx() }
            fun fits(l: List<String>, s: Float) = l.indices.all { measurer.measure(l[it], DayWords.copy(fontSize = s.sp), softWrap = false, maxLines = 1).size.width + light <= plan.width[it] }
            val full = days.map { dayName(it.date) }
            val short = days.map { dayNameShort(it.date) }
            val sizes = generateSequence(DayWords.fontSize.value) { it - 0.5f }
            listOf(full to 13.5f, short to 13.5f, short to 7f).firstNotNullOfOrNull { (l, least) -> sizes.takeWhile { it >= least }.firstOrNull { fits(l, it) }?.let { l to it } } ?: (short to 7f)
        }
        val nameHeight = lineHeightOf(DayWords)
        val nameWidth = remember(names, size, density) { names.map { measurer.measure(it, DayWords.copy(fontSize = size.sp), softWrap = false, maxLines = 1).size.width } }
        // A day wider than the screen keeps its name in sight while you're in it.
        fun shift(n: Int): Float = (state.swiped(plan) - plan.left.getOrElse(n) { 0 }).coerceIn(0f, max(0f, plan.width.getOrElse(n) { 0 } - nameWidth.getOrElse(n) { 0 } - with(density) { (DayGap + DayLight).toPx() }))

        LazyRow(
            Modifier.requiredWidth(maxWidth + 40.dp).pageRow(state, glide).testTag("strip:thisWeekRow")
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        held = true
                        try { while (awaitPointerEvent(PointerEventPass.Final).changes.any { it.pressed }) Unit } finally { held = false }
                    }
                },
            state = state, userScrollEnabled = false, // pageRow moves it
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp + with(density) { plan.extra.toDp() }),
            horizontalArrangement = Arrangement.spacedBy(DaysApart),
        ) {
            itemsIndexed(days, key = { _, d -> d.date.toEpochDay() }) { n, day ->
                val lit = { if (n < plan.days) plan.lit(n, state.swiped(plan)) else 0f }
                Column(Modifier.width(with(density) { plan.width.getOrElse(n) { plan.card }.toDp() }).testTag("day:${day.date}")) {
                    Column(
                        Modifier.fillMaxWidth().then(
                            // The light's own feedback is enough: no ripple across the row.
                            if (plan.fits) Modifier else Modifier.clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Go to ${names[n]}") { Haptics.tick(); go(n) },
                        ),
                    ) {
                        Box(Modifier.fillMaxWidth().height(nameHeight).drawBehind {
                            val x = shift(n) + nameWidth.getOrElse(n) { 0 } + DayGap.toPx()
                            val h = LineHeight.toPx()
                            drawRoundRect(Color.White.copy(alpha = 0.11f), Offset(x, (this.size.height - h) / 2), Size((this.size.width - x).coerceAtLeast(0f), h), CornerRadius(h / 2))
                        }, contentAlignment = Alignment.CenterStart) { BasicText(
                            names[n], maxLines = 1, softWrap = false, style = DayWords.copy(fontSize = size.sp),
                            color = { lerp(DayDim, Color.White, lit()) },
                            modifier = Modifier.graphicsLayer { translationX = shift(n) }.semantics { heading() },
                        ) }
                        Spacer(Modifier.height(DayBottom))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(StripGap)) {
                        day.titles.forEach { t ->
                            androidx.compose.runtime.key(t.id) {
                                WarmWhenShown(t.id, t.isSeries)
                                Box(spots.card("thisWeekRow:${t.id}")) { card(t, lit, Modifier.width(width)) }
                            }
                        }
                    }
                }
            }
        }

        // The light itself, over the row: painted by position, so each part has the color of the
        // poster right under it and the colors run together where posters meet. It shares its line
        // with the days' names, so it only shows beside them: it goes out at the end of one day and
        // comes on again after the next one's name.
        Canvas(Modifier.requiredWidth(maxWidth + 40.dp).height(nameHeight)) {
            val s = state.swiped(plan)
            val y = this.size.height / 2
            var at = 0
            val inset = plan.card * 0.27f
            val stops = counts.flatMapIndexed { n, c -> (0 until c).flatMap { i ->
                val x = plan.pad + plan.left[n] + i * (plan.card + plan.gap) - s
                val color = colors[at++]
                listOf(x + inset to color, x + plan.card - inset to color)
            } }
            val from = stops.first().first
            val far = stops.last().first
            val paint = Brush.horizontalGradient(*stops.map { (x, c) -> (x - from) / (far - from) to c }.toTypedArray(), startX = from, endX = far)
            val (l, r) = if (plan.fits) 0f to this.size.width else plan.light(s)
            counts.indices.forEach { n ->
                val x = plan.pad + plan.left[n] - s
                val a = max(l, x + shift(n) + nameWidth.getOrElse(n) { 0 } + DayGap.toPx()).coerceAtLeast(-40f)
                val b = min(r, x + plan.width[n]).coerceAtMost(this.size.width + 40f)
                // A bit of light as it comes on or goes out is faint, never a bright dot.
                glowLine(paint, a, b, y, ((b - a) / DayLight.toPx()).coerceIn(0f, 1f))
            }
        }
    }
}

/** Between one day's posters and the next day's: clearly more than between posters, and enough for the light's glow. */
private val DaysApart = 16.dp

private val DayDim = Color(0xFF85858F)

/** The room above This week's posters: the day's name with its light, and the space under them. */
@Composable
internal fun weekHeadHeight(): Dp = lineHeightOf(DayWords) + DayBottom
