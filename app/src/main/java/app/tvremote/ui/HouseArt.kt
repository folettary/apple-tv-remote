package app.tvremote.ui

import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The light in one room: its color, and how bright (0 is dark). */
internal class RoomLight(val room: PlacedRoom, val color: Color, val level: Float)

/**
 * The house where it stands: the scene behind it, its rooms in their [lights], and the decorations.
 * Each is its own layer, so the house itself is drawn again only when its lights change. For the
 * moment it takes to paint a house that hasn't been shown yet, there's a plain one.
 */
@Composable
internal fun HouseScenery(plan: HousePlan, moment: HouseMoment, time: () -> Float, lawn: DrawScope.() -> Lawn?, lights: () -> List<RoomLight>) {
    val paints = rememberHousePaints(plan, moment)
    val shown = remember { Animatable(if (paints != null) 1f else 0f) }
    LaunchedEffect(paints != null) { if (paints != null) shown.animateTo(1f, tween(260)) else shown.snapTo(0f) }
    if (shown.value < 1f || paints == null) Box(Modifier.fillMaxSize().graphicsLayer().drawBehind { drawSketch(plan, moment); drawLights(plan, lights(), moment) })
    if (paints != null) Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }) {
        Box(Modifier.fillMaxSize().graphicsLayer().drawBehind { drawSurroundings(paints, moment, time()) })
        Box(Modifier.fillMaxSize().graphicsLayer().drawBehind { drawHouse(paints, lights(), moment) })
        Box(Modifier.fillMaxSize().graphicsLayer().drawBehind { drawDecorations(paints, moment, time(), lawn()) })
    }
}

/** The paintings for a house in this look, or null until they're done. A new look replaces the last one when it's ready. */
@Composable
internal fun rememberHousePaints(plan: HousePlan, moment: HouseMoment): HousePaints? {
    val u = LocalDensity.current.density
    val last = remember { arrayOf<HousePaints?>(null) }
    var paints by remember(plan, moment.look, moment.season, u) { mutableStateOf(HouseStudio.ready(plan, moment, u) ?: if (HouseStudio.atOnce) HouseStudio.paint(plan, moment, u) else null) }
    LaunchedEffect(plan, moment.look, moment.season, u) {
        if (paints != null) return@LaunchedEffect
        delay(40) // a drawer finds its size in its first frames
        paints = withContext(Dispatchers.Default) { HouseStudio.paint(plan, moment, u) }
    }
    paints?.let { last[0] = it }
    return paints ?: last[0]?.takeIf { it.u == u && it.shows(plan) }
}

/** The house with its rooms cut open, in the light of the moment. */
internal fun DrawScope.drawHouse(p: HousePaints, lights: List<RoomLight>, m: HouseMoment) {
    onStage(p, m, -1f) { pen.c.drawRect(-20f, l.ridge - 18, size.width / p.u + 20, l.g + 62, light.home) }
    drawLights(p.lines.plan, lights, m)
}

/** A house in a few flat shapes, in the same place and the same light. */
private fun DrawScope.drawSketch(plan: HousePlan, m: HouseMoment) {
    fun of(day: Int, night: Int) = Color(argb(m.tone(day, night)))
    val sky = m.sky(); val w = size.width; val u = density; val walls = plan.walls
    drawRect(Brush.verticalGradient(sky.map { Color(argb(it)) }, 0f, plan.ground), Offset(-w, -plan.ground), androidx.compose.ui.geometry.Size(w * 3, plan.ground * 2))
    val ground = when (m.season) { Season.WINTER -> of(0xe8effb, 0x66749f); Season.FALL -> of(0x9a8c4c, 0x2c3245); else -> of(0x67a94f, 0x1f3a40) }
    drawRect(ground, Offset(-w, plan.ground), androidx.compose.ui.geometry.Size(w * 3, size.height * 2))
    val wall = of(0xe6dac4, 0x53597f)
    drawRect(wall, walls.topLeft, walls.size)
    drawPath(Path().apply { moveTo(plan.ridge.x, plan.ridge.y); lineTo(walls.right, walls.top + 1); lineTo(walls.left, walls.top + 1); close() }, wall)
    drawPath(Path().apply { moveTo(walls.left - 8 * u, walls.top + 5 * u); lineTo(plan.ridge.x, plan.ridge.y); lineTo(walls.right + 8 * u, walls.top + 5 * u) }, if (m.snow) of(0xf4f7ff, 0x8390c0) else of(0x9c4a38, 0x453a5a), style = Stroke(10 * u))
    val room = of(0x56698a, 0x242a48)
    drawPath(atticPath(plan), room)
    plan.rooms.forEach { if (!it.attic) drawRect(room, it.room.topLeft, it.room.size) }
}

private fun atticPath(plan: HousePlan) = Path().apply { moveTo(plan.atticTop.x, plan.atticTop.y); lineTo(plan.atticRight.x, plan.atticRight.y); lineTo(plan.atticLeft.x, plan.atticLeft.y); close() }

/** What falls into the rooms: sun from outside, the TVs' light, and the dark. */
private fun DrawScope.drawLights(plan: HousePlan, lights: List<RoomLight>, m: HouseMoment) {
    val c = drawContext.canvas.nativeCanvas
    val pen = Pen(c); val u = density
    val round = Paint(Paint.ANTI_ALIAS_FLAG)
    c.save(); c.scale(u, u)
    for (l in lights) {
        val r = l.room.room.let { android.graphics.RectF(it.left / u, it.top / u, it.right / u, it.bottom / u) }
        val tv = l.room.tv.let { android.graphics.RectF(it.left / u, it.top / u, it.right / u, it.bottom / u) }
        val v = l.color.toArgb() and 0xffffff
        c.save()
        if (l.room.attic) c.clipPath(android.graphics.Path().apply { moveTo(plan.atticTop.x / u, plan.atticTop.y / u); lineTo(plan.atticRight.x / u, plan.atticRight.y / u); lineTo(plan.atticLeft.x / u, plan.atticLeft.y / u); close() }) else c.clipRect(r)
        if (m.sunUp && m.day > 0.25f) {
            // Two panes of sun on the wall, from the sun's side.
            val e = if (m.morning) 1f else -1f; val from = if (m.morning) r.left else r.right; val w = r.width(); val a = 0.16f * m.day + 0.2f * m.warm; val sun = mix(0xfff0c8, 0xff9d58, m.warm)
            val s = pen.ramp(from, r.top, from + e * w * 0.8f, r.bottom, floatArrayOf(0f, 1f), argb(sun, a * 1.25f), argb(sun, a * 0.4f))
            for (q in floatArrayOf(0.1f, 0.29f)) pen.path(android.graphics.Path().apply { moveTo(from + e * w * q, r.top); lineTo(from + e * w * (q + 0.16f), r.top); lineTo(from + e * w * (q + 0.5f), r.bottom); lineTo(from + e * w * (q + 0.34f), r.bottom); close() }, s)
        }
        // A lit room keeps its colors; a dark one waits for its TV.
        pen.rect(r.left, r.top, r.width(), r.height(), 0x070a1e, between(between(0.42f, 0.16f, m.day), 0.1f, l.level))
        // The TV colors a dark room, and barely shows on a sunny wall.
        val level = l.level * between(1f, 0.5f, m.day)
        if (level > 0f) {
            val x = tv.centerX(); val y = tv.centerY()
            for ((size, tone, a) in listOf(Triple(1.7f, v, 0.8f), Triple(1.05f, mix(v, Snow, 0.3f), 0.45f))) {
                val far = tv.width() * size
                round.shader = RadialGradient(x, y, far, intArrayOf(argb(tone, a * level), argb(tone, a * level * 0.36f), argb(tone, a * level * 0.09f), argb(tone, 0f)), floatArrayOf(0f, 0.33f, 0.62f, 1f), Shader.TileMode.CLAMP)
                round.blendMode(); c.drawCircle(x, y, far, round)
            }
            // and shines on the floor in front of it
            val floor = r.bottom; val s = pen.ramp(0f, floor - 14, 0f, floor, floatArrayOf(0f, 1f), argb(v, 0.08f * level), argb(v, 0.4f * level)); val w = tv.width()
            if (floor - tv.bottom > 10) pen.path(android.graphics.Path().apply { moveTo(tv.left + 6, floor - 12); lineTo(tv.right - 6, floor - 12); lineTo(tv.right + w * 0.25f, floor); lineTo(tv.left - w * 0.25f, floor); close() }, s)
        }
        // A little shade behind the words, whatever the hour.
        val words = l.room.label
        if (!l.room.attic) pen.contact(words.left / u + 26, words.top / u + 12, minOf(110f, r.width() * 0.8f), 44f, 0.5f, 0x080b20)
        c.restore()
    }
    c.restore()
}
/** Light adds up. */
private fun Paint.blendMode() { xfermode = LightAdds }
private val LightAdds = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)

/** The shine on a TV's glass. */
internal fun Modifier.glass(): Modifier = drawWithCache {
    val shine = Brush.linearGradient(0f to Color(0x20CFDCFF), 0.5f to Color(0x08CFDCFF), 0.52f to Color(0x00CFDCFF), start = Offset.Zero, end = Offset(size.width * 0.6f, size.height))
    onDrawWithContent { drawContent(); drawRect(shine) }
}

/** Where a room's floor lamp stands, if it has space for one: under the roof, or beside a small TV, it doesn't. */
internal fun lampSpot(r: PlacedRoom, dp: Float): Offset? {
    val room = r.room
    if (r.attic || room.height < 96 * dp) return null
    val side = minOf(r.tv.left - room.left, room.right - r.tv.right) - r.tv.width * 0.08f
    return if (side - 18 * dp > 48 * dp) Offset(room.right - 52 * dp, room.bottom - 7 * dp) else null
}

/** A bright line around the room under your finger. */
internal fun DrawScope.drawRoomEdge(plan: HousePlan, r: PlacedRoom, color: Color) {
    val line = Stroke(2.5.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round)
    if (!r.attic) { drawRoundRect(color, cornerRadius = CornerRadius(3.dp.toPx()), style = line); return }
    // Drawn in the attic room's own box.
    val o = r.room.topLeft
    drawPath(
        Path().apply { (plan.atticTop - o).let { moveTo(it.x, it.y) }; (plan.atticRight - o).let { lineTo(it.x, it.y) }; (plan.atticLeft - o).let { lineTo(it.x, it.y) }; close() },
        color, style = line,
    )
}

/** Another of your houses, down the street, in the same light. Drawn 46 by 44. */
internal fun DrawScope.drawLittleHouse(lit: Boolean, m: HouseMoment) {
    val c = drawContext.canvas.nativeCanvas
    val pen = Pen(c)
    fun t(v: Int) = m.tone(v, mix(0, v, 0.42f).let { mix(it, 0x2b3c80, 0.25f) })
    c.save(); c.scale(size.width / 48, size.height / 48)
    pen.contact(24f, 47f, 28f, 5f, 0.45f)
    val wall = t(0xeadfcb); pen.box(33f, 3f, 5f, 14f, t(0x96604f)); pen.poly(wall, 6f, 47f, 6f, 21f, 24f, 5f, 42f, 21f, 42f, 47f)
    for (i in 0 until 9) pen.rect(6f, 21f + i * 3, 36f, 0.5f, darker(wall), 0.35f)
    val roof = t(0xa34a38); fun slope(v: Int, w: Float, up: Float) = pen.seg(v, w, 1.5f, 24 - up, 24f, 4 - up, 46.5f, 24 - up)
    slope(darker(roof, 0.3f), 4f, 0f); slope(roof, 2.6f, 1f)
    if (m.snow) { slope(t(0xc3d2ee), 3.8f, 2.4f); slope(t(Snow), 2.4f, 3f); pen.line(t(Snow), 2.4f, 33.5f, 2.4f, 37.5f, 2.4f) }
    val glass = if (lit) 0xffd98a else t(0x6d87a8); val frame = t(0xfff7e8)
    pen.box(19.5f, 30f, 9f, 17f, t(0x7a4a38), 1f); pen.flat(26.5f, 39f, 0.7f, t(0xf0c25a))
    for (x in floatArrayOf(9.5f, 31.5f)) {
        if (lit) pen.glow(x + 3.5f, 31f, 14f, 0xffc45a, 0.5f)
        pen.rect(x - 0.8f, 26.2f, 8.6f, 9.6f, frame); pen.rect(x, 27f, 7f, 8f, glass); pen.line(frame, 0.7f, x + 3.5f, 27f, x + 3.5f, 35f); pen.line(frame, 0.7f, x, 31f, x + 7, 31f)
    }
    pen.flat(24f, 16f, 3f, glass)
    c.restore()
}
