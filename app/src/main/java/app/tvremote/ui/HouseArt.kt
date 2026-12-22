package app.tvremote.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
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

/** The whole street scene: sky, hills, the house with its rooms cut open, and the ground. */
internal fun DrawScope.drawHouse(plan: HousePlan, lights: List<RoomLight>) {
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

    val walls = plan.walls
    // Chimney, then the shell: walls and roof in one color, a lighter line along the slopes.
    val cx = walls.center.x + walls.width * 0.27f
    val cy = plan.ridge.y + (walls.top - plan.ridge.y) * 0.22f
    drawRect(Color(0xFF1D2140), Offset(cx, cy), Size(24.dp.toPx(), walls.top - cy))
    drawRoundRect(Color(0xFF2B3159), Offset(cx - 4.dp.toPx(), cy - 4.dp.toPx()), Size(32.dp.toPx(), 8.dp.toPx()), CornerRadius(2.dp.toPx()))
    drawRect(Wall, walls.topLeft, walls.size)
    val eave = 8.dp.toPx()
    drawPath(Path().apply { moveTo(plan.ridge.x, plan.ridge.y); lineTo(walls.right, walls.top + 1f); lineTo(walls.left, walls.top + 1f); close() }, Wall)
    drawPath(
        Path().apply { moveTo(walls.left - eave, walls.top + 5.dp.toPx()); lineTo(plan.ridge.x, plan.ridge.y); lineTo(walls.right + eave, walls.top + 5.dp.toPx()) },
        Trim, style = Stroke(10.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round),
    )

    val attic = atticPath(plan)
    if (plan.rooms.none { it.attic }) {
        // Nobody up there: a dark loft with a small window.
        drawPath(attic, Color(0xFF14172A))
        val c = Offset(plan.atticTop.x, plan.atticTop.y + (plan.atticLeft.y - plan.atticTop.y) * 0.62f)
        drawCircle(Color(0xFF2C3560), 15.dp.toPx(), c)
        drawLine(Wall, c - Offset(15.dp.toPx(), 0f), c + Offset(15.dp.toPx(), 0f), 2.dp.toPx())
        drawLine(Wall, c - Offset(0f, 15.dp.toPx()), c + Offset(0f, 15.dp.toPx()), 2.dp.toPx())
    }
    lights.forEach { l ->
        val path = if (l.room.attic) attic else Path().apply { addRect(l.room.room) }
        clipPath(path) { drawRoom(l) }
    }
}

private fun atticPath(plan: HousePlan) = Path().apply {
    moveTo(plan.atticTop.x, plan.atticTop.y); lineTo(plan.atticRight.x, plan.atticRight.y); lineTo(plan.atticLeft.x, plan.atticLeft.y); close()
}

/** One room, already clipped to its walls: the TV's light on the wall, the furniture against it, and the dark. */
private fun DrawScope.drawRoom(l: RoomLight) {
    val r = l.room.room
    val tv = l.room.tv
    drawRect(Inside, r.topLeft, r.size)
    if (l.level > 0f) {
        val radius = tv.width * 1.55f
        drawCircle(
            Brush.radialGradient(
                0f to l.color.copy(alpha = 0.78f * l.level), 0.45f to l.color.copy(alpha = 0.36f * l.level), 1f to l.color.copy(alpha = 0f),
                center = tv.center, radius = radius,
            ),
            radius, tv.center,
        )
    }
    val u = 1.dp.toPx()
    val floor = r.bottom - 7 * u
    drawRect(Floorboards, Offset(r.left, floor), Size(r.width, 7 * u))
    val stand = floor - tv.bottom
    // Beside its words (many floors), the TV hangs on the wall.
    val hung = !l.room.attic && r.height < 80 * u
    if (stand > 8 * u && !hung) {
        // What the TV stands on.
        val sw = tv.width * 1.16f
        val top = tv.bottom + 3 * u
        drawRect(Wood, Offset(tv.center.x - 5 * u, tv.bottom), Size(10 * u, 4 * u))
        drawRoundRect(Wood, Offset(tv.center.x - sw / 2, top), Size(sw, 5 * u), CornerRadius(2 * u))
        if (floor - top > 9 * u) for (x in listOf(-1, 1)) drawLine(Wood, Offset(tv.center.x + x * (sw / 2 - 8 * u), top), Offset(tv.center.x + x * (sw / 2 - 8 * u), floor), 3 * u)
    }
    // Room for furniture beside the TV's stand, on the left and on the right.
    val side = minOf(tv.left - r.left, r.right - tv.right) - tv.width * 0.08f
    val low = !l.room.attic && r.height < 96 * u
    if (!low) {
        val inset = if (l.room.attic) side * 0.42f else 12 * u
        val room = side - inset - 6 * u
        if (room > 22 * u) {
            furniture(l.room.furniture, r.left + inset, floor, room.coerceAtMost(64 * u), u)
            plant(r.right - inset - 12 * u, floor, u)
            if (!l.room.attic && room > 48 * u) lamp(r.right - inset - 40 * u, floor, u)
        }
    }
    if (l.level > 0f) drawRect(l.color.copy(alpha = 0.16f * l.level), r.topLeft, r.size)
    if (l.level < 1f) drawRect(Color(0xFF0B0F24).copy(alpha = 0.44f * (1f - l.level)), r.topLeft, r.size)
}

private fun DrawScope.furniture(kind: Furniture, x: Float, floor: Float, w: Float, u: Float) {
    when (kind) {
        Furniture.SOFA -> {
            drawRoundRect(Cloth, Offset(x, floor - 34 * u), Size(16 * u, 34 * u), CornerRadius(8 * u))
            drawRoundRect(Cloth, Offset(x, floor - 19 * u), Size(minOf(w, 48 * u), 19 * u), CornerRadius(5 * u))
            drawLine(Edge.copy(alpha = 0.7f), Offset(x + 6 * u, floor - 34 * u), Offset(x + 12 * u, floor - 34 * u), 1.5f * u, StrokeCap.Round)
        }
        Furniture.BED -> {
            drawRoundRect(Wood, Offset(x - 3 * u, floor - 36 * u), Size(6 * u, 36 * u), CornerRadius(3 * u))
            drawRoundRect(Cloth, Offset(x, floor - 18 * u), Size(minOf(w, 60 * u), 18 * u), CornerRadius(4 * u))
            drawRoundRect(Color(0xFF7B82AD), Offset(x + 4 * u, floor - 24 * u), Size(15 * u, 8 * u), CornerRadius(4 * u))
        }
        Furniture.DESK -> {
            val dw = minOf(w, 46 * u)
            drawRect(Wood, Offset(x, floor - 28 * u), Size(dw, 4 * u))
            for (e in listOf(4 * u, dw - 4 * u)) drawLine(Wood, Offset(x + e, floor - 26 * u), Offset(x + e, floor), 3 * u)
            drawLine(Edge.copy(alpha = 0.7f), Offset(x + 10 * u, floor - 28 * u), Offset(x + 15 * u, floor - 42 * u), 2 * u)
            drawCircle(Color(0xFFC3C9EA), 4 * u, Offset(x + 16 * u, floor - 43 * u))
        }
    }
}

private fun DrawScope.lamp(x: Float, floor: Float, u: Float) {
    drawLine(Color(0xFF3A566A), Offset(x, floor), Offset(x, floor - 56 * u), 2.5f * u)
    drawPath(
        Path().apply { moveTo(x - 7 * u, floor - 70 * u); lineTo(x + 7 * u, floor - 70 * u); lineTo(x + 12 * u, floor - 53 * u); lineTo(x - 12 * u, floor - 53 * u); close() },
        Color(0xFFB9C4DA),
    )
}

private fun DrawScope.plant(x: Float, floor: Float, u: Float) {
    drawPath(Path().apply { moveTo(x - 8 * u, floor - 13 * u); lineTo(x + 8 * u, floor - 13 * u); lineTo(x + 6 * u, floor); lineTo(x - 6 * u, floor); close() }, Color(0xFF375469))
    fun leaf(dx: Float, h: Float, bend: Float) = drawPath(
        Path().apply {
            moveTo(x, floor - 12 * u)
            quadraticTo(x + dx * 0.2f - bend, floor - h * 0.7f, x + dx, floor - h)
            quadraticTo(x + dx * 0.9f + bend, floor - h * 0.55f, x, floor - 12 * u)
            close()
        },
        Leaf,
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

/** Another of your houses, down the street. */
internal fun DrawScope.drawLittleHouse(lit: Boolean) {
    val w = size.width; val h = size.height
    val window = if (lit) Color(0xFFFFD98A) else Color(0xFF151930)
    drawPath(Path().apply { moveTo(w * 0.14f, h); lineTo(w * 0.14f, h * 0.44f); lineTo(w * 0.5f, h * 0.1f); lineTo(w * 0.86f, h * 0.44f); lineTo(w * 0.86f, h); close() }, Color(0xFF2B3258))
    drawPath(
        Path().apply { moveTo(w * 0.04f, h * 0.5f); lineTo(w * 0.5f, h * 0.07f); lineTo(w * 0.96f, h * 0.5f) },
        Trim, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round),
    )
    drawRect(Color(0xFF151930), Offset(w * 0.41f, h * 0.62f), Size(w * 0.18f, h * 0.38f))
    for (x in listOf(0.22f, 0.66f)) drawRect(window, Offset(w * x, h * 0.56f), Size(w * 0.13f, h * 0.15f))
}
