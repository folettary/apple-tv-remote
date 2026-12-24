package app.tvremote.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.search.Holiday
import app.tvremote.core.search.SearchHit
import app.tvremote.devices.DeviceHub
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.cos

/** Draws with a [Pen], in dp. */
private inline fun DrawScope.inDp(pen: Pen, draw: Pen.() -> Unit) {
    val c = drawContext.canvas.nativeCanvas
    c.save(); c.scale(density, density)
    pen.c = c; pen.draw()
    c.restore()
}

@Composable
private fun rememberPen() = remember { Pen(android.graphics.Canvas()) }

/** A holiday on its button in the filter. */
@Composable
internal fun HolidayIcon(h: Holiday) {
    val pen = rememberPen()
    Canvas(Modifier.size(18.dp)) { inDp(pen) { if (h == Holiday.JULY_4) at(9f, 4.5f, 0.3f) { fan(30f) } else at(9f, 9f) { holidayThing(h, 0) } } }
}

/** The line under a holiday's word: a cord that dips a little, with its things hung along it. */
internal fun Modifier.holidayLine(h: Holiday, open: Boolean): Modifier = composed {
    val pen = rememberPen()
    val cord = remember { android.graphics.Path() }
    val lit by androidx.compose.animation.core.animateFloatAsState(if (open) 1f else 0f, androidx.compose.animation.core.tween(220), label = "holidayLit")
    drawBehind {
        if (lit > 0f) glowLine(Brush.horizontalGradient(listOf(LineLight, Palette.Accent), 0f, size.width), 0f, size.width, size.height - 3.dp.toPx(), lit)
        inDp(pen) {
            val w = size.width / density
            val n = (w / 14).toInt().coerceAtLeast(4)
            at(0f, size.height / density - 6f) {
                cord.rewind(); cord.moveTo(0f, 0f); cord.quadTo(w / 2, 4f, w, 0f)
                outline(cord, holidayCord(h), 1.5f)
                for (i in 0 until n) { val t = (i + 0.5f) / n; at(w * t, 8 * t * (1 - t) + 3.2f, 0.62f) { holidayThing(h, i) } }
            }
        }
    }
}

/** "tomorrow", "in 5 days", "today"; null once the day itself has gone by. */
internal fun holidayWhen(h: Holiday, today: LocalDate): String? = when (val n = h.daysUntil(today)) {
    0 -> "today"
    1 -> "tomorrow"
    in 2..60 -> "in $n days"
    else -> null
}

/**
 * The holiday that's near, above everything else on Discover: its name and how soon it is, and a few
 * of its titles hung from its own decorations. [hits] is null while they load.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun HolidayShelf(hub: DeviceHub, holiday: Holiday, hits: List<SearchHit>?, today: LocalDate, moving: Boolean, onSeeAll: () -> Unit, onLongClick: (SearchHit) -> Unit, onOpen: (SearchHit) -> Unit) {
    val hanging = remember(holiday) { hangingFor(holiday) }
    val still = remember { mutableFloatStateOf(8f) }
    val time: FloatState = if (moving) rememberHouseTime() else still
    val pen = rememberPen()
    val row = rememberLazyListState()
    val count = hits?.size ?: 4
    val wide = count * PosterStep + 28f
    // The first item is as wide as the rest, so where the row is says how far everything has moved.
    fun scrolled(density: Float) = row.firstVisibleItemIndex * PosterStep * density + row.firstVisibleItemScrollOffset
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("holiday-shelf")) {
        Column(Modifier.requiredWidth(maxWidth + 40.dp)) {
            Row(
                Modifier.fillMaxWidth()
                    .drawBehind {
                        // July 4th's fireworks also go off up here, where there's open sky.
                        if (holiday == Holiday.JULY_4) inDp(pen) {
                            val t = time.floatValue
                            firework(232f, 14f, 27f, 0xff5b5b, 0xffd0c0, t, 0.2f); firework(188f, 26f, 18f, 0xffffff, 0xffe3a1, t, 1.4f); firework(284f, 24f, 21f, 0x5a9bff, 0xcfe2ff, t, 2.5f)
                        }
                    }
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // How soon goes on a line of its own when large text needs the room.
                FlowRow(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(holiday.label, Modifier.alignByBaseline(), style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.5.sp, letterSpacing = (-0.3).sp, fontWeight = FontWeight.Bold), color = Palette.Text, maxLines = 1)
                    holidayWhen(holiday, today)?.let { Text(it, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim, maxLines = 1) }
                }
                AppChip("See all", false, Modifier.semantics { contentDescription = "See all ${holiday.label} titles" }, compact = true) { onSeeAll() }
            }
            // Drawn in dp from the row's start, and moved along with it.
            Box(Modifier.fillMaxWidth().clipToBounds()) {
                @Composable
                fun Layer(tag: String, draw: DrawScope.() -> Unit) = Canvas(
                    Modifier.matchParentSize().graphicsLayer { translationX = -scrolled(density) }.testTag(tag),
                ) { drawContext.canvas.save(); drawContext.canvas.translate(0f, HeadRoom.dp.toPx()); draw(); drawContext.canvas.restore() }
                Layer("hanging") { inDp(pen) { hanging.stillBack(this, count, wide) } }
                Layer("hanging-back") { val t = time.floatValue; inDp(pen) { hanging.back(this, count, wide, t) } }
                // Discover is mostly for browsing: flicking to the shelf's end and once more stays here.
                LazyRow(
                    Modifier.fillMaxWidth().pageRow(row, keepsAll = true).testTag("strip:holiday"), state = row, userScrollEnabled = false,
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = (hanging.top + HeadRoom).dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy((PosterStep - PosterWide).dp),
                ) {
                    if (hits == null) items(count) { i -> Hung(hanging, i, still) { PosterCardSkeleton() } }
                    else itemsIndexed(hits, key = { _, it -> it.show.id }) { i, hit ->
                        val saved by hub.library.items.collectAsState()
                        val inList = remember(saved, hit.show.id) { hub.library.find(hit.show) != null }
                        WarmWhenShown(hit.show.id, hit.show.isSeries)
                        Hung(hanging, i, time) {
                            Column(Modifier.combinedClickable(onLongClick = { onLongClick(hit) }, onLongClickLabel = "More") { onOpen(hit) }) {
                                PosterCard(hit.show.poster, hit.show.title) { HitLine(hub, hit, inList) }
                            }
                        }
                    }
                }
                Layer("hanging-front") { inDp(pen) { hanging.stillFront(this, count, wide) } }
                Layer("hanging-moving") { val t = time.floatValue; inDp(pen) { hanging.front(this, count, wide, t) } }
            }
        }
    }
}

/** Room above what the posters hang from, for what sticks up. */
private const val HeadRoom = 10f

/** The [i]th poster on its cord, swaying a little from where it's tied. */
@Composable
private fun Hung(hanging: Hanging, i: Int, time: FloatState, poster: @Composable () -> Unit) {
    val pen = rememberPen()
    Box(
        Modifier.width(PosterWide.dp).then(if (!hanging.sways) Modifier else Modifier.graphicsLayer {
            // Tied 16 dp above its top edge.
            transformOrigin = TransformOrigin(0.5f, if (size.height > 0f) -16.dp.toPx() / size.height else 0f)
            rotationZ = -1.2f * cos((time.floatValue + rnd(i) * 7.6f) / 3.8f * PI).toFloat()
        }),
    ) {
        poster()
        Canvas(Modifier.align(Alignment.TopCenter).size(1.dp)) { inDp(pen) { at(0.5f, 0f) { hanging.cord(this, i) } } }
    }
}
