package app.tvremote.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/**
 * Dragging a progress bar to jump anywhere in a movie (Apple TV, which takes an exact time).
 * The bar goes to where you touch it, and nothing moves on the TV until you let go. Sliding the
 * finger up, away from the bar, slows it down for finer steps: on a phone one step of a two hour
 * movie is otherwise about 20 seconds. Let go where you started and nothing happens.
 */
internal class Scrub {
    /** Where the bar is being dragged to, or null when it isn't. */
    var at by mutableStateOf<Long?>(null)
    /** A finger is down on the bar (it may still turn out to be a tap or a swipe). */
    var held by mutableStateOf(false)
    /** How fast the bar follows the finger: 1, or less the further up the finger is. */
    var rate by mutableStateOf(1f)
    /** Where it was before the last big jump, for the way back. */
    var back by mutableStateOf<Long?>(null)

    /** The jump, once the finger lifts; remembers where it was when that's far away. */
    fun jump(from: Long, to: Long, seek: (Long) -> Unit) {
        if (to == from) return
        back = from.takeIf { abs(to - from) >= FAR_MS }
        seek(to)
    }

    companion object {
        const val FAR_MS = 60_000L
        const val BACK_FOR_MS = 12_000L
        /** Letting go this close to where it was playing (part of the length) stays there. */
        const val STAY = 0.015f
        /** Never quite the end, which would finish the movie or start the next episode. */
        const val END_GAP_MS = 5_000L
        /** A finger resting this long on the bar takes hold of it. Shorter than the pad's own hold. */
        const val GRAB_MS = 300L

        /** The rate for a finger [up] dp above where it took hold. */
        fun rateFor(up: Float): Float = when { up < 56f -> 1f; up < 120f -> 0.5f; up < 190f -> 0.25f; else -> 0.1f }

        /** [at], or [now] when it's too close to tell apart from not moving. Fine steps always count. */
        fun settle(at: Float, now: Long, dur: Long, rate: Float): Long =
            if (rate == 1f && abs(at - now) < dur * STAY) now
            else at.toLong().coerceIn(0L, (dur - END_GAP_MS).coerceAtLeast(0L))
    }
}

/** Takes horizontal drags (or a hold) for [scrub]; taps and vertical swipes pass through to what's under it. */
internal fun Modifier.scrubs(scrub: Scrub, pos: Long, dur: Long, onSeek: (Long) -> Unit): Modifier = composed {
    val now by rememberUpdatedState(pos)
    val seek by rememberUpdatedState(onSeek)
    pointerInput(scrub, dur) {
        awaitEachGesture {
            val down = awaitFirstDown()
            scrub.held = true
            try {
                var last = down.position
                // The same distance the pad waits for, and this sees each touch first, so a
                // sideways drag is always the bar's and any other swipe is still the TV's.
                val mine = withTimeoutOrNull(Scrub.GRAB_MS) {
                    var answer: Boolean? = null
                    while (answer == null) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        if (c == null || !c.pressed || c.isConsumed) { answer = false; continue }
                        val d = c.position - down.position
                        if (d.getDistance() > viewConfiguration.touchSlop) {
                            answer = abs(d.x) > abs(d.y)
                            if (answer) { c.consume(); last = c.position }
                        }
                    }
                    answer
                } ?: true
                if (!mine) return@awaitEachGesture
                val wide = size.width.toFloat().coerceAtLeast(1f)
                val from = now
                val top = last.y
                var at = (last.x / wide).coerceIn(0f, 1f) * dur
                scrub.rate = 1f
                scrub.back = null
                scrub.at = Scrub.settle(at, from, dur, 1f)
                Haptics.click()
                var felt = at.toLong() / STEP_MS
                while (true) {
                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (!c.pressed) {
                        c.consume()
                        val to = scrub.at ?: return@awaitEachGesture
                        Haptics.click()
                        scrub.jump(from, to, seek)
                        return@awaitEachGesture
                    }
                    val rate = Scrub.rateFor((top - c.position.y).toDp().value)
                    if (rate != scrub.rate) { scrub.rate = rate; Haptics.tick() }
                    at = (at + (c.position.x - last.x) / wide * dur * rate).coerceIn(0f, dur.toFloat())
                    last = c.position
                    c.consume()
                    scrub.at = Scrub.settle(at, from, dur, rate)
                    // A tick every five minutes, every one in fine steps.
                    val step = at.toLong() / (if (rate == 1f) STEP_MS else STEP_MS / 5)
                    if (step != felt) { felt = step; Haptics.tick() }
                }
            } finally {
                scrub.held = false
                scrub.at = null
                scrub.rate = 1f
            }
        }
    }.semantics {
        contentDescription = "Position"
        stateDescription = clockText(scrub.at ?: pos)
        progressBarRangeInfo = ProgressBarRangeInfo((pos.toFloat() / dur).coerceIn(0f, 1f), 0f..1f)
        setProgress { f -> scrub.jump(now, Scrub.settle(f * dur, now, dur, 0f), seek); true }
    }
}

private const val STEP_MS = 5 * 60_000L

/** The bar and its times: a handle to grab, growing while it's dragged. A mark stays where it's still playing. */
@Composable
internal fun ScrubBar(scrub: Scrub, pos: Long, dur: Long, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val at = scrub.at
    val shown = at ?: pos
    val thick by animateDpAsState(if (at != null) 8.dp else 4.dp, label = "scrubThick")
    val knob by animateDpAsState(if (at != null) 22.dp else 13.dp, Motion.pop(), label = "scrubKnob")
    Column(modifier.scrubs(scrub, pos, dur, onSeek).testTag("scrub-bar")) {
        Box(
            Modifier.fillMaxWidth().height(28.dp).drawBehind {
                val y = size.height / 2f
                val h = thick.toPx()
                fun x(ms: Long) = size.width * (ms.toFloat() / dur).coerceIn(0f, 1f)
                fun line(from: Float, to: Float, c: Color) = drawRoundRect(c, Offset(from, y - h / 2f), Size((to - from).coerceAtLeast(0f), h), CornerRadius(h / 2f))
                line(0f, size.width, Color.White.copy(alpha = 0.22f))
                line(0f, x(shown), Color.White)
                if (at != null && at != pos) drawCircle(if (at > pos) Color.Black.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.8f), 2.5.dp.toPx(), Offset(x(pos), y))
                val r = knob.toPx() / 2f
                drawCircle(Color.White, r, Offset(x(shown).coerceIn(r, size.width - r), y))
            },
        )
        Row {
            Text(clockText(shown), style = MaterialTheme.typography.labelSmall, color = Palette.Text.copy(alpha = 0.85f), modifier = Modifier.weight(1f))
            Text("-" + clockText((dur - shown).coerceAtLeast(0)), style = MaterialTheme.typography.labelSmall, color = Palette.Text.copy(alpha = 0.85f))
        }
    }
}

/** "+49 min", "-2 min", "+40 sec", or that letting go here changes nothing. */
internal fun jumpWords(from: Long, to: Long): String {
    val d = abs(to - from) / 1000
    if (d == 0L) return "Stay here"
    val sign = if (to > from) "+" else "-"
    val h = d / 3600; val m = d % 3600 / 60
    return sign + when { d < 60 -> "$d sec"; h == 0L -> "$m min"; m == 0L -> "$h hr"; else -> "$h hr $m min" }
}

/** While the bar is dragged: the time it's at, big enough to read past a thumb, and how far that is. */
@Composable
internal fun BoxScope.ScrubTime(scrub: Scrub, pos: Long) {
    var last by remember { mutableStateOf(0L) }
    scrub.at?.let { last = it }
    AnimatedVisibility(scrub.at != null, Modifier.align(Alignment.Center), enter = fadeIn(tween(120)), exit = fadeOut(tween(180))) {
        Column(Modifier.padding(bottom = 36.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                clockText(last), color = Palette.Text, maxLines = 1,
                style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum", letterSpacing = (-1).sp),
                modifier = Modifier.testTag("scrub-time"),
            )
            Text(jumpWords(pos, last), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Palette.Text.copy(alpha = 0.85f))
            Spacer(Modifier.height(6.dp))
            Text(
                when (scrub.rate) { 1f -> "Slide up for finer steps"; 0.5f -> "Fine steps"; 0.25f -> "Finer steps"; else -> "Finest steps" },
                style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
            )
        }
    }
}

/** For a few seconds after a big jump: a tap goes back to where it was. */
@Composable
internal fun ScrubBack(scrub: Scrub, onSeek: (Long) -> Unit) {
    val back = scrub.back
    var last by remember { mutableStateOf(0L) }
    if (back != null) last = back
    LaunchedEffect(back) { if (back != null) { kotlinx.coroutines.delay(Scrub.BACK_FOR_MS); scrub.back = null } }
    AnimatedVisibility(back != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
        Row(
            Modifier.padding(bottom = 10.dp).clip(Corners.Pill).background(Color.White.copy(alpha = 0.16f))
                .clickable { Haptics.click(); scrub.back?.let { scrub.back = null; onSeek(it) } }
                .padding(horizontal = 14.dp, vertical = 9.dp).testTag("scrub-back"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(AppIcons.Replay, null, tint = Palette.Text, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(7.dp))
            Text("Back to ${clockText(last)}", style = MaterialTheme.typography.labelLarge, color = Palette.Text)
        }
    }
}
