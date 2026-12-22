package app.tvremote.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp

/** The light in one room: its color, and how bright (0 is dark). */
internal class RoomLight(val room: PlacedRoom, val color: Color, val level: Float)

private val Wall = Color(0xFF363C63)
private val Trim = Color(0xFF525A8C)
private val Inside = Color(0xFF1B1F33)
private val Floorboards = Color(0xFF2C2F4A)
private val Wood = Color(0xFF343A5C)
private val Cloth = Color(0xFF424A73)
private val Edge = Color(0xFF8A93C9)
private val Leaf = Color(0xFF2F6B62)

/** Stars, as parts of the width and of the sky. */
private val Stars = listOf(0.10f to 0.36f, 0.22f to 0.20f, 0.15f to 0.09f, 0.62f to 0.25f, 0.92f to 0.06f, 0.90f to 0.46f, 0.06f to 0.58f, 0.29f to 0.42f, 0.94f to 0.24f, 0.67f to 0.34f)

/** The rooms' walls by daylight, one after another. By night they're all [Inside]. */
private val DayWalls = intArrayOf(0x46618a, 0x486878, 0x5d5584, 0x4a5a87)

/** The house's colors in one light: by day its own paint, by night the blue of the moon. */
private class Paints(val m: HouseMoment?) {
    val day = m?.day ?: 0f
    val dark = 1f - day
    fun of(day: Int, night: Color): Color = if (m == null) night else Color(0xFF000000.toInt() or m.tone(day, night.toArgb() and 0xFFFFFF))
}

/** The street on a plain night, for a picture of the house that keeps no clock (see [MoveIn]). */
private fun DrawScope.drawNightStreet(plan: HousePlan) {
    val w = size.width
    val g = plan.ground
    // Drawn past the edges, for the moment the camera is still moving.
    drawRect(Brush.verticalGradient(listOf(Color(0xFF0A0E22), Color(0xFF2A3157)), startY = 0f, endY = g), Offset(-w, -size.height), Size(w * 3, size.height + g))
    Stars.forEachIndexed { i, (x, y) -> drawCircle(Color.White.copy(alpha = 0.7f), (if (i % 3 == 0) 1.5f else 0.9f).dp.toPx(), Offset(w * x, g * y * 0.72f)) }
    val moon = Offset(w * 0.86f, plan.ridge.y + 4.dp.toPx())
    val disc = Path().apply { addOval(Rect(moon, 19.dp.toPx())) }
    val shade = Path().apply { addOval(Rect(moon + Offset(8.dp.toPx(), -6.dp.toPx()), 17.dp.toPx())) }
    drawPath(Path.combine(androidx.compose.ui.graphics.PathOperation.Difference, disc, shade), Color(0xFFF3EFDC))
    val hills = Path().apply {
        moveTo(-w, g); lineTo(-w, g - 60.dp.toPx())
        quadraticTo(0f, g - 110.dp.toPx(), w * 0.4f, g - 56.dp.toPx())
        quadraticTo(w * 0.9f, g - 92.dp.toPx(), w * 2, g - 60.dp.toPx())
        lineTo(w * 2, g); close()
    }
    drawPath(hills, Color(0xFF171C38))
    drawRect(Color(0xFF0D1020), Offset(-w, g), Size(w * 3, size.height * 2))
    drawLine(Color(0xFF39426F), Offset(-w, g), Offset(w * 2, g), 2.dp.toPx())
}

/**
 * The house with its rooms cut open. With a moment, it stands in that light and only the house is
 * drawn (its surroundings are [drawSurroundings]); without one it's night, sky and street included.
 */
internal fun DrawScope.drawHouse(plan: HousePlan, lights: List<RoomLight>, m: HouseMoment? = null) {
    val p = Paints(m)
    val snow = m?.snow == true
    if (m == null) drawNightStreet(plan)
    val walls = plan.walls
    // Chimney, then the shell: walls and roof in one color, a lighter line along the slopes.
    val cx = walls.center.x + walls.width * 0.27f
    val cy = plan.ridge.y + (walls.top - plan.ridge.y) * 0.22f
    drawRect(p.of(0x96604f, Color(0xFF1D2140)), Offset(cx, cy), Size(24.dp.toPx(), walls.top - cy))
    if (m != null) drawRect(p.of(0x7b4c40, Color(0xFF181B36)), Offset(cx, cy), Size(8.dp.toPx(), walls.top - cy))
    drawRoundRect(p.of(0xb9806b, Color(0xFF2B3159)), Offset(cx - 4.dp.toPx(), cy - 4.dp.toPx()), Size(32.dp.toPx(), 8.dp.toPx()), CornerRadius(2.dp.toPx()))
    if (snow) drawRoundRect(p.of(0xffffff, SnowNight), Offset(cx - 5.dp.toPx(), cy - 10.dp.toPx()), Size(34.dp.toPx(), 7.dp.toPx()), CornerRadius(3.5.dp.toPx()))
    val wall = p.of(0xece3d2, Wall)
    drawRect(wall, walls.topLeft, walls.size)
    val eave = 8.dp.toPx()
    drawPath(Path().apply { moveTo(plan.ridge.x, plan.ridge.y); lineTo(walls.right, walls.top + 1f); lineTo(walls.left, walls.top + 1f); close() }, wall)
    drawPath(
        Path().apply { moveTo(walls.left - eave, walls.top + 5.dp.toPx()); lineTo(plan.ridge.x, plan.ridge.y); lineTo(walls.right + eave, walls.top + 5.dp.toPx()) },
        p.of(0xb4553e, Trim), style = Stroke(10.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round),
    )
    if (snow) drawRoofSnow(plan, eave, p)

    val attic = atticPath(plan)
    if (plan.rooms.none { it.attic }) {
        // Nobody up there: a dark loft with a small window.
        drawPath(attic, p.of(0x4a5a87, Color(0xFF14172A)))
        val c = Offset(plan.atticTop.x, plan.atticTop.y + (plan.atticLeft.y - plan.atticTop.y) * 0.62f)
        drawCircle(p.of(0x9cc7e6, Color(0xFF2C3560)), 15.dp.toPx(), c)
        drawLine(wall, c - Offset(15.dp.toPx(), 0f), c + Offset(15.dp.toPx(), 0f), 2.dp.toPx())
        drawLine(wall, c - Offset(0f, 15.dp.toPx()), c + Offset(0f, 15.dp.toPx()), 2.dp.toPx())
    }
    // One tree, in the first room with space for it.
    val tree = if (m?.look == HouseLook.CHRISTMAS) plan.rooms.firstOrNull { lampSpot(it, density) != null } else null
    lights.forEachIndexed { i, l ->
        val path = if (l.room.attic) attic else Path().apply { addRect(l.room.room) }
        clipPath(path) { drawRoom(l, p, DayWalls[i % DayWalls.size], tree === l.room) }
    }
}

private fun atticPath(plan: HousePlan) = Path().apply {
    moveTo(plan.atticTop.x, plan.atticTop.y); lineTo(plan.atticRight.x, plan.atticRight.y); lineTo(plan.atticLeft.x, plan.atticLeft.y); close()
}

private val SnowNight = Color(0xFF93A1D3)

/** Snow along the slopes, and icicles under them. */
private fun DrawScope.drawRoofSnow(plan: HousePlan, eave: Float, p: Paints) {
    val u = 1.dp.toPx()
    val top = plan.ridge
    val foot = plan.walls.top + 5 * u
    val out = plan.walls.right + eave - top.x
    drawPath(
        Path().apply { moveTo(top.x - out + u, foot - 7 * u); lineTo(top.x, top.y - 6 * u); lineTo(top.x + out - u, foot - 7 * u) },
        p.of(0xffffff, SnowNight), style = Stroke(7 * u, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    val ice = p.of(0xe5f3ff, Color(0xFFAEBBE8)).copy(alpha = 0.85f)
    repeat(10) { i ->
        val t = (i + 0.5f) / 10
        val x = top.x + (if (i % 2 == 0) -out else out) * t
        val y = top.y + (foot - top.y) * t
        drawPath(Path().apply { moveTo(x - 2.5f * u, y + 5 * u); lineTo(x + 2.5f * u, y + 5 * u); lineTo(x, y + (12 + (i * 5) % 7) * u); close() }, ice)
    }
}

/** Where a room's floor lamp stands, if it has space for one: under the roof, or beside a small TV, it doesn't. */
internal fun lampSpot(r: PlacedRoom, dp: Float): Offset? {
    val room = r.room
    if (r.attic || room.height < 96 * dp) return null
    val side = minOf(r.tv.left - room.left, room.right - r.tv.right) - r.tv.width * 0.08f
    return if (side - 18 * dp > 48 * dp) Offset(room.right - 52 * dp, room.bottom - 7 * dp) else null
}

/** One room, already clipped to its walls: the TV's light on the wall, the furniture against it, and the dark. */
private fun DrawScope.drawRoom(l: RoomLight, p: Paints, paint: Int, tree: Boolean) {
    val r = l.room.room
    val tv = l.room.tv
    drawRect(p.of(paint, Inside), r.topLeft, r.size)
    val m = p.m
    if (m != null && m.sunUp && m.day > 0.25f) {
        // Daylight falls in from the sun's side.
        val from = if (m.morning) r.left else r.right
        val way = if (m.morning) r.width else -r.width
        drawPath(
            Path().apply { moveTo(from, r.top); lineTo(from + way * 0.34f, r.top); lineTo(from + way * 0.8f, r.bottom); lineTo(from + way * 0.25f, r.bottom); close() },
            Color(0xFF000000.toInt() or mix(0xfff6d8, 0xffb070, m.warm)).copy(alpha = 0.13f * m.day + 0.12f * m.warm),
        )
    }
    // A lit TV colors a dark room, and barely shows on a sunny wall.
    val level = l.level * (1f - 0.5f * p.day)
    if (level > 0f) {
        val radius = tv.width * 1.55f
        drawCircle(
            Brush.radialGradient(
                0f to l.color.copy(alpha = 0.78f * level), 0.45f to l.color.copy(alpha = 0.36f * level), 1f to l.color.copy(alpha = 0f),
                center = tv.center, radius = radius,
            ),
            radius, tv.center,
        )
    }
    val u = 1.dp.toPx()
    val floor = r.bottom - 7 * u
    val wood = p.of(0x7d5338, Wood)
    drawRect(p.of(0xa8764e, Floorboards), Offset(r.left, floor), Size(r.width, 7 * u))
    val stand = floor - tv.bottom
    // Beside its words (many floors), the TV hangs on the wall.
    val hung = !l.room.attic && r.height < 80 * u
    if (stand > 8 * u && !hung) {
        // What the TV stands on.
        val sw = tv.width * 1.16f
        val top = tv.bottom + 3 * u
        drawRect(wood, Offset(tv.center.x - 5 * u, tv.bottom), Size(10 * u, 4 * u))
        drawRoundRect(wood, Offset(tv.center.x - sw / 2, top), Size(sw, 5 * u), CornerRadius(2 * u))
        if (floor - top > 9 * u) for (x in listOf(-1, 1)) drawLine(wood, Offset(tv.center.x + x * (sw / 2 - 8 * u), top), Offset(tv.center.x + x * (sw / 2 - 8 * u), floor), 3 * u)
    }
    // Room for furniture beside the TV's stand, on the left and on the right.
    val side = minOf(tv.left - r.left, r.right - tv.right) - tv.width * 0.08f
    val low = !l.room.attic && r.height < 96 * u
    if (!low) {
        val inset = if (l.room.attic) side * 0.42f else 12 * u
        val room = side - inset - 6 * u
        if (room > 22 * u) {
            furniture(l.room.furniture, r.left + inset, floor, room.coerceAtMost(64 * u), u, p)
            plant(r.right - inset - 12 * u, floor, u, p)
            lampSpot(l.room, u)?.let { if (tree) christmasTree(it.x, floor, u, p) else lamp(it.x, floor, u, p) }
        }
    }
    if (l.level > 0f) drawRect(l.color.copy(alpha = 0.16f * level), r.topLeft, r.size)
    if (l.level < 1f) drawRect(Color(0xFF0B0F24).copy(alpha = (0.1f + 0.34f * p.dark) * (1f - l.level)), r.topLeft, r.size)
}

private fun DrawScope.furniture(kind: Furniture, x: Float, floor: Float, w: Float, u: Float, p: Paints) {
    val wood = p.of(0x7d5338, Wood); val cloth = p.of(0xc06a4e, Cloth); val edge = p.of(0xe59a7e, Edge)
    when (kind) {
        Furniture.SOFA -> {
            drawRoundRect(cloth, Offset(x, floor - 34 * u), Size(16 * u, 34 * u), CornerRadius(8 * u))
            drawRoundRect(cloth, Offset(x, floor - 19 * u), Size(minOf(w, 48 * u), 19 * u), CornerRadius(5 * u))
            drawLine(edge.copy(alpha = 0.7f), Offset(x + 6 * u, floor - 34 * u), Offset(x + 12 * u, floor - 34 * u), 1.5f * u, StrokeCap.Round)
        }
        Furniture.BED -> {
            drawRoundRect(wood, Offset(x - 3 * u, floor - 36 * u), Size(6 * u, 36 * u), CornerRadius(3 * u))
            drawRoundRect(cloth, Offset(x, floor - 18 * u), Size(minOf(w, 60 * u), 18 * u), CornerRadius(4 * u))
            drawRoundRect(p.of(0xf3e6d6, Color(0xFF7B82AD)), Offset(x + 4 * u, floor - 24 * u), Size(15 * u, 8 * u), CornerRadius(4 * u))
        }
        Furniture.DESK -> {
            val dw = minOf(w, 46 * u)
            drawRect(wood, Offset(x, floor - 28 * u), Size(dw, 4 * u))
            for (e in listOf(4 * u, dw - 4 * u)) drawLine(wood, Offset(x + e, floor - 26 * u), Offset(x + e, floor), 3 * u)
            drawLine(edge.copy(alpha = 0.7f), Offset(x + 10 * u, floor - 28 * u), Offset(x + 15 * u, floor - 42 * u), 2 * u)
            drawCircle(p.of(0xf1e2bd, Color(0xFFC3C9EA)), 4 * u, Offset(x + 16 * u, floor - 43 * u))
        }
    }
}

/** At Christmas, where the lamp was. Its lights twinkle in [drawDecorations]. */
private fun DrawScope.christmasTree(x: Float, floor: Float, u: Float, p: Paints) {
    drawRect(p.of(0x7a4c31, Color(0xFF3B3346)), Offset(x - 3 * u, floor - 13 * u), Size(6 * u, 13 * u))
    for (i in 0 until 3) drawPath(
        Path().apply { moveTo(x, floor + (-88 + i * 18) * u); lineTo(x - (13 + i * 6) * u, floor + (-52 + i * 20) * u); lineTo(x + (13 + i * 6) * u, floor + (-52 + i * 20) * u); close() },
        when (i) { 0 -> p.of(0x3f9155, Color(0xFF2B6B56)); 1 -> p.of(0x35814a, Color(0xFF25604D)); else -> p.of(0x2c7040, Color(0xFF205444)) },
    )
}

private fun DrawScope.lamp(x: Float, floor: Float, u: Float, p: Paints) {
    drawLine(p.of(0x6f6a62, Color(0xFF3A566A)), Offset(x, floor), Offset(x, floor - 56 * u), 2.5f * u)
    drawPath(
        Path().apply { moveTo(x - 7 * u, floor - 70 * u); lineTo(x + 7 * u, floor - 70 * u); lineTo(x + 12 * u, floor - 53 * u); lineTo(x - 12 * u, floor - 53 * u); close() },
        p.of(0xf1e2bd, Color(0xFFB9C4DA)),
    )
}

private fun DrawScope.plant(x: Float, floor: Float, u: Float, p: Paints) {
    drawPath(Path().apply { moveTo(x - 8 * u, floor - 13 * u); lineTo(x + 8 * u, floor - 13 * u); lineTo(x + 6 * u, floor); lineTo(x - 6 * u, floor); close() }, p.of(0xd8895c, Color(0xFF375469)))
    fun leaf(dx: Float, h: Float, bend: Float) = drawPath(
        Path().apply {
            moveTo(x, floor - 12 * u)
            quadraticTo(x + dx * 0.2f - bend, floor - h * 0.7f, x + dx, floor - h)
            quadraticTo(x + dx * 0.9f + bend, floor - h * 0.55f, x, floor - 12 * u)
            close()
        },
        p.of(0x57a35c, Leaf),
    )
    leaf(-11 * u, 34 * u, 4 * u); leaf(1 * u, 41 * u, 5 * u); leaf(11 * u, 32 * u, 4 * u)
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

/** Another of your houses, down the street, in the same light. */
internal fun DrawScope.drawLittleHouse(lit: Boolean, m: HouseMoment? = null) {
    val p = Paints(m)
    val w = size.width; val h = size.height
    val window = if (lit) Color(0xFFFFD98A) else p.of(0x6d87a8, Color(0xFF151930))
    drawPath(Path().apply { moveTo(w * 0.14f, h); lineTo(w * 0.14f, h * 0.44f); lineTo(w * 0.5f, h * 0.1f); lineTo(w * 0.86f, h * 0.44f); lineTo(w * 0.86f, h); close() }, p.of(0xd9cfbf, Color(0xFF2B3258)))
    drawPath(
        Path().apply { moveTo(w * 0.04f, h * 0.5f); lineTo(w * 0.5f, h * 0.07f); lineTo(w * 0.96f, h * 0.5f) },
        p.of(0xb4553e, Trim), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round),
    )
    if (m?.snow == true) drawPath(
        Path().apply { moveTo(w * 0.07f, h * 0.43f); lineTo(w * 0.5f, h * 0.03f); lineTo(w * 0.93f, h * 0.43f) },
        p.of(0xffffff, SnowNight), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawRect(p.of(0x6d5548, Color(0xFF151930)), Offset(w * 0.41f, h * 0.62f), Size(w * 0.18f, h * 0.38f))
    for (x in listOf(0.22f, 0.66f)) drawRect(window, Offset(w * x, h * 0.56f), Size(w * 0.13f, h * 0.15f))
}
