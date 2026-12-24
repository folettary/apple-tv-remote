package app.tvremote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Something you could watch right now: a title, what you'd watch of it, and how to start it. */
class TonightPick(val id: String, val title: String, val line: String, val poster: String?, val open: () -> Unit, val play: () -> Unit)

/**
 * "What's on tonight?": the dice in My List. Everything you could play now lifts off the page into
 * a wheel; flick it and one title is dealt to you. [TonightLayer] draws it over the whole app.
 */
object Tonight {
    /** The wheel that's up, or null. A new one for each roll of the dice. */
    val wheel = mutableStateOf<List<TonightPick>?>(null)

    /** How many posters fit around the wheel. */
    const val Seats = 10

    /** Deals a wheel from [picks]: a random handful when there are more than fit, each with the same chance. */
    fun open(picks: List<TonightPick>, random: Random = Random.Default) {
        val some = picks.distinctBy { it.id }.shuffled(random).take(Seats)
        if (some.size >= 2) wheel.value = some
    }

    fun close() { wheel.value = null }
}

/** The app's name as you know it: Hulu plays inside Disney+. */
internal fun appName(o: app.tvremote.core.search.WatchOption): String = if (o.viaHulu) "Disney+" else o.serviceName

/** The dice in My List's header: rolls, and the wheel comes up. Not there with fewer than two things to pick from. */
@Composable
internal fun TonightButton(picks: List<TonightPick>) {
    if (picks.size < 2) return
    val roll = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    AppIconButton(
        AppIcons.Dice, "Pick something for tonight", Modifier.padding(start = 6.dp, end = 10.dp),
        glyph = { androidx.compose.material3.Icon(AppIcons.Dice, null, tint = Palette.Text, modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = roll.value }) },
    ) {
        scope.launch { roll.snapTo(0f); roll.animateTo(360f, tween(620, easing = Motion.Glide)) }
        Tonight.open(picks)
    }
}

private const val Turn = (2 * PI).toFloat()

/** Which seat faces you when the wheel of [seats] has turned to [rot]. */
internal fun seatAt(rot: Float, seats: Int): Int = Math.floorMod((-rot / (Turn / seats)).roundToInt(), seats)

/** Where the wheel stops so that [seat] faces you, at least [turns] full turns on from [from], the way it was flicked. */
internal fun stopFor(seat: Int, seats: Int, from: Float, way: Int, turns: Float): Float {
    val step = Turn / seats
    val least = from + way * turns * Turn
    val base = -seat * step
    // The first stop past [least] that shows this seat.
    val k = (least - base) / Turn
    return base + Turn * if (way > 0) kotlin.math.ceil(k) else kotlin.math.floor(k)
}

@Composable
fun TonightLayer() {
    val up = Tonight.wheel.value
    // Stays while its posters go home.
    var kept by remember { mutableStateOf<List<TonightPick>?>(null) }
    if (up != null && kept !== up) kept = up
    kept?.let { picks -> androidx.compose.runtime.key(picks) { Wheel(picks, leaving = up == null) { if (Tonight.wheel.value == null) kept = null } } }
}

@Composable
private fun Wheel(picks: List<TonightPick>, leaving: Boolean, onGone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val motionOn = rememberMotionOn()
    val density = LocalDensity.current
    // A short list goes round more than once, so it's still a wheel.
    val seats = remember(picks) { var n = picks.size; while (n < 8) n += picks.size; n }
    val step = Turn / seats
    var rot by remember { mutableFloatStateOf(0f) }
    // 0: every poster on its spot in My List. 1: the wheel.
    val open = remember { Animatable(0f) }
    // 0: on the wheel. 1: the winner has stepped forward and the rest have dropped away.
    val chosen = remember { Animatable(0f) }
    var winner by remember { mutableIntStateOf(-1) }
    var last by remember { mutableIntStateOf(-1) }
    var spun by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(leaving) {
        if (leaving) {
            job?.cancel()
            if (motionOn) launch { chosen.animateTo(0f, tween(260, easing = Motion.Glide)) } else chosen.snapTo(0f)
            if (motionOn) open.animateTo(0f, tween(380, easing = Motion.Glide)) else open.snapTo(0f)
            onGone()
        } else if (motionOn) open.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 130f)) else open.snapTo(1f)
    }
    // Each poster that passes clicks, like a wheel of fortune.
    LaunchedEffect(Unit) { snapshotFlow { (rot / step).roundToInt() }.drop(1).collect { if (winner < 0) Haptics.tick() } }

    fun land(seat: Int) {
        winner = seat; last = seat % picks.size
        Haptics.success()
        scope.launch { if (motionOn) chosen.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 120f)) else chosen.snapTo(1f) }
    }

    fun spin(velocity: Float) {
        job?.cancel()
        spun = true
        job = scope.launch {
            // Every title has the same chance, but never the same one twice running.
            val pick = picks.indices.filter { it != last || picks.size == 1 }.random()
            val seat = (0 until seats / picks.size).random() * picks.size + pick
            val way = if (velocity < 0) -1 else 1
            val hard = (abs(velocity) / 24f).coerceIn(0f, 1f)
            val from = rot
            val to = stopFor(seat, seats, from, way, 1f + 0.9f * hard)
            if (motionOn) {
                val run = Animatable(0f)
                run.animateTo(1f, tween((2600 + 800 * hard).toInt(), easing = { t -> 1f - (1f - t).pow(3.4f) })) { rot = lerp(from, to, value) }
            }
            // Whole turns come off, so it can go on for ever without losing its place.
            rot = to % Turn
            land(seat)
        }
    }

    fun again() {
        if (winner < 0) return
        job?.cancel()
        job = scope.launch {
            if (motionOn) chosen.animateTo(0f, tween(300, easing = Motion.Glide)) else chosen.snapTo(0f)
            winner = -1
            spin(9f)
        }
    }

    BackHandler(enabled = !leaving) { Tonight.close() }
    val won = picks.getOrNull(if (winner < 0) -1 else winner % picks.size)
    val glow = rememberShowAccent(won?.poster)
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(
        Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }.testTag("tonight")
            .drawBehind {
                val k = open.value.coerceIn(0f, 1f)
                drawRect(Color(0xFF07070D).copy(alpha = 0.965f * k))
                val g = chosen.value.coerceIn(0f, 1f) * k
                if (g > 0f) drawRect(Brush.radialGradient(listOf(glow.copy(alpha = 0.5f * g), glow.copy(alpha = 0f)), Offset(size.width / 2, size.height * 0.4f), size.width * 0.95f))
            }
            // The page underneath hears nothing while the wheel is up; here a flick spins it.
            .pointerInput(leaving) {
                if (leaving) return@pointerInput
                val radius = 214.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    if (winner >= 0) { do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed }); return@awaitEachGesture }
                    job?.cancel()
                    val start = rot
                    val track = VelocityTracker()
                    var x = down.position.x
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) { c.consume(); break }
                        track.addPosition(c.uptimeMillis, c.position)
                        x = c.position.x
                        c.consume()
                        rot = start + (x - down.position.x) / radius
                    }
                    val v = track.calculateVelocity().x / radius
                    // A tap, or a slow drag let go of, still gives it a push.
                    spin(if (abs(v) > 0.6f) v else if (x < down.position.x - 12.dp.toPx()) -1f else 1f)
                }
            },
    ) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val u = density.density
        // Drawn for a phone 390 dp wide; a short or narrow one gets a smaller wheel.
        val fit = minOf(w / u / 390f, h / u / 760f).coerceIn(0.6f, 1.25f)
        val cw = 132f * u * fit
        val ch = 198f * u * fit
        val radius = 214f * u * fit
        val eye = 820f * u * fit
        val middle = h * 0.41f
        for (i in 0 until seats) {
            val pick = picks[i % picks.size]
            // Off the page it came from, if it was on screen there; a repeat comes from behind the first.
            val home: Rect? = remember(pick.poster) { PosterSpots.get(pick.poster) }?.translate(-origin.x, -origin.y)?.takeIf { it.right > 0 && it.left < w && it.bottom > 0 && it.top < h }
            fun angle(): Float { val t = i * step + rot; return atan2(sin(t), cos(t)) }
            fun won() = i == winner
            Box(
                Modifier.layout { m, _ ->
                    val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(cw.roundToInt(), ch.roundToInt()))
                    layout(p.width, p.height) { p.place(0, 0, if (won()) 500f else 100f + 90f * cos(angle())) }
                }.graphicsLayer {
                    val q = open.value
                    val r = chosen.value
                    val a = angle()
                    val z = cos(a)
                    val s = eye / (eye + radius * (1 - z))
                    var x = w / 2 + sin(a) * radius * s
                    var y = middle - (1 - z) * 26f * u * fit
                    var k = s
                    var turn = a
                    if (won()) {
                        k = lerp(k, 1.55f, r); y = lerp(y, h * 0.355f, r); x = lerp(x, w / 2, r); turn = lerp(turn, 0f, r)
                    } else if (winner >= 0) {
                        // The rest drop out of sight.
                        y += r * r * h * 1.1f; x += sin(a) * r * 120f * u
                    }
                    if (home != null) { x = lerp(home.center.x, x, q); y = lerp(home.center.y, y, q); k = lerp(home.width / cw, k, q) } else { y = lerp(h * 1.25f, y, q); k = lerp(0.7f, k, q) }
                    transformOrigin = TransformOrigin.Center
                    translationX = x - cw / 2
                    translationY = y - ch / 2
                    scaleX = k; scaleY = k
                    rotationY = turn * q * 180f / PI.toFloat()
                    cameraDistance = 820f * fit / 72f * 1.6f
                    // A repeat of the same poster, or one from off the page, fades up on the way in.
                    alpha = if (home == null || i >= picks.size) (q * 1.6f - 0.3f).coerceIn(0f, 1f) else if (q < 0.01f) 0f else 1f
                    shadowElevation = 14.dp.toPx() * q.coerceIn(0f, 1f)
                    shape = Corners.Control; clip = true
                }.drawWithContent {
                    drawContent()
                    val far = (1 - cos(angle())) * 0.38f
                    val r = chosen.value.coerceIn(0f, 1f)
                    val shade = if (won()) far * (1 - r) else if (winner >= 0) lerp(far, 0.75f, r) else far
                    drawRect(Color.Black.copy(alpha = (shade * open.value).coerceIn(0f, 0.85f)))
                }.clearAndSetSemantics { },
            ) {
                PosterArt(pick.poster, pick.title, Modifier.fillMaxSize(), track = false)
                Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.12f), Corners.Control))
            }
        }

        // What it is, and a way out.
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 16.dp, top = 12.dp).graphicsLayer { alpha = (open.value * 2f - 1f).coerceIn(0f, 1f) }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                FitText("What's on tonight?", style = MaterialTheme.typography.headlineMedium, color = Palette.Text)
                Text(if (won != null) "Tonight's pick" else if (spun) "Round it goes" else "Flick to spin", style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            }
            AppIconButton(AppIcons.Close, "Close", background = Color.White.copy(alpha = 0.12f)) { Tonight.close() }
        }
        val shown = remember { arrayOfNulls<TonightPick>(1) }
        if (won != null) shown[0] = won
        shown[0]?.let { p ->
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 28.dp)
                    .graphicsLayer { val a = ((chosen.value * 2.2f - 1.2f) * open.value).coerceIn(0f, 1f); alpha = a; translationY = (1f - a) * 18.dp.toPx() },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                WordText(p.title, style = if (p.title.length > 26) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
                Text(p.line, style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(18.dp))
                val live = won != null && !leaving
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Closed first, so anything Play has to ask is asked over the app.
                    PlayButton("Play", Modifier.weight(1f), rememberPosterLight(p.poster), enabled = live) { Tonight.close(); p.play() }
                    AppButton("Spin again", Modifier.weight(1f), style = ButtonStyle.Secondary, enabled = live) { again() }
                }
                AppButton("See the page", Modifier.padding(top = 10.dp), style = ButtonStyle.Quiet, small = true, enabled = live) { Tonight.close(); p.open() }
            }
        }
    }
}
