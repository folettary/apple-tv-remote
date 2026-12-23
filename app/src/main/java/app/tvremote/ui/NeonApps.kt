package app.tvremote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.tvremote.core.search.Services
import app.tvremote.core.search.StreamingService
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * The Apps button's drawer: a brick wall at night with your apps as neon signs on it, your top
 * apps the biggest. They flicker on; the one you pick stays lit while the rest go dark, and its
 * logo flies up into the touchpad. [NeonAppsLayer] draws it over the whole app.
 */
object NeonApps {
    /** The wall is up. */
    val up = mutableStateOf(false)

    /** An app you just opened: the pad shows it until the device says so itself (see padState). */
    internal class Opening(val room: String, val id: String?, val name: String) {
        /** The device names this app now. Google TV has no Hulu of its own: Disney+ opens. */
        fun isIn(app: String?): Boolean {
            app ?: return false
            if (app.equals(name, ignoreCase = true)) return true
            val on = nowService(app)?.apiId ?: return false
            return on == id || (id == "hulu" && on == "disney")
        }
    }

    internal val opening = mutableStateOf<Opening?>(null)

    /** The logo is on its way to the pad, which leaves the place for it empty. */
    internal val flying = mutableStateOf(false)

    /** Nothing says it opened (an Apple TV can't always): the pad goes back to what it knows. */
    internal const val OPENING_MS = 8_000L

    internal fun done(o: Opening) { if (opening.value === o) opening.value = null }
}

// ------------------------------------------------------------------ where the signs hang

/** The wall for some number of apps, in pixels from its own top left. */
internal class NeonPlan(val height: Float, val signs: List<Rect>, val street: Float)

/** How many signs hang in each row, top row first: two to a row, and three in the last ones when there are many. */
internal fun neonRows(count: Int): List<Int> = when {
    count <= 0 -> emptyList()
    count <= 2 -> List(count) { 1 }
    count % 2 == 0 && count <= 8 -> List(count / 2) { 2 }
    count == 3 -> listOf(1, 2)
    count < 10 -> List((count - 3) / 2) { 2 } + 3
    else -> { val threes = if (count % 2 == 0) 2 else 1; val rest = (count - threes * 3) / 2; if (rest <= 3) List(rest) { 2 } + List(threes) { 3 } else List(count / 3) { 3 } + listOfNotNull((count % 3).takeIf { it > 0 }) }
}

/**
 * Hangs [count] signs on a wall [w] wide and at most [room] high, [foot] of it street and the
 * phone's own bar. [u] is one dp. Fewer apps make a lower wall, not bigger gaps.
 */
internal fun neonPlan(count: Int, w: Float, room: Float, foot: Float, u: Float): NeonPlan {
    val rows = neonRows(count)
    val wide = minOf(w - 40 * u, 440 * u)
    val left = (w - wide) / 2
    val top = 36 * u
    val under = 24 * u
    val gapX = 16 * u
    // Lower rows are for the apps further down your list, and a little smaller.
    fun full(row: Int) = maxOf(112f - 9f * row, 78f) * u
    val gaps = 20 * u * (rows.size - 1).coerceAtLeast(0)
    val want = rows.indices.sumOf { full(it).toDouble() }.toFloat()
    val fit = if (want <= 0f) 1f else ((room - foot - top - under - gaps) / want).coerceIn(0.45f, 1f)
    val signs = ArrayList<Rect>(count)
    var y = top
    rows.forEachIndexed { r, n ->
        val h = full(r) * fit
        val shares = when (n) {
            1 -> listOf(1f)
            2 -> listOf(listOf(0.64f, 0.36f), listOf(0.40f, 0.60f), listOf(0.55f, 0.45f))[r % 3]
            else -> List(n) { 1f / n }
        }
        val each = wide - gapX * (n - 1)
        var x = left
        shares.forEachIndexed { i, s ->
            val sw = each * s
            // The narrower of two hangs a bit lower (or higher), so it's a street, not a table.
            val small = n == 2 && s < 0.5f
            val sh = if (small) h * 0.86f else h
            val drop = if (small && r % 2 == 0) h - sh else 0f
            signs += Rect(Offset(x, y + drop), Size(sw, sh))
            x += sw + gapX
        }
        y += h + 20 * u
    }
    val street = if (rows.isEmpty()) top + under else y - 20 * u + under
    return NeonPlan(street + foot, signs, street)
}

// ------------------------------------------------------------------ the light

private const val FLICKER_MS = 460f
private const val OUT_MS = 220f

/** A tube catching: a flash, a stutter, then steady. [t] is 0 to 1 through it. */
internal fun flickerOn(t: Float): Float = steps(t, FlickerAt, FlickerTo)

/** A tube going out: down, one last try, dark. */
internal fun flickerOff(t: Float): Float = steps(t, OutAt, OutTo)

private val FlickerAt = floatArrayOf(0f, 0.08f, 0.16f, 0.30f, 0.38f, 0.52f, 0.56f, 1f)
private val FlickerTo = floatArrayOf(0f, 1f, 0.10f, 0.90f, 0.15f, 0.20f, 1f, 1f)
private val OutAt = floatArrayOf(0f, 0.30f, 0.45f, 1f)
private val OutTo = floatArrayOf(1f, 0.20f, 0.80f, 0f)

private fun steps(t: Float, at: FloatArray, to: FloatArray): Float {
    if (t <= 0f) return to.first()
    for (i in 1 until at.size) if (t <= at[i]) return lerp(to[i - 1], to[i], (t - at[i - 1]) / (at[i] - at[i - 1]))
    return to.last()
}

/** When sign [i] of [n] starts to flicker: all over the wall, not in reading order. */
internal fun lightsAt(i: Int, n: Int): Float = 240f + (i * (if (n % 7 == 0) 3 else 7) + 3) % n * 80f

private fun allLitMs(n: Int): Int = (240f + (n - 1).coerceAtLeast(0) * 80f + FLICKER_MS).toInt()

/** A brand color as gas in a tube: the dark ones (HBO's blue) are lifted until they shine. */
internal fun neon(c: Color): Color {
    val top = maxOf(c.red, c.green, c.blue)
    val lifted = if (top <= 0f) Color.White else Color(c.red / top, c.green / top, c.blue / top)
    return lerp(lifted, Color.White, 0.06f)
}

private val WallTop = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)

// ------------------------------------------------------------------ the layer

@Composable
fun NeonAppsLayer(hub: DeviceHub, port: PadPort?) {
    val up = NeonApps.up.value
    // Stays while it leaves.
    var shown by remember { mutableStateOf(false) }
    if (up) shown = true
    if (shown) Wall(hub, port, leaving = !up) { if (!NeonApps.up.value) shown = false }
}

@Composable
private fun Wall(hub: DeviceHub, port: PadPort?, leaving: Boolean, onGone: () -> Unit) {
    val changes by hub.prefs.changes.collectAsState()
    // Your apps in your order.
    val mine = remember(changes) { hub.myApps.ranked.mapNotNull { Services.byApiId(it) } }
    val now = shownNowPlaying(hub)
    val front = padAppName(smartState(hub)?.takeIf { it.tone == Tone.ON }?.detail)
    val onNow = nowService(now?.app ?: front)?.apiId
    val scope = rememberCoroutineScope()
    val motionOn = rememberMotionOn()
    val u = LocalDensity.current.density
    val navBar = WindowInsets.navigationBars.getBottom(LocalDensity.current)

    // 0: below the screen. 1: up.
    val rise = remember { Animatable(0f) }
    // Milliseconds since the wall came up, and since a sign was picked.
    val clock = remember { Animatable(0f) }
    val dark = remember { Animatable(0f) }
    // 0: the picked logo is on its sign. 1: it's in the pad.
    val fly = remember { Animatable(0f) }
    var drag by remember { mutableFloatStateOf(0f) }
    var picked by remember { mutableStateOf<StreamingService?>(null) }
    // The TV was told, so the logo may go (not before: something playing asks first).
    var sent by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { if (motionOn) rise.animateTo(1f, tween(440, easing = Motion.Glide)) else rise.snapTo(1f) }
    LaunchedEffect(mine.size) {
        val end = allLitMs(mine.size)
        if (motionOn) clock.animateTo(end.toFloat(), tween(end, easing = LinearEasing)) else clock.snapTo(end.toFloat())
    }
    LaunchedEffect(leaving) {
        if (!leaving) return@LaunchedEffect
        if (motionOn && fly.value < 1f) rise.animateTo(0f, tween(280, easing = FastOutLinearInEasing)) else rise.snapTo(0f)
        onGone()
    }

    fun close() { NeonApps.up.value = false }

    fun open(name: String, svc: StreamingService?, launch: () -> Unit) {
        if (picked != null || leaving) return
        val room = hub.activeTvId.value
        Guard.check(hub, "Open $name") {
            NeonApps.opening.value = NeonApps.Opening(room, svc?.apiId, name)
            sent = true
            launch()
        }
    }

    fun pick(svc: StreamingService) {
        if (picked != null || leaving) return
        Haptics.click()
        open(svc.displayName, svc) { hub.launchService(svc) }
        picked = svc
        scope.launch {
            val out = (mine.size * 22 + OUT_MS).toInt()
            if (motionOn) dark.animateTo(out.toFloat(), tween(out, easing = LinearEasing)) else dark.snapTo(out.toFloat())
        }
    }

    // Picked: wait for the go-ahead, then the logo flies to the pad. Something playing asks its
    // question over the app instead, and a pad with nowhere for the logo just gets its remote back.
    LaunchedEffect(picked) {
        val svc = picked ?: return@LaunchedEffect
        val go = withTimeoutOrNull(2_500) {
            androidx.compose.runtime.snapshotFlow { if (sent) true else if (Guard.pending.value != null) false else null }.first { it != null }
        } == true
        if (go && motionOn) delay(320)
        if (go && motionOn && port?.takesLogo == true && port.rect != null && svc.apiId != onNow && padLogo(svc) != null) {
            NeonApps.flying.value = true
            try { fly.animateTo(1f, tween(560, easing = Motion.Glide)) } finally { NeonApps.flying.value = false }
        }
        close()
    }

    BackHandler(enabled = !leaving) { if (all) all = false else close() }

    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }.testTag("neon")) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val foot = navBar + 66 * u
        val plan = remember(mine.size, w, h, foot) { neonPlan(mine.size, w, h * 0.80f, foot, u) }
        fun down() = (1f - rise.value) * plan.height + drag + fly.value * plan.height * 1.05f
        fun lamp(i: Int): Float {
            val lit = flickerOn((clock.value - lightsAt(i, mine.size)) / FLICKER_MS)
            val p = picked ?: return lit
            return if (mine.getOrNull(i) == p) maxOf(lit, if (sent || dark.value > 0f) 1f else lit) else lit * flickerOff((dark.value - i * 22f) / OUT_MS)
        }

        // The picked one lights up its part of the wall as the rest go out.
        fun swell(svc: StreamingService) = if (picked == svc) (dark.value / 300f).coerceIn(0f, 1f) else 0f

        // The remote behind it, dimmed. A tap there puts the wall away.
        Box(
            Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = 0.66f * (rise.value * (1f - fly.value)).coerceIn(0f, 1f))) }
                .clickable(remember { MutableInteractionSource() }, null, enabled = !leaving) { if (picked == null) close() }
                .clearAndSetSemantics { },
        )
        val bricks = remember(plan, w) { brickWall(w.roundToInt(), plan.height.roundToInt(), plan.street, u) }
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height((plan.height / u).dp)
                .graphicsLayer { translationY = down(); shape = WallTop; clip = true }
                .semantics { paneTitle = "Open on ${hub.activeName}" }
                // Pull it down to put it away.
                .draggable(
                    rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) }, Orientation.Vertical, enabled = !leaving && picked == null,
                    onDragStopped = { v ->
                        if (drag > 110 * u || v > 900 * u) close()
                        else Animatable(drag).animateTo(0f, Motion.bouncy()) { drag = value.coerceAtLeast(0f) }
                    },
                )
                // Its own touches end here, not on the dimmed remote.
                .pointerInput(Unit) { detectTapGestures { } }
                .drawBehind {
                    drawImage(bricks)
                    // Each sign shines on the bricks around it (under every sign, never on its neighbor),
                    // and on the wet street below.
                    plan.signs.forEachIndexed { i, s ->
                        val svc = mine.getOrNull(i) ?: return@forEachIndexed
                        val k = lamp(i)
                        if (k <= 0f) return@forEachIndexed
                        val c = neon(signColor(svc))
                        val big = 1f + 0.7f * swell(svc)
                        glow(c.copy(alpha = 0.40f * k), s.center, (s.width / 2 + 62 * u) * big, (s.height / 2 + 62 * u) * big)
                        glow(c.copy(alpha = 0.34f * k), Offset(s.center.x, plan.street + 6 * u), 46 * u, 58 * u, plan.street)
                    }
                },
        ) {
            mine.forEachIndexed { i, svc ->
                val r = plan.signs.getOrNull(i) ?: return@forEachIndexed
                key(svc.apiId) {
                    NeonSign(
                        svc, r, onNow = svc.apiId == onNow, live = !leaving && picked == null,
                        lamp = { lamp(i) },
                        gone = { picked == svc && fly.value > 0f },
                    ) { pick(svc) }
                }
            }
            Box(Modifier.align(Alignment.TopCenter).padding(top = 11.dp).size(36.dp, 4.dp).clip(Corners.Pill).background(Color.White.copy(alpha = 0.28f)))
            Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp)) {
                AppButton(allAppsLabel(hub), style = ButtonStyle.Quiet, small = true, enabled = picked == null) { all = true }
            }
        }

        // Everything else on the TV: a panel that grows up from the button over the wall.
        AnimatedVisibility(
            all, Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = (1f - rise.value) * size.height },
            enter = expandVertically(tween(420, easing = Motion.Glide), expandFrom = Alignment.Bottom) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(300, easing = Motion.Glide), shrinkTowards = Alignment.Bottom) + fadeOut(tween(220, delayMillis = 60)),
        ) {
            AllApps(hub, Modifier.height((h * 0.80f / u).dp).deafWhile(leaving), onClose = { all = false }) { name, bundle, svc ->
                open(name, svc) { hub.launchBundle(bundle) }
                close()
            }
        }

        // The picked logo, off its sign and into the pad.
        val svc = picked
        val logo = padLogo(svc)
        val pad = port?.rect
        if (svc != null && logo != null && pad != null && NeonApps.flying.value) {
            val sign = plan.signs[mine.indexOf(svc)]
            val from = signLogo(sign, logo, u).translate(0f, h - plan.height)
            val to = padLogoSpot(logo, pad.width / u, pad.height / u).let { Rect(it.left * u, it.top * u, it.right * u, it.bottom * u) }.translate(pad.left - origin.x, pad.top - origin.y)
            Image(
                painterResource(logo.logo), null, contentScale = ContentScale.FillBounds, alpha = 0.94f,
                modifier = Modifier.offset { IntOffset(to.left.roundToInt(), to.top.roundToInt()) }.size((to.width / u).dp, (to.height / u).dp)
                    .graphicsLayer {
                        val p = fly.value
                        val k = lerp(from.width / to.width, 1f, p)
                        scaleX = k; scaleY = k
                        translationX = lerp(from.center.x - to.center.x, 0f, p)
                        translationY = lerp(from.center.y - to.center.y, 0f, p)
                    }.testTag("neon-flight"),
            )
        }
    }
}

private fun allAppsLabel(hub: DeviceHub): String =
    if (hub.isRoku) "All Roku apps" else if (hub.isGoogleTv) "All Google TV apps" else if (hub.isFireTv) "All Fire TV apps" else "All Apple TV apps"

internal fun signColor(svc: StreamingService): Color = padLogo(svc)?.glowColor ?: washColor(svc)

/** Where a sign's logo sits on it: as big as the sign allows, in the middle. */
internal fun signLogo(sign: Rect, logo: PadLogo, u: Float): Rect {
    val lw = logo.w.value * u
    val lh = logo.h.value * u
    val k = minOf((sign.width - 34 * u) / lw, (sign.height - 30 * u) / lh, 1.1f).coerceAtLeast(0.1f)
    return Rect(Offset(sign.center.x - lw * k / 2, sign.center.y - lh * k / 2), Size(lw * k, lh * k))
}

// ------------------------------------------------------------------ one sign

@Composable
private fun NeonSign(
    svc: StreamingService, at: Rect, onNow: Boolean, live: Boolean,
    lamp: () -> Float, gone: () -> Boolean, onClick: () -> Unit,
) {
    val u = LocalDensity.current.density
    val c = remember(svc) { neon(signColor(svc)) }
    val logo = padLogo(svc)
    val shape = RoundedCornerShape(18.dp)
    val p = rememberPress()
    Box(
        Modifier.offset { IntOffset(at.left.roundToInt(), at.top.roundToInt()) }.size((at.width / u).dp, (at.height / u).dp)
            .press(p).testTag("sign-${svc.apiId}"),
    ) {
        // The box it's mounted on, with the tube unlit.
        Box(
            Modifier.matchParentSize().drawBehind {
                val r = CornerRadius(18.dp.toPx())
                drawRoundRect(Color.Black.copy(alpha = 0.45f), Offset(0f, 5.dp.toPx()), size, r)
                drawRoundRect(Color(0xFF0A090F), cornerRadius = r)
                tube(Color(0xFF34313D), 2.dp.toPx())
            },
        )
        // Lit: the tube with a halo made of wider and fainter lines (Android only blurs live from 12).
        Box(
            Modifier.matchParentSize().graphicsLayer { alpha = lamp(); compositingStrategy = CompositingStrategy.ModulateAlpha }.drawBehind {
                drawRoundRect(Brush.radialGradient(listOf(c.copy(alpha = 0.05f), c.copy(alpha = 0.22f)), center, size.maxDimension * 0.62f), cornerRadius = CornerRadius(18.dp.toPx()))
                for ((wide, a) in Halo) tube(c.copy(alpha = a), wide.dp.toPx())
                tube(lerp(c, Color.White, 0.42f), 2.4f.dp.toPx())
            },
        )
        val spot = logo?.let { signLogo(Rect(Offset.Zero, at.size), it, u) }
        if (logo != null && spot != null) {
            val k = spot.width / u / logo.w.value
            val edge = GLOW_EDGE * k
            // Placed by hand: the glow is bigger than the sign, and a plain size would be centered on it instead.
            fun Modifier.on(grow: Dp) = layout { m, _ ->
                val g = grow.toPx()
                val pic = m.measure(Constraints.fixed((spot.width + 2 * g).roundToInt(), (spot.height + 2 * g).roundToInt()))
                layout(0, 0) { pic.place((spot.left - g).roundToInt(), (spot.top - g).roundToInt()) }
            }
            Image(painterResource(logo.logo), null, Modifier.on(0.dp).graphicsLayer { alpha = 0.2f }, contentScale = ContentScale.FillBounds)
            Box(Modifier.matchParentSize().graphicsLayer { alpha = if (gone()) 0f else lamp(); compositingStrategy = CompositingStrategy.ModulateAlpha }) {
                Image(painterResource(logo.glow), null, Modifier.on(edge), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(c))
                Image(painterResource(logo.logo), null, Modifier.on(0.dp), contentScale = ContentScale.FillBounds)
            }
        } else Box(Modifier.matchParentSize().padding(horizontal = 14.dp).graphicsLayer { alpha = 0.2f + 0.8f * lamp() }, contentAlignment = Alignment.Center) {
            FitText(svc.displayName, color = Color.White, fontSize = 22.sp, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold))
        }
        Box(
            Modifier.matchParentSize().clip(shape).pressClick(p, live, onClick).semantics {
                contentDescription = "Open ${svc.displayName}"
                if (onNow) stateDescription = "On now"
            },
        )
        if (onNow) Box(Modifier.align(Alignment.BottomCenter).offset(y = 10.dp).clip(Corners.Pill).background(Palette.Green).padding(horizontal = 9.dp, vertical = 2.dp).clearAndSetSemantics { }) {
            Text("On now", color = Color(0xFF04210C), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
        }
    }
}

/** The halo's lines, widest first: width in dp and strength. */
private val Halo = listOf(20f to 0.05f, 14f to 0.08f, 9f to 0.14f, 5.5f to 0.30f)

/** The tube around a sign. */
private fun DrawScope.tube(color: Color, width: Float) =
    drawRoundRect(color, cornerRadius = CornerRadius(18.dp.toPx()), style = Stroke(width))

/** A soft oval of light around [at], reaching [rx] and [ry]. Nothing of it above [from]. */
private fun DrawScope.glow(color: Color, at: Offset, rx: Float, ry: Float, from: Float = Float.NEGATIVE_INFINITY) = withTransform({
    if (from > Float.NEGATIVE_INFINITY) clipRect(top = from)
    scale(1f, ry / rx, at)
}) { drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = color.alpha * 0.45f), Color.Transparent), at, rx), rx, at) }

/** The bricks, the shade over them and the street, painted once. Every brick is a little different, the same way each time. */
private fun brickWall(w: Int, h: Int, street: Float, u: Float): ImageBitmap {
    val img = ImageBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1))
    val random = kotlin.random.Random(7)
    CanvasDrawScope().draw(Density(u), LayoutDirection.Ltr, Canvas(img), Size(w.toFloat(), h.toFloat())) {
        drawRect(Color(0xFF0B0910))
        val bw = 36 * u
        val bh = 15 * u
        var y = 0f
        var row = 0
        while (y < street) {
            var x = if (row % 2 == 0) 0f else -bw / 2
            while (x < w) {
                val c = Color.hsl(262f + random.nextFloat() * 24f, 0.14f + random.nextFloat() * 0.08f, 0.11f + random.nextFloat() * 0.05f)
                drawRect(c, Offset(x + u, y + u), Size(bw - 2 * u, bh - 2 * u))
                drawRect(Color.White.copy(alpha = 0.03f), Offset(x + u, y + u), Size(bw - 2 * u, u))
                x += bw
            }
            y += bh; row++
        }
        val shade = Color(0xFF07060A)
        drawRect(Brush.verticalGradient(0f to shade.copy(alpha = 0.72f), 0.3f to shade.copy(alpha = 0.16f), 1f to shade.copy(alpha = 0.55f), endY = street), size = Size(size.width, street))
        drawRect(Brush.verticalGradient(listOf(Color(0xFF15131B), Color(0xFF09080C)), street, size.height), Offset(0f, street), Size(size.width, size.height - street))
        drawRect(Color.White.copy(alpha = 0.08f), Offset(0f, street), Size(size.width, 1.5f * u))
    }
    return img
}

// ------------------------------------------------------------------ all apps

/** Every app on the TV, by name. */
@Composable
private fun AllApps(hub: DeviceHub, modifier: Modifier, onClose: () -> Unit, onOpen: (name: String, bundle: String, svc: StreamingService?) -> Unit) {
    val apps by produceState<Map<String, String>?>(null) {
        value = runCatching { hub.installedApps(refresh = true) }.getOrDefault(emptyMap())
    }
    Column(
        modifier.fillMaxWidth().clip(WallTop).background(Color(0xFF111015)).border(1.dp, Color.White.copy(alpha = 0.08f), WallTop)
            .pointerInput(Unit) { detectTapGestures { } }.testTag("all-apps"),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FitText(allAppsLabel(hub), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = Palette.Text)
            AppIconButton(AppIcons.Close, "Close", background = Color.White.copy(alpha = 0.10f), onClick = onClose)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val list = apps
            // Loading: placeholders shaped like the rows below, on the same shimmer as the rest of the app.
            if (list == null) repeat(7) { i ->
                Row(
                    Modifier.fillMaxWidth().clip(Corners.Card).background(Palette.SurfaceHigh).padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(34.dp).skeleton(Corners.Small))
                    Spacer(Modifier.width(12.dp))
                    SkeletonLines(MaterialTheme.typography.bodyLarge, Modifier.weight(1f), width = listOf(0.45f, 0.3f, 0.55f, 0.38f, 0.5f)[i % 5])
                }
            }
            else if (list.isEmpty()) Text("Couldn't get the list of apps from this device.", Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            else list.entries.sortedBy { it.value.lowercase() }.forEachIndexed { i, (bundle, name) ->
                // One of the known streaming apps gets its real icon; anything else its first letter.
                val svc = Services.all.firstOrNull { s -> bundle in s.bundleIds || bundle == "gtv:${s.apiId}" || s.displayName.equals(name, ignoreCase = true) }
                Box(Modifier.arrives(i.coerceAtMost(10))) {
                    SheetRow(
                        name,
                        leading = {
                            if (svc != null) AppIconImage(svc, Corners.Small, Modifier.size(34.dp), fallbackText = 14.sp)
                            else Box(Modifier.size(34.dp).clip(Corners.Small).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
                                Text(name.take(1).uppercase(), fontWeight = FontWeight.Bold, color = Palette.Text)
                            }
                        },
                    ) { Haptics.click(); onOpen(name, bundle, svc) }
                }
            }
        }
    }
}
