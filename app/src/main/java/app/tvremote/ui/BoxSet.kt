package app.tvremote.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/** One season on the shelf: its cover, and how much of what's out you've watched (null: not in My List). */
class SeasonBox(val number: Int, val art: String?, val out: Int, val watched: Int?) {
    /** How full its spine is. */
    val fill: Float get() = if (watched == null || out == 0) 0f else (watched.toFloat() / out).coerceIn(0f, 1f)

    /** The line under the shelf. */
    val note: String get() = when {
        out == 0 -> "Soon"
        watched == null || watched == 0 -> if (out == 1) "1 episode out" else "$out episodes out"
        watched >= out -> if (out == 1) "Watched" else "All $out watched"
        else -> "$watched of $out watched"
    }
}

// The shelf's measures, in dp. A box is a cover's shape, as deep as a stack of discs.
private const val FrontW = 122f
private const val BoxH = 183f
private const val Deep = 27f
private const val ShelfH = 214f
private const val Eye = 740f

/** From the box facing you to the first spine beside it, and from each spine to the next. */
private const val Beside = 81f
private const val SpineStep = 29f

/** Where box [d] places away from the middle stands: how far across, how far back, and how far it has turned (0 faces you). */
internal class BoxPose(val x: Float, val z: Float, val turn: Float)

internal fun boxPose(d: Float): BoxPose {
    val a = abs(d)
    val k = a.coerceAtMost(1f)
    val e = k * k * (3 - 2 * k)
    return BoxPose(sign(d) * (k * Beside + (a - 1f).coerceAtLeast(0f) * SpineStep), lerp(26f, -FrontW / 2, e), e * (Math.PI / 2).toFloat())
}

/** The season a tap at [x] dp from the middle lands on, with [at] in the middle. */
internal fun boxAt(x: Float, at: Int, count: Int): Int {
    if (abs(x) < Beside - Deep / 2) return at
    val steps = 1 + ((abs(x) - Beside) / SpineStep).roundToInt().coerceAtLeast(0)
    return (at + (if (x > 0) steps else -steps)).coerceIn(0, count - 1)
}

/** How far a finger moves (dp) to pass one season: a long show's shelf runs faster. */
internal fun dragPerSeason(count: Int): Float = when { count > 24 -> 22f; count > 12 -> 36f; else -> 66f }

/**
 * A show's seasons as a box set on a shelf. Slide along it (or flick, for a show with dozens) and
 * each season turns from its spine to its cover; tap a spine to bring that one out. The spines fill
 * up as you watch. [onPick] is told where the shelf comes to rest.
 */
@Composable
fun BoxSet(boxes: List<SeasonBox>, selected: Int, showArt: String?, title: String, onPick: (Int) -> Unit) {
    if (boxes.isEmpty()) return
    val here = boxes.indexOfFirst { it.number == selected }.coerceAtLeast(0)
    val pos = remember { Animatable(here.toFloat()) }
    val scope = rememberCoroutineScope()
    val motionOn = rememberMotionOn()
    val density = LocalDensity.current
    val pick by rememberUpdatedState(onPick)
    val list by rememberUpdatedState(boxes)
    val current by rememberUpdatedState(selected)
    // The shelf only ticks under your own finger.
    val touched = remember { booleanArrayOf(false) }
    val settle = spring<Float>(dampingRatio = 0.86f, stiffness = 210f)
    LaunchedEffect(here) {
        if (pos.targetValue.roundToInt() == here && pos.targetValue == here.toFloat()) return@LaunchedEffect
        if (motionOn) pos.animateTo(here.toFloat(), settle) else pos.snapTo(here.toFloat())
    }
    LaunchedEffect(Unit) { snapshotFlow { pos.value.roundToInt() }.drop(1).collect { if (touched[0]) Haptics.tick() } }
    fun settleOn(i: Int, velocity: Float = 0f) {
        val to = i.coerceIn(0, list.lastIndex)
        scope.launch { if (motionOn) pos.animateTo(to.toFloat(), settle, velocity) else pos.snapTo(to.toFloat()) }
        if (list[to].number != current) pick(list[to].number)
    }
    val front by remember { derivedStateOf { pos.value.roundToInt().coerceIn(0, list.lastIndex) } }
    val context = LocalContext.current
    LaunchedEffect(front, boxes.size) { Prefetch.images(context, (front - 3..front + 3).mapNotNull { list.getOrNull(it)?.art }, toMemory = true) }

    val shownBox = boxes[front.coerceIn(0, boxes.lastIndex)]
    val glow by animateColorAsState(rememberShowAccent(shownBox.art ?: showArt), tween(450), label = "seasonGlow")
    val width = remember { mutableFloatStateOf(0f) }
    val per = dragPerSeason(boxes.size)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().height((ShelfH).dp).testTag("shelf")
                .onSizeChanged { width.floatValue = it.width.toFloat() }
                .clearAndSetSemantics {
                    contentDescription = "Season ${shownBox.number}, ${shownBox.note}"
                    if (boxes.size > 1) {
                        progressBarRangeInfo = ProgressBarRangeInfo(front.toFloat(), 0f..boxes.lastIndex.toFloat(), (boxes.size - 2).coerceAtLeast(0))
                        setProgress { v -> settleOn(v.roundToInt()); true }
                    }
                }
                .draggable(
                    rememberDraggableState { dx ->
                        val next = (pos.value - dx / density.density / per).coerceIn(-0.3f, list.lastIndex + 0.3f)
                        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { pos.snapTo(next) }
                    },
                    Orientation.Horizontal,
                    enabled = boxes.size > 1,
                    onDragStarted = { touched[0] = true },
                    onDragStopped = { v ->
                        // A flick carries on past where you let go, by how hard it was.
                        val seasons = -v / density.density / per
                        settleOn((pos.value + seasons * 0.22f).roundToInt(), seasons.coerceIn(-30f, 30f))
                    },
                )
                .pointerInput(Unit) {
                    detectTapGestures { p ->
                        touched[0] = true
                        val at = pos.targetValue.roundToInt()
                        val to = boxAt((p.x - size.width / 2f) / density.density, at, list.size)
                        if (to != at) settleOn(to)
                    }
                }
                .drawBehind {
                    drawRect(
                        Brush.radialGradient(listOf(glow.copy(alpha = 0.34f), glow.copy(alpha = 0f)), Offset(size.width / 2, size.height * 0.5f), 150.dp.toPx()),
                        Offset(0f, -50.dp.toPx()), Size(size.width, size.height + 100.dp.toPx()),
                    )
                    plank()
                },
        ) {
            // Only the boxes near enough to show anything, however long the show.
            val near by remember { derivedStateOf { (pos.value.toInt() - 9).coerceAtLeast(0)..(pos.value.toInt() + 10).coerceAtMost(list.lastIndex) } }
            val spines = near.filter { it in boxes.indices }.map { i ->
                key(boxes[i].number) {
                    val accent = rememberShowAccent(boxes[i].art ?: showArt)
                    // Watching an episode raises the level, like pouring.
                    val fill = remember { Animatable(boxes[i].fill) }
                    LaunchedEffect(boxes[i].fill) { fill.animateTo(boxes[i].fill, tween(700, easing = Motion.Glide)) }
                    Spine(i, boxes[i], accent) { fill.value }
                }
            }
            val covers by remember { derivedStateOf { (pos.value.toInt() - 1).coerceAtLeast(0)..(pos.value.toInt() + 2).coerceAtMost(list.lastIndex) } }
            covers.filter { it in boxes.indices }.forEach { i ->
                key(boxes[i].number) {
                    Box(Modifier.size(FrontW.dp, BoxH.dp).drawWithContent { cover(boxPose(i - pos.value), width.floatValue) }) {
                        FadeImage(boxes[i].art ?: showArt, null, Modifier.fillMaxSize()) { CoverFallback(boxes[i].number, title) }
                    }
                }
            }
            val measurer = rememberTextMeasurer(cacheSize = 64)
            Box(Modifier.fillMaxSize().drawBehind { spines.forEach { spine(it, boxPose(it.index - pos.value), measurer) } })
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Season ${shownBox.number}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        )
        Text(shownBox.note, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, textAlign = TextAlign.Center)
    }
}

/** The shelf before the seasons are in: the same height, one cover shimmering in the middle. */
@Composable
fun BoxSetSkeleton(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(ShelfH.dp).drawBehind { plank() }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(FrontW.dp, BoxH.dp).skeleton(Corners.Tag))
        }
        Spacer(Modifier.height(8.dp))
        SkeletonLines(MaterialTheme.typography.titleMedium, Modifier.width(92.dp), lines = 1)
        SkeletonLines(MaterialTheme.typography.bodySmall, Modifier.width(110.dp), lines = 1)
    }
}

private class Spine(val index: Int, val box: SeasonBox, val color: Color, val fill: () -> Float)

/** A season with no cover of its own, and none for the show: its number on a dark cover. */
@Composable
private fun CoverFallback(number: Int, title: String) {
    val d = LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(LocalDensity provides Density(d.density, 1f)) {
        Column(
            Modifier.fillMaxSize().drawBehind { drawRect(Brush.linearGradient(listOf(Color(0xFF39436E), Color(0xFF161A30)))) }.padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        ) {
            Text("$number", fontSize = 54.sp, fontWeight = FontWeight.Bold, color = Color.White)
            FitText(title, fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f), modifier = Modifier.mayShorten())
        }
    }
}

/** A point of a box on the screen: [x], [y] and [z] dp from the shelf's middle, seen from [Eye] dp away. */
private fun DrawScope.seen(x: Float, y: Float, z: Float): Offset = seen(x, y, z, size.width)
private fun DrawScope.seen(x: Float, y: Float, z: Float, width: Float): Offset {
    val s = Eye / (Eye - z)
    return Offset(width / 2 + x * s * density, (ShelfH / 2 - 6f + y * s) * density)
}

/** The board the boxes stand on: its top running back into the shelf, and its front edge. */
private fun DrawScope.plank() {
    val floor = BoxH / 2 + 1f
    val back = seen(0f, floor, -FrontW - 24f).y
    val front = seen(0f, floor, 46f).y
    drawRect(Brush.verticalGradient(listOf(Color(0xFF17141A), Color(0xFF37303A)), back, front), Offset(0f, back), Size(size.width, front - back))
    drawRect(Color(0xFF574C56), Offset(0f, front), Size(size.width, 1.dp.toPx()))
    drawRect(Brush.verticalGradient(listOf(Color(0xFF443B45), Color(0xFF2A242C)), front, front + 8.dp.toPx()), Offset(0f, front + 1.dp.toPx()), Size(size.width, 7.dp.toPx()))
    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent), front + 8.dp.toPx(), front + 22.dp.toPx()), Offset(0f, front + 8.dp.toPx()), Size(size.width, 14.dp.toPx()))
}

/** Draws on one side of a box: [w] by [h] px of flat picture, bent to the four corners it has on screen. */
private inline fun DrawScope.onFace(w: Float, h: Float, tl: Offset, tr: Offset, br: Offset, bl: Offset, crossinline draw: DrawScope.() -> Unit) {
    val m = android.graphics.Matrix()
    if (!m.setPolyToPoly(floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h), 0, floatArrayOf(tl.x, tl.y, tr.x, tr.y, br.x, br.y, bl.x, bl.y), 0, 4)) return
    drawIntoCanvas { c ->
        c.nativeCanvas.save()
        c.nativeCanvas.concat(m)
        draw()
        c.nativeCanvas.restore()
    }
}

/** A box's cover, turned as far as [p] says; nothing once it faces away. */
private fun ContentDrawScope.cover(p: BoxPose, width: Float) {
    if (width <= 0f) return
    val c = cos(p.turn); val s = sin(p.turn)
    fun at(x: Float, y: Float) = seen(p.x + x * c + Deep / 2 * s, y, p.z - x * s + Deep / 2 * c, width)
    val tl = at(-FrontW / 2, -BoxH / 2); val tr = at(FrontW / 2, -BoxH / 2)
    if (tr.x - tl.x < 1f) return
    onFace(size.width, size.height, tl, tr, at(FrontW / 2, BoxH / 2), at(-FrontW / 2, BoxH / 2)) {
        // A box is solid from the start: its cover fades in on dark board, never on see-through glass.
        drawRect(Color(0xFF1C1B21))
        this@cover.drawContent()
        // Light along the hinge, and it darkens as it turns away.
        drawRect(Brush.horizontalGradient(0f to Color.White.copy(alpha = 0.28f), 0.05f to Color.White.copy(alpha = 0.04f), 0.09f to Color.Black.copy(alpha = 0.18f), 0.13f to Color.Transparent))
        drawRect(Color.Black.copy(alpha = 0.72f * s))
        drawRect(Color.White.copy(alpha = 0.16f), style = Stroke(1.dp.toPx()))
    }
}

/** A box's spine: the season's color, filled as far as you've watched, with its name down the side. */
private fun DrawScope.spine(b: Spine, p: BoxPose, measurer: TextMeasurer) {
    val c = cos(p.turn); val s = sin(p.turn)
    if (abs(p.x) * density > size.width / 2 + 40.dp.toPx()) return
    // The left side of the box: its far edge first.
    fun at(z: Float, y: Float) = seen(p.x - FrontW / 2 * c + z * s, y, p.z + FrontW / 2 * s + z * c)
    val tl = at(-Deep / 2, -BoxH / 2); val tr = at(Deep / 2, -BoxH / 2)
    if (tr.x - tl.x < 1f) return
    val w = Deep.dp.toPx(); val h = BoxH.dp.toPx()
    // The shadow it throws on the board.
    val foot = at(0f, BoxH / 2)
    drawOval(Color.Black.copy(alpha = 0.35f * s), Offset(foot.x - w * 0.62f, foot.y - 3.dp.toPx()), Size(w * 1.24f, 7.dp.toPx()))
    onFace(w, h, tl, tr, at(Deep / 2, BoxH / 2), at(-Deep / 2, BoxH / 2)) {
        val soon = b.box.out == 0
        val dark = lerp(b.color, Color(0xFF14141C), if (soon) 0.86f else 0.7f)
        val face = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, w, h, CornerRadius(2.5.dp.toPx()))) }
        drawPath(face, dark)
        val fill = b.fill()
        if (fill > 0f) {
            val top = h * (1f - fill)
            drawRect(lerp(b.color, Color(0xFF14141C), 0.22f), Offset(0f, top), Size(w, h - top))
            if (fill < 0.995f) drawRect(Color.White.copy(alpha = 0.7f), Offset(0f, top), Size(w, 1.5.dp.toPx()))
        }
        // Rounded like a spine: lit down the middle.
        drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.34f), 0.32f to Color.White.copy(alpha = 0.12f), 0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.34f), endX = w), size = Size(w, h))
        val plain = Density(density, 1f)
        val ink = Color.White.copy(alpha = if (soon) 0.6f else 0.95f)
        val name = measurer.measure("Season ${b.box.number}", TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), softWrap = false, maxLines = 1, density = plain)
        val top = 13.dp.toPx()
        withTransform({ translate(w / 2 + name.size.height / 2f, top); rotate(90f, Offset.Zero) }) { drawText(name, ink) }
        val num = measurer.measure("${b.box.number}", TextStyle(fontSize = if (b.box.number > 99) 10.sp else 14.sp, fontWeight = FontWeight.Bold), softWrap = false, maxLines = 1, density = plain)
        drawText(num, ink, Offset((w - num.size.width) / 2f, h - num.size.height - 8.dp.toPx()))
        drawPath(face, Color.White.copy(alpha = 0.15f), style = Stroke(1.dp.toPx()))
        drawRect(Color.Black.copy(alpha = 0.5f * (1f - s)), size = Size(w, h))
    }
}
