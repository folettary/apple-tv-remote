package app.tvremote.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/** A letter on its way from the field to the TV: which one it is, and how far along. */
internal class Letter(val at: Int, val text: String) { val way = Animatable(0f) }

/** The part of [old] that [new] still starts with. */
internal fun keptOf(old: String, new: String): Int = old.commonPrefixWith(new).length

/** At most this many letters fly for one change (a pasted title lands the rest at once). */
private const val Flock = 14

/** What's been typed, and the letters of it still in the air. */
internal class Typing(private val scope: CoroutineScope, private val fly: Boolean) {
    var text by mutableStateOf("")
        private set
    val flying = mutableStateListOf<Letter>()

    fun type(now: String) {
        val kept = keptOf(text, now)
        flying.removeAll { it.at >= kept }
        text = now
        if (!fly) return
        val first = maxOf(kept, now.length - Flock)
        for (i in first until now.length) {
            if (now[i].isWhitespace()) continue
            val l = Letter(i, now[i].toString())
            flying += l
            scope.launch {
                delay((i - first) * 26L)
                l.way.animateTo(1f, tween(430, easing = FastOutSlowInEasing))
                flying.remove(l)
            }
        }
    }
}

/**
 * Typing into the TV's search box from the phone: one field and Send. Each letter you type lifts
 * off the field and lands in the search box of a small TV above it; Send lights that TV up as the
 * words go to the real one. With very large text the dialog is just the field.
 */
@Composable
internal fun TypeDialog(title: String, hint: String, onSend: (String) -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val withTv = LocalDensity.current.fontScale < 1.6f
    val lively = rememberMotionOn() && withTv
    val typing = remember { Typing(scope, lively) }
    var sent by remember { mutableStateOf(false) }
    fun send() {
        if (typing.text.isBlank() || sent) return
        sent = true
        onSend(typing.text)
        if (lively) scope.launch { delay(520); onClose() } else onClose()
    }
    AppDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            LetterFlights(typing, sent, withTv) { spot ->
                Text(hint, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                Box(spot) { AppTextField(typing.text, { if (!sent) typing.type(it) }, placeholder = "Search", autoFocus = true, onDone = { send() }) }
            }
        },
        confirmButton = { AppButton(style = ButtonStyle.Primary, enabled = typing.text.isNotBlank() && !sent, onClick = { send() }) { Text("Send") } },
        dismissButton = { AppButton(style = ButtonStyle.Quiet, enabled = !sent, onClick = onClose) { Text("Cancel") } },
    )
}

/** The little TV over [field], and the letters in the air between them. */
@Composable
internal fun LetterFlights(typing: Typing, sent: Boolean, withTv: Boolean, field: @Composable (Modifier) -> Unit) {
    val text = typing.text
    val flying = typing.flying
    val root = remember { arrayOfNulls<LayoutCoordinates>(1) }
    var tv by remember { mutableStateOf(Rect.Zero) }
    var from by remember { mutableStateOf(Rect.Zero) }
    fun place(c: LayoutCoordinates): Rect = root[0]?.takeIf { it.isAttached && c.isAttached }?.localBoundingBoxOf(c, clipBounds = false) ?: Rect.Zero
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val density = LocalDensity.current
    val plain = remember(density) { Density(density.density, 1f) }
    val typedStyle = MaterialTheme.typography.bodyLarge
    val onTv = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium)
    val lit by animateFloatAsState(if (sent) 1f else 0f, tween(220), label = "sent")
    Column(
        Modifier.fillMaxWidth().onGloballyPositioned { root[0] = it }.drawWithContent {
            drawContent()
            if (tv.isEmpty || from.isEmpty) return@drawWithContent
            val box = searchBox(tv)
            fun before(n: Int, style: TextStyle, d: Density) = if (n <= 0) 0f else measurer.measure(text.take(n), style, softWrap = false, maxLines = 1, density = d).size.width.toFloat()
            flying.forEach { l ->
                if (l.at >= text.length || l.way.value <= 0f) return@forEach
                val k = l.way.value
                val start = Offset(from.left + 14.dp.toPx() + before(l.at, typedStyle, density).coerceAtMost(from.width - 40.dp.toPx()), from.center.y)
                val end = Offset(box.left + 24.dp.toPx() + before(l.at, onTv, plain).coerceAtMost(box.width - 34.dp.toPx()), box.center.y)
                // Up and over, leaning out to the side of the row it left.
                val side = (if (l.at % 2 == 0) 1f else -1f) * 18.dp.toPx()
                val p = Offset(lerp(start.x, end.x, k) + side * sin(k * PI.toFloat()), lerp(start.y, end.y, k) - 26.dp.toPx() * sin(k * PI.toFloat()))
                val glyph = measurer.measure(l.text, TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Bold), density = plain)
                val size = lerp(1.5f, 0.72f, k)
                drawCircle(Brush.radialGradient(listOf(Palette.Accent.copy(alpha = 0.55f * sin(k * PI.toFloat())), Color.Transparent), p, 18.dp.toPx()), 18.dp.toPx(), p)
                withTransform({ translate(p.x - glyph.size.width / 2f, p.y - glyph.size.height / 2f); rotate(side / density.density * 0.9f * sin(k * PI.toFloat()), Offset(glyph.size.width / 2f, glyph.size.height / 2f)); scale(size, size, Offset(glyph.size.width / 2f, glyph.size.height / 2f)) }) {
                    drawText(glyph, Color.White)
                }
            }
        },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (withTv) Box(
            Modifier.align(Alignment.CenterHorizontally).size(width = 176.dp, height = 108.dp).onGloballyPositioned { tv = place(it) }.testTag("typing-tv").clearAndSetSemantics { }
                .drawBehind {
                    val r = Rect(Offset.Zero, size)
                    val screen = Size(size.width, size.height - 9.dp.toPx())
                    // Its glow on the wall once the words are on their way.
                    if (lit > 0f) drawCircle(Brush.radialGradient(listOf(Palette.Accent.copy(alpha = 0.5f * lit), Color.Transparent), r.center, size.width * 0.75f), size.width * 0.75f, r.center)
                    drawRoundRect(Color(0xFF3A3A44), Offset(size.width * 0.3f, size.height - 3.dp.toPx()), Size(size.width * 0.4f, 3.dp.toPx()), CornerRadius(2.dp.toPx()))
                    drawRect(Color(0xFF3A3A44), Offset(size.width / 2 - 5.dp.toPx(), screen.height), Size(10.dp.toPx(), 7.dp.toPx()))
                    val round = CornerRadius(8.dp.toPx())
                    drawRoundRect(Brush.verticalGradient(listOf(lerp(Color(0xFF1B2036), Color(0xFF2C55B8), lit), lerp(Color(0xFF10131F), Color(0xFF15265C), lit))), Offset.Zero, screen, round)
                    drawRoundRect(Color(0xFF4A4A56), Offset.Zero, screen, round, style = Stroke(1.5.dp.toPx()))
                    val b = searchBox(r)
                    drawRoundRect(Color.White.copy(alpha = 0.13f + 0.12f * lit), b.topLeft, b.size, CornerRadius(b.height / 2))
                    val lens = Offset(b.left + 13.dp.toPx(), b.center.y - 1.dp.toPx())
                    drawCircle(Color.White.copy(alpha = 0.7f), 3.5.dp.toPx(), lens, style = Stroke(1.4.dp.toPx()))
                    drawLine(Color.White.copy(alpha = 0.7f), lens + Offset(2.6.dp.toPx(), 2.6.dp.toPx()), lens + Offset(5.5.dp.toPx(), 5.5.dp.toPx()), 1.4.dp.toPx())
                    // A shelf of results waiting under the box.
                    repeat(4) { i ->
                        val w = (b.width - 18.dp.toPx()) / 4
                        drawRoundRect(Color.White.copy(alpha = 0.07f + 0.2f * lit), Offset(b.left + i * (w + 6.dp.toPx()), b.bottom + 10.dp.toPx()), Size(w, screen.height - b.bottom - 20.dp.toPx()), CornerRadius(3.dp.toPx()))
                    }
                    // What has landed so far; a long search shows its end, like a real box.
                    val landed = text.take(flying.minOfOrNull { it.at } ?: text.length)
                    if (landed.isNotEmpty()) {
                        val t = measurer.measure(landed, onTv, softWrap = false, maxLines = 1, density = plain)
                        val room = b.width - 34.dp.toPx()
                        clipRect(b.left + 23.dp.toPx(), b.top, b.left + 25.dp.toPx() + room, b.bottom) {
                            drawText(t, Color.White, Offset(b.left + 24.dp.toPx() - (t.size.width - room).coerceAtLeast(0f), b.center.y - t.size.height / 2f))
                        }
                    }
                },
        )
        field(Modifier.onGloballyPositioned { from = place(it) })
    }
}

/** The search box on the small TV at [tv]. */
private fun Density.searchBox(tv: Rect) = Rect(tv.left + 14.dp.toPx(), tv.top + 14.dp.toPx(), tv.right - 14.dp.toPx(), tv.top + 40.dp.toPx())
