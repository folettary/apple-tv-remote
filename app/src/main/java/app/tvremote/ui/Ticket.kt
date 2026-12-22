package app.tvremote.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import app.tvremote.devices.MOVIE_KEY
import app.tvremote.devices.SavedTitle
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** How much of the ticket is the stub you tear off. */
private const val StubPart = 0.27f
private val TicketHeight = 132.dp

/** How far (dp) you pull the stub before the last fibres give. */
internal const val TearAt = 58f

/** The day a movie was marked watched, or null for one marked before the app kept it. */
internal fun seenDay(t: SavedTitle): LocalDate? =
    (t.seenAt ?: t.lastWatchedAt)?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }

private val stampDay = DateTimeFormatter.ofPattern("MMM d")
private val stampYear = DateTimeFormatter.ofPattern("MMM d, yyyy")
internal fun stampDate(d: LocalDate): String = d.format(if (d.year == LocalDate.now().year) stampDay else stampYear)

/** The same on a stub, where there's only room for the month once the year has turned ("Nov 30", "Dec 2025"). */
internal fun stubDate(d: LocalDate): String = d.format(if (d.year == LocalDate.now().year) stampDay else stubYear)
private val stubYear = DateTimeFormatter.ofPattern("MMM yyyy")

/** Your torn stubs, newest first, leaving out [except]. */
internal fun stubsOf(items: List<SavedTitle>, except: String): List<SavedTitle> =
    items.filter { !it.isSeries && MOVIE_KEY in it.watched && it.id != except }.sortedByDescending { it.seenAt ?: it.lastWatchedAt ?: 0L }

/**
 * A movie's ticket, in its poster's color. Tear the stub off once you've watched it (pull it, or
 * just tap): it's stamped with the day and the stub drops onto your pile. Tap a torn ticket to put
 * it back. Marks the same "watched" the button it replaces did.
 */
@Composable
fun MovieTicket(title: String, poster: String?, seen: Boolean, day: LocalDate?, stubs: List<SavedTitle>, modifier: Modifier = Modifier, onOpen: ((SavedTitle) -> Unit)? = null, onSeen: (Boolean) -> Unit) {
    val accent = LocalAccent.current
    val scope = rememberCoroutineScope()
    val motionOn = rememberMotionOn()
    val mark by rememberUpdatedState(onSeen)
    val isSeen by rememberUpdatedState(seen)
    // How far the stub is pulled (0..1), then how far it has flown, and how hard the stamp is down.
    val pull = remember { Animatable(0f) }
    val fly = remember { Animatable(if (seen) 1f else 0f) }
    val stamp = remember { Animatable(if (seen) 1f else 0f) }
    val kick = remember { Animatable(0f) }
    // Marked from somewhere else (or by the tear itself, which is already moving): follow it.
    LaunchedEffect(seen) {
        val to = if (seen) 1f else 0f
        if (fly.targetValue == to && stamp.targetValue == to) return@LaunchedEffect
        if (!motionOn) { fly.snapTo(to); stamp.snapTo(to); pull.snapTo(0f); return@LaunchedEffect }
        if (seen) coroutineScope {
            launch { fly.animateTo(1f, tween(720, easing = androidx.compose.animation.core.LinearEasing)); pull.snapTo(0f) }
            launch {
                kotlinx.coroutines.delay(330)
                Haptics.heavy()
                launch { kick.snapTo(1f); kick.animateTo(0f, spring(dampingRatio = 0.4f, stiffness = 500f)) }
                stamp.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 520f))
            }
        } else coroutineScope {
            launch { stamp.animateTo(0f, tween(180)) }
            launch { fly.animateTo(0f, tween(420, easing = Motion.Glide)); Haptics.tick() }
        }
    }
    fun tear() { Haptics.success(); mark(true) }
    fun toggle() { if (isSeen) { Haptics.tick(); mark(false) } else if (!motionOn) tear() else scope.launch { pull.animateTo(1f, tween(190)); if (!isSeen) tear() } }

    // A ticket is a picture: its print grows with the phone's text only as far as it fits.
    val d = LocalDensity.current
    val print = remember(d) { Density(d.density, d.fontScale.coerceIn(0.85f, 1.1f)) }
    val ink = Color(0xFF1D0F06)
    val paper = remember(accent) { Brush.linearGradient(listOf(lerp(accent, Color.White, 0.42f), lerp(accent, Color.White, 0.18f), lerp(accent, Color(0xFF2A1204), 0.08f))) }
    Column(modifier.fillMaxWidth()) {
        BoxWithConstraints(
            Modifier.zIndex(1f).fillMaxWidth().height(TicketHeight).testTag("ticket")
                .clearAndSetSemantics {
                    role = Role.Button
                    contentDescription = if (seen) "Watched" + (day?.let { " ${stampDate(it)}" } ?: "") else "Mark as watched"
                    onClick(if (seen) "Mark as not watched" else "Tear the ticket") { toggle(); true }
                }
                .pointerInput(Unit) {
                    val slop = 8.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val onStub = !isSeen && down.position.x > size.width * (1f - StubPart) - 14.dp.toPx()
                        var mine = false
                        var notch = 0
                        var done = false
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            val far = c.position - down.position
                            if (!c.pressed) {
                                // A plain tap works too: the stub tears by itself, or a torn ticket is made whole.
                                if (!mine && !c.isConsumed && far.getDistance() < slop) { c.consume(); toggle() }
                                break
                            }
                            // The page is scrolling: not ours.
                            if (!mine && c.isConsumed) break
                            // Out to the right (however slanted) is a tear; up and down stays the page's.
                            if (!mine && onStub && far.x > slop && far.x > kotlin.math.abs(far.y) * 0.6f) mine = true
                            if (!mine || done) { if (mine) c.consume(); continue }
                            c.consume()
                            val p = ((far.x + 0.7f * far.y.coerceAtLeast(0f)) / density / TearAt).coerceIn(0f, 1f)
                            scope.launch(start = CoroutineStart.UNDISPATCHED) { pull.snapTo(p) }
                            // Each fibre that goes is felt.
                            val n = (p * 10).toInt()
                            if (n != notch) { notch = n; Haptics.tick() }
                            if (p >= 1f) { done = true; tear() }
                        }
                        if (mine && !done) scope.launch { pull.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = 420f)) }
                    }
                },
        ) {
            val wide = maxWidth
            val stubWide = wide * StubPart
            CompositionLocalProvider(LocalDensity provides print) {
                // What's left in your hand.
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        val k = pull.value * (1f - fly.value)
                        rotationZ = -1.6f * k + 1.3f * kick.value
                        transformOrigin = TransformOrigin(0.3f, 1f)
                        shape = MainShape; clip = true
                    }.background(paper),
                ) {
                    Row(Modifier.fillMaxHeight().width(wide - stubWide).padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 12.dp)) {
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            Text("ADMIT ONE", fontSize = 10.sp, lineHeight = 13.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold, color = ink.copy(alpha = 0.62f), maxLines = 1)
                            Spacer(Modifier.height(3.dp))
                            TicketTitle(title, ink)
                            Spacer(Modifier.weight(1f))
                            Text(if (seen) "Tap to undo" else "Tear it once you've watched", fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, color = ink.copy(alpha = 0.72f), maxLines = 1, softWrap = false)
                        }
                    }
                }
                // The rubber stamp comes down hard.
                Box(
                    Modifier.width(wide - stubWide).fillMaxHeight().graphicsLayer {
                        alpha = (stamp.value * 3f).coerceIn(0f, 1f)
                        val s = lerp(2.1f, 1f, stamp.value)
                        scaleX = s; scaleY = s; rotationZ = -11f
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    val red = Color(0xFFA3140C)
                    Column(
                        Modifier.offset(x = 42.dp, y = 25.dp).border(3.dp, red, RoundedCornerShape(9.dp)).padding(horizontal = 12.dp, vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("WATCHED", fontSize = 19.sp, lineHeight = 22.sp, fontWeight = FontWeight.ExtraBold, color = red, maxLines = 1, softWrap = false)
                        if (day != null) Text(stampDate(day), fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, color = red, maxLines = 1, softWrap = false)
                    }
                }
                // The stub swings on the bottom of the seam, then flies down to the pile.
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        val f = fly.value
                        val p = pull.value
                        transformOrigin = TransformOrigin(1f - StubPart, 1f)
                        rotationZ = 17f * p * (1f - f) + 46f * f
                        translationX = (3.dp.toPx() * p) + (70f * f * (1f - f) * 2f - 90f * f * f) * density
                        // Up a little as it lets go, then down.
                        translationY = (-34f * f * 4f * (1f - f) + 210f * f * f) * density
                        alpha = if (f >= 1f) 0f else (1f - (f - 0.62f) / 0.38f).coerceIn(0f, 1f)
                        shape = StubShape; clip = true
                    }.background(paper),
                ) {
                    Column(
                        Modifier.align(Alignment.CenterEnd).width(stubWide).fillMaxHeight().padding(horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Text("ADMIT", fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold, color = ink.copy(alpha = 0.7f), maxLines = 1, softWrap = false)
                        Text("1", fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.ExtraBold, color = ink)
                        Text("HOME", fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold, color = ink.copy(alpha = 0.7f), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        AnimatedVisibility(seen, enter = UnfoldIn, exit = FoldOut) { StubPile(title, poster, day, stubs, fly.value, onOpen) }
    }
}

/** Up to two lines; a long title is set smaller rather than cut. */
@Composable
private fun TicketTitle(title: String, ink: Color) {
    val size = when { title.length > 44 -> 14; title.length > 24 -> 17; else -> 21 }
    WordText(
        title, style = MaterialTheme.typography.titleLarge.copy(fontSize = size.sp, lineHeight = (size * 1.18f).sp, fontWeight = FontWeight.Bold), color = ink,
        maxLines = if (size == 14) 3 else 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.mayShorten(),
    )
}

/** The stubs you've kept, this one on top: each movie's picture and the day you watched it. */
@Composable
private fun StubPile(title: String, poster: String?, day: LocalDate?, others: List<SavedTitle>, landed: Float, onOpen: ((SavedTitle) -> Unit)?) {
    Column(Modifier.padding(top = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Your stubs", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(8.dp))
            RollingCount(others.size + 1) { Text("$it", style = MaterialTheme.typography.titleMedium, color = Palette.TextDim) }
        }
        val drop = remember { Animatable(if (landed >= 1f) 1f else 0f) }
        LaunchedEffect(Unit) { if (drop.value < 1f) { kotlinx.coroutines.delay(470); drop.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 260f)) } }
        // Keeps its swipes to itself, and runs to the screen's edges.
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 10.dp, start = 4.dp, end = 4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Stub(title, poster, day, 0, Modifier.graphicsLayer {
                val k = drop.value
                translationY = -120.dp.toPx() * (1f - k); rotationZ = 24f * (1f - k)
                val s = lerp(1.12f, 1f, k); scaleX = s; scaleY = s
                alpha = (k * 4f).coerceIn(0f, 1f)
            }, null)
            others.take(24).forEachIndexed { i, t -> Stub(t.title, t.poster, seenDay(t), i + 1, Modifier, onOpen?.let { open -> { open(t) } }) }
        }
    }
}

private val Tilts = listOf(3f, -5f, 4f, -3f, 6f, -4f, 2f)

@Composable
private fun Stub(title: String, poster: String?, day: LocalDate?, order: Int, modifier: Modifier, onClick: (() -> Unit)?) {
    val d = LocalDensity.current
    Box(
        modifier.padding(top = if (order % 2 == 0) 4.dp else 10.dp).graphicsLayer {
            rotationZ = Tilts[order % Tilts.size]; shadowElevation = 6.dp.toPx(); shape = PileShape; clip = true
        }.size(width = 76.dp, height = 112.dp)
            .then(if (onClick != null) Modifier.clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Open $title") { Haptics.click(); onClick() } else Modifier),
    ) {
        PosterArt(poster, title, Modifier.fillMaxSize(), track = false)
        if (day != null) CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.1f))) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)))).padding(start = 8.dp, end = 4.dp, top = 18.dp, bottom = 7.dp)) {
                FitText(stubDate(day), fontSize = 11.sp, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = Color.White)
            }
        }
    }
}

// ------------------------------------------------------------------ paper

/** The zigzag between the ticket and its stub, top to bottom. */
private fun seam(w: Float, h: Float, u: Float): List<Offset> {
    val x = w * (1f - StubPart)
    return List(15) { i -> Offset(x + (if (i % 2 == 0) -4f else 4f) * u, h * i / 14f) }
}

/** The ticket with [left] its bigger part, or else its stub: rounded corners, a bite out of its outer side, and the torn seam. */
private class PaperShape(private val left: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val u = density.density
        val (w, h) = size.width to size.height
        val r = 10f * u
        val bite = 9f * u
        val s = seam(w, h, u)
        val p = Path().apply {
            if (left) {
                moveTo(s.first().x, 0f); s.drop(1).forEach { lineTo(it.x, it.y) }
                lineTo(r, h); quadraticTo(0f, h, 0f, h - r)
                lineTo(0f, h / 2 + bite); arcTo(androidx.compose.ui.geometry.Rect(Offset(0f, h / 2), bite), 90f, -180f, false)
                lineTo(0f, r); quadraticTo(0f, 0f, r, 0f)
            } else {
                moveTo(s.first().x, 0f); s.drop(1).forEach { lineTo(it.x, it.y) }
                lineTo(w - r, h); quadraticTo(w, h, w, h - r)
                lineTo(w, h / 2 + bite); arcTo(androidx.compose.ui.geometry.Rect(Offset(w, h / 2), bite), 90f, 180f, false)
                lineTo(w, r); quadraticTo(w, 0f, w - r, 0f)
            }
            close()
        }
        return Outline.Generic(p)
    }
}

private val MainShape = PaperShape(true)
private val StubShape = PaperShape(false)

/** A torn stub: its top edge still ragged. */
private val PileShape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val u = density.density
        return Outline.Generic(Path().apply {
            moveTo(0f, 3f * u)
            repeat(10) { i -> lineTo(size.width * (i + 1) / 10f, if (i % 2 == 0) 0f else 4f * u) }
            lineTo(size.width, size.height); lineTo(0f, size.height); close()
        })
    }
}
