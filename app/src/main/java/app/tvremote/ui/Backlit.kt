package app.tvremote.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangedIgnoreConsumed
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.devices.Presses
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Backlit keys, on every remote. A pressed key sinks into the remote the moment you touch it, and
 * light in the color of what's playing leaks out from under it, onto the sides of the keys around
 * it and the edge of the touchpad, so you see it around your thumb. However quick the tap, the key
 * goes all the way down first. A press the TV never got shakes its key red ([KeyLight.miss]).
 *
 * With Remove animations on, nothing moves; the light still comes and goes.
 */

/** The key light when nothing's playing: a lighter blue than the accent, so it reads on art too. */
internal val RestingLight = Color(0xFF5AB0FF)

/** Shortest time a key stays down, so the quickest tap is still a whole press. */
private const val MIN_DOWN_MS = 95L

/** The keys of one remote and its touchpad, which light each other. */
internal class LightBoard {
    /** The light's color: what's playing, or [RestingLight]. */
    var color by mutableStateOf(RestingLight)

    /** Keys giving off light right now. */
    val lit = mutableStateListOf<KeyLight>()
    val keys = mutableListOf<KeyLight>()
    var host: LayoutCoordinates? = null
    var padAt: LayoutCoordinates? = null
    var pad: Rect? = null

    /** The pad's picture moving along with a key: sideways (Back, Rewind, Fast forward), or the pad dipping (Home). */
    val slide = Animatable(0f)
    val dip = Animatable(0f)

    /** A sheen running across the pad with Rewind and Fast forward: 0 to 1, going [sheenTo]. */
    val sheen = Animatable(1f)
    var sheenTo = 1

    /** Where everything is, in the remote's own space, so a remote being moved or zoomed changes nothing. */
    fun settle() {
        val h = host?.takeIf { it.isAttached } ?: return
        fun of(c: LayoutCoordinates?) = c?.takeIf { it.isAttached }?.let { h.localBoundingBoxOf(it, clipBounds = false) }
        keys.forEach { it.at = of(it.coords) }
        pad = of(padAt)
    }
}

internal val LocalLightBoard = compositionLocalOf<LightBoard?> { null }

/** One key's press: how far down it is, how bright its light is, and where the finger landed. */
internal class KeyLight(val board: LightBoard?, private val scope: CoroutineScope, private val motionOn: Boolean) {
    var coords: LayoutCoordinates? = null
    var at: Rect? = null

    /** 0 up, 1 all the way down (springs a little past up on release). */
    val depth = Animatable(0f)
    val light = Animatable(0f)
    val wave = Animatable(1f)
    val shake = Animatable(0f)

    /** Milliseconds into the icon's little act (see [ActingIcon]), or [ACT_MS] at rest. */
    val act = Animatable(ACT_MS)

    /** For a rocker, the end being pressed: -1 its top, 1 its bottom. 0 on a round key. */
    var end by mutableStateOf(0)
    /** Where the finger is, -1..1 each way from the middle. */
    var touch by mutableStateOf(Offset.Zero)
    var color by mutableStateOf(RestingLight)

    /** A light of its own (Power's green), else the board's. */
    var ownColor: Color? = null
    /** The icon it wears, which decides what the touchpad does along with it. */
    var icon: String? = null
    var held = false
        private set
    private var downAt = 0L
    private var moving: Job? = null
    private var shining: Job? = null

    fun press(touch: Offset = Offset.Zero, end: Int = 0) {
        held = true
        downAt = SystemClock.uptimeMillis()
        this.touch = touch
        this.end = end
        color = ownColor ?: board?.color ?: RestingLight
        flash()
        moving?.cancel()
        if (motionOn) {
            moving = scope.launch { depth.animateTo(1f, spring(0.6f, 1600f)) }
            board?.let { padReacts(it) }
        }
    }

    /** One more step while held: the light and the key kick again. */
    fun again() {
        flash()
        moving?.cancel()
        if (motionOn) moving = scope.launch { depth.snapTo(0.6f); depth.animateTo(1f, spring(0.6f, 1600f)) }
    }

    private fun flash() {
        board?.let { it.settle(); if (this !in it.lit) it.lit += this }
        shining?.cancel()
        shining = scope.launch { light.snapTo(maxOf(light.value * 0.8f, 0.55f)); light.animateTo(1f, tween(60)) }
        if (!motionOn) return
        scope.launch { wave.snapTo(0f); wave.animateTo(1f, tween(590, easing = LinearOutSlowInEasing)) }
        scope.launch { act.snapTo(0f); act.animateTo(ACT_MS, tween(ACT_MS.toInt(), easing = LinearEasing)) }
    }

    fun release() {
        if (!held) return
        held = false
        val left = MIN_DOWN_MS - (SystemClock.uptimeMillis() - downAt)
        moving?.cancel()
        if (motionOn) moving = scope.launch {
            if (left > 0) { depth.animateTo(1f, tween(left.toInt())) }
            depth.animateTo(0f, spring(0.42f, 620f))
        }
        fade(left)
    }

    private fun fade(after: Long) {
        val rising = shining
        shining = scope.launch {
            if (after > 0) delay(after)
            rising?.cancel()
            light.animateTo(0f, tween(900, easing = LinearOutSlowInEasing))
            board?.lit?.remove(this@KeyLight)
        }
    }

    /** The TV never got it: the key shakes, lit red. Safe from any thread. */
    fun miss() {
        scope.launch {
            color = Palette.Red
            board?.let { it.settle(); if (this@KeyLight !in it.lit) it.lit += this@KeyLight }
            shining?.cancel()
            light.snapTo(1f)
            if (motionOn) launch {
                shake.animateTo(0f, keyframes { durationMillis = 380; -5f at 60; 5f at 125; -4f at 190; 4f at 250; -2f at 315 })
            }
            if (!held) fade(260)
        }
    }

    private fun padReacts(b: LightBoard) {
        val way = when (icon) {
            AppIcons.ArrowBackIos.name, AppIcons.FastRewind.name, AppIcons.Replay.name -> -1
            AppIcons.FastForward.name -> 1
            else -> 0
        }
        if (way != 0) scope.launch { b.slide.animateTo(way.toFloat(), tween(120, easing = LinearOutSlowInEasing)); b.slide.animateTo(0f, spring(0.6f, 260f)) }
        if (way != 0 && icon != AppIcons.ArrowBackIos.name) { b.sheenTo = way; scope.launch { b.sheen.snapTo(0f); b.sheen.animateTo(1f, tween(460, easing = LinearEasing)) } }
        if (icon == AppIcons.Tv.name || icon == AppIcons.Home.name) scope.launch { b.dip.animateTo(1f, tween(130, easing = LinearOutSlowInEasing)); b.dip.animateTo(0f, spring(0.55f, 300f)) }
    }
}

/** The key around a [LocalKeyLight] reader ([ActingIcon] takes its color and timing from it). */
internal val LocalKeyLight = compositionLocalOf<KeyLight?> { null }

@Composable
internal fun rememberKeyLight(icon: String? = null, color: Color? = null): KeyLight {
    val board = LocalLightBoard.current
    val scope = rememberCoroutineScope()
    val motionOn = rememberMotionOn()
    val key = remember(board) { KeyLight(board, scope, motionOn) }
    key.icon = icon
    key.ownColor = color
    DisposableEffect(key) {
        board?.keys?.add(key)
        onDispose { board?.keys?.remove(key); board?.lit?.remove(key) }
    }
    return key
}

/** A remote's column of keys: they, and the touchpad among them, share one light. */
@Composable
internal fun LitRemote(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val board = remember { LightBoard() }
    CompositionLocalProvider(LocalLightBoard provides board) {
        Column(modifier.onGloballyPositioned { board.host = it }, content = content)
    }
}

// ------------------------------------------------------------------------ touching

/**
 * Presses the key as the finger lands, without taking the touch from whoever acts on it. It comes
 * back up when the finger lifts, slides off, or turns out to be swiping to another page.
 */
internal fun Modifier.pressesKey(k: KeyLight): Modifier = pointerInput(k) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        fun spot(p: Offset) = Offset(p.x / size.width * 2f - 1f, p.y / size.height * 2f - 1f)
        Haptics.click()
        k.press(spot(down.position))
        try {
            while (true) {
                val c = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                val s = spot(c.position)
                val taken = c.isConsumed && c.positionChangedIgnoreConsumed() && (c.position - down.position).getDistance() > viewConfiguration.touchSlop
                if (taken || abs(s.x) > 1.3f || abs(s.y) > 1.3f) break
                k.touch = Offset(s.x.coerceIn(-1f, 1f), s.y.coerceIn(-1f, 1f))
            }
        } finally {
            k.release()
        }
    }
}

/** What a tap does. Pressed by touch, the key already clicked and moved; from TalkBack it does both now. */
internal fun KeyLight.act(action: () -> Unit) {
    if (!held) { Haptics.click(); press(); release() }
    Presses.during(::miss, action)
}

// ------------------------------------------------------------------------- drawing

private fun DrawScope.round() = CornerRadius(size.minDimension / 2f)

/** The middle of the end being pressed: the light comes from under there. */
private fun KeyLight.source(size: Size) = Offset(size.width / 2f, size.height / 2f + end * (size.height - size.minDimension) / 2f)

/** Under the key: the light leaking out, the ring that spreads, and the dark well it sinks into. */
internal fun Modifier.keyUnder(k: KeyLight): Modifier = this
    .graphicsLayer { translationX = k.shake.value.dp.toPx() }
    .onGloballyPositioned { k.coords = it }
    .drawBehind {
        val l = k.light.value
        val w = k.wave.value
        if (l > 0.004f) {
            val c = k.color
            val r = size.minDimension * 1.175f * (0.82f + 0.18f * l + 0.16f * w)
            val at = k.source(size)
            drawCircle(
                Brush.radialGradient(
                    0f to c, 0.30f to c, 0.52f to c.copy(alpha = 0.42f), 0.74f to c.copy(alpha = 0.14f), 1f to c.copy(alpha = 0f),
                    center = at, radius = r,
                ),
                radius = r, center = at, alpha = 0.8f * l,
            )
            if (w < 1f) {
                val out = size.minDimension * 0.21f * w
                drawRoundRect(
                    c.copy(alpha = 0.6f * (1f - w)), Offset(-out, -out), Size(size.width + out * 2, size.height + out * 2),
                    CornerRadius(size.minDimension / 2f + out), Stroke(2.dp.toPx()),
                )
            }
        }
        if (l > 0.004f || k.depth.value > 0.004f) {
            val o = 1.dp.toPx()
            drawRoundRect(Color(0xFF030304), Offset(-o, -o), Size(size.width + o * 2, size.height + o * 2), CornerRadius(size.minDimension / 2f + o))
        }
    }

/** The key cap itself: sinks, and leans toward the finger. */
internal fun Modifier.keyCap(k: KeyLight): Modifier = graphicsLayer {
    val d = k.depth.value
    if (d == 0f) return@graphicsLayer
    val rocker = k.end != 0
    cameraDistance = 4.7f * density
    val s = 1f - (if (rocker) 0.035f else 0.10f) * d
    scaleX = s; scaleY = s
    translationY = 1.5.dp.toPx() * d
    rotationX = (if (rocker) -k.end * 12f else -k.touch.y * 9f) * d
    rotationY = k.touch.x * (if (rocker) 3f else 9f) * d
}

/** On the cap: its own lit rim, and light falling on it from the keys around it. */
internal fun Modifier.keyFace(k: KeyLight): Modifier = drawWithContent {
    drawContent()
    keyFace(k)
}

private fun ContentDrawScope.keyFace(k: KeyLight) {
    val l = k.light.value
    if (l > 0.004f) {
        val c = k.color
        val at = k.source(size)
        val m = size.minDimension
        // The rim glows inward; on a rocker only around the end you press.
        val fade: (Color) -> Brush = { col ->
            if (k.end == 0) Brush.linearGradient(listOf(col, col))
            else Brush.verticalGradient(0.30f to col, 0.70f to col.copy(alpha = 0f), startY = if (k.end < 0) 0f else size.height, endY = if (k.end < 0) size.height else 0f)
        }
        listOf(7.dp to 0.10f, 4.5.dp to 0.16f, 2.5.dp to 0.28f, 1.25.dp to 0.95f).forEach { (w, a) ->
            val px = w.toPx()
            drawRoundRect(fade(c.copy(alpha = a * l)), Offset(px / 2, px / 2), Size(size.width - px, size.height - px), CornerRadius((m - px) / 2f), style = Stroke(px))
        }
        val spot = Offset(at.x + k.touch.x * m * 0.3f, if (k.end == 0) at.y + k.touch.y * m * 0.3f else at.y)
        drawRoundRect(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.14f * l), Color.Transparent), center = spot, radius = m * 0.62f), cornerRadius = round())
    }
    val me = k.at ?: return
    val board = k.board ?: return
    for (o in board.lit) {
        if (o === k) continue
        val from = o.at ?: continue
        val ol = o.light.value
        if (ol <= 0.004f) continue
        val src = from.topLeft + o.source(from.size)
        val half = size.minDimension / 2f
        // A tall key is lit on the stretch nearest the light.
        val near = Offset(me.center.x, src.y.coerceIn(me.top + half, maxOf(me.top + half, me.bottom - half)))
        val d = near - src
        val dist = hypot(d.x, d.y)
        val f = (1.25f - dist / 150.dp.toPx()).coerceIn(0f, 1f) * ol
        if (f <= 0.004f || dist < 1f) continue
        val edge = near - me.topLeft - d / dist * half * 1.04f
        drawRoundRect(Brush.radialGradient(listOf(o.color.copy(alpha = 0.62f * f), o.color.copy(alpha = 0f)), center = edge, radius = half * 1.6f), cornerRadius = round())
    }
}

/** On the touchpad: the light of keys under it (or above it) pooling at that edge, and the sheen. */
internal fun DrawScope.keyPool(board: LightBoard) {
    val pad = board.pad
    if (pad != null) for (k in board.lit) {
        val l = k.light.value
        val from = k.at ?: continue
        if (l <= 0.004f) continue
        val src = from.topLeft + k.source(from.size)
        val above = src.y < pad.top
        val gap = if (above) pad.top - src.y else src.y - pad.bottom
        val f = (1.25f - gap / 190.dp.toPx()).coerceIn(0f, 1f) * l
        if (f <= 0.004f) continue
        val at = Offset(src.x - pad.left, if (above) 0f else size.height)
        val r = 165.dp.toPx()
        drawCircle(Brush.radialGradient(listOf(k.color.copy(alpha = 0.66f * f), k.color.copy(alpha = 0.22f * f), Color.Transparent), center = at, radius = r), radius = r, center = at)
    }
    val s = board.sheen.value
    if (s < 1f) {
        val x = size.width * (if (board.sheenTo > 0) -0.3f + 1.6f * s else 1.3f - 1.6f * s)
        val w = size.width * 0.3f
        val a = 0.16f * (1f - abs(2f * s - 1f))
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = a), Color.Transparent), startX = x - w, endX = x + w))
    }
}

private const val EMBER = 26f

/** What every key is made of: a soft dark gradient with a hairline edge. */
internal fun Modifier.keyGround(shape: Shape = Corners.Pill, fill: Color? = null): Modifier = clip(shape)
    .then(if (fill != null) Modifier.background(fill) else Modifier.background(Brush.verticalGradient(listOf(Color(0xFF2A2A30), Color(0xFF202025)))))
    .border(1.dp, Color.White.copy(alpha = 0.06f), shape)

/**
 * [c] as light: never too dark to be seen as light on a dark remote, and never plain red (Netflix,
 * YouTube), which is kept for a press the TV didn't get. Reds glow like embers instead.
 */
internal fun asLight(c: Color): Color {
    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(c.toArgb(), it) }
    if (hsv[1] > 0.45f && (hsv[0] < EMBER || hsv[0] > 345f)) hsv[0] = EMBER
    var k = Color(android.graphics.Color.HSVToColor(hsv))
    repeat(6) { if (k.luminance() < 0.22f) k = lerp(k, Color.White, 0.15f) }
    return k
}

// --------------------------------------------------------------------------- rockers

/**
 * A tall two-way key (volume, channels): one piece that rocks toward the end you press, with
 * [middle] between + and −. Acts as you press, and repeats while held.
 */
@Composable
internal fun Rocker(
    label: String, width: Dp, height: Dp, up: () -> Unit, down: () -> Unit,
    feel: () -> Unit = { Haptics.volumeStep(null) },
    middle: @Composable () -> Unit,
) {
    val k = rememberKeyLight()
    Box(Modifier.size(width, height).keyUnder(k)) {
        Column(
            Modifier.fillMaxSize().keyCap(k).keyGround().keyFace(k),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CompositionLocalProvider(LocalKeyLight provides k) {
                RepeatHalf(k, -1, feel, up, Modifier.fillMaxWidth().weight(1f)) { ActingIcon(AppIcons.Add, "$label up", moves = k.end < 0) }
                middle()
                RepeatHalf(k, 1, feel, down, Modifier.fillMaxWidth().weight(1f)) { ActingIcon(AppIcons.Remove, "$label down", moves = k.end > 0) }
            }
        }
    }
}

@Composable
internal fun RockerLabel(text: String) = Text(text, color = Palette.TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)

/** Acts the moment it's pressed, then again and again while it's held. */
@Composable
internal fun RepeatHalf(k: KeyLight, end: Int, feel: () -> Unit, action: () -> Unit, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    val doIt by rememberUpdatedState(action)
    val felt by rememberUpdatedState(feel)
    Box(
        modifier.pointerInput(k, end) {
            detectTapGestures(onPress = { p ->
                k.press(Offset((p.x / size.width * 2f - 1f).coerceIn(-1f, 1f), if (end == 0) (p.y / size.height * 2f - 1f).coerceIn(-1f, 1f) else 0f), end)
                felt()
                Presses.during(k::miss) { doIt() }
                val repeater = scope.launch {
                    delay(420)
                    while (true) { k.again(); Presses.during(k::miss) { doIt() }; felt(); delay(130) }
                }
                try { tryAwaitRelease() } finally { repeater.cancel(); k.release() }
            })
        },
        contentAlignment = Alignment.Center, content = content,
    )
}
