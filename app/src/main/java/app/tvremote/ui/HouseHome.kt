package app.tvremote.ui

import android.graphics.Path
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/* The house itself, painted for one plan: chimney, siding, shingles, the snow on them, and the rooms. All in dp. */

/** A plan's measures in dp, as the painters want them. */
internal class Lines(val plan: HousePlan, dp: Float) {
    val g = plan.ground / dp
    val cx = plan.ridge.x / dp
    val ridge = plan.ridge.y / dp
    val top = plan.walls.top / dp
    val left = plan.walls.left / dp
    val right = plan.walls.right / dp
    /** Half the roof's width with its eaves, its height, its slope and the length of a side. */
    val rw = right + 8 - cx
    val rh = top + 5 - ridge
    val slope = atan2(rh, rw)
    val side = hypot(rw, rh)
    val chimney = cx + (right - left) * 0.27f
    val chimneyTop = ridge + (top - ridge) * 0.22f
    /** The chimney pots, where smoke comes out. */
    val pots = chimneyTop - 11
    val atticTop = plan.atticTop.y / dp
    val atticHalf = (plan.atticRight.x - plan.atticLeft.x) / 2 / dp
    val attic = Path().apply { moveTo(cx, atticTop); lineTo(cx + atticHalf, top); lineTo(cx - atticHalf, top); close() }
    val rooms = plan.rooms.map { r -> Place(r, RectF(r.room.left / dp, r.room.top / dp, r.room.right / dp, r.room.bottom / dp), RectF(r.tv.left / dp, r.tv.top / dp, r.tv.right / dp, r.tv.bottom / dp)) }
    /** Where the lamp stands, or the Christmas tree: in the first room with space for it. */
    val tree = plan.rooms.firstNotNullOfOrNull { r -> lampSpot(r, dp) }?.let { it.x / dp to it.y / dp }
    /** Above the words of the room under the roof, if there's space for a wreath. */
    val wreath: Float? = plan.rooms.firstOrNull { it.attic }?.let { it.label.top / dp - 25 }?.takeIf { it - ridge > 52 }

    /** Is a point on the house (or within [pad] of it)? Nothing drifts there. */
    fun covers(x: Float, y: Float, pad: Float): Boolean {
        if (y > g + 1) return false
        if (y > top + 4 - pad) return x > left - pad && x < right + pad
        return abs(x - cx) < (y - ridge + 14) * rw / rh + pad
    }
}
internal class Place(val of: PlacedRoom, val room: RectF, val tv: RectF)

/** The whole house, over the lawn. */
internal fun Pen.paintHome(l: Lines, season: Season, look: HouseLook) {
    val christmas = look == HouseLook.CHRISTMAS
    val snowy = season == Season.WINTER
    rect(l.left - 30, l.g, l.right - l.left + 60, 60f, ramp(0f, l.g, 0f, l.g + 60, floatArrayOf(0f, 1f), argb(0x060b22, 0.26f), argb(0x060b22, 0f)))
    chimney(l, snowy)
    shell(l)
    if (l.rooms.none { it.of.attic }) clipped(l.attic) { loft(l) }
    l.rooms.forEachIndexed { i, p -> if (p.of.attic) clipped(l.attic) { room(l, p, i, christmas) } else { c.save(); c.clipRect(p.room); room(l, p, i, christmas); c.restore() } }
    l.rooms.forEach { bezel(it.tv) }
    roof(l, snowy)
    // The strings that lights and pennants hang on; those move, so they're drawn over it.
    if (bulbsFor(look) != null) for (e in intArrayOf(-1, 1)) outline(Path().apply {
        fun x(i: Int) = l.cx + e * l.rw * (i + 0.1f) / Bulbs
        fun y(i: Int) = l.ridge + 12 + l.rh * (i + 0.1f) / Bulbs
        moveTo(x(0), y(0)); for (i in 0 until Bulbs) quadTo((x(i) + x(i + 1)) / 2 - e * 1.5f, (y(i) + y(i + 1)) / 2 + 4.5f, x(i + 1), y(i + 1))
    }, 0x17301f, 1.1f)
    if (pennantsFor(look) != null) for (e in intArrayOf(-1, 1)) line(0xf4ead8, 1f, l.cx, l.ridge + 10, l.cx + e * l.rw, l.ridge + 10 + l.rh)
    if (l.wreath != null && (christmas || look == HouseLook.THANKSGIVING)) wreath(l.cx, l.wreath, christmas)
}

internal const val Bulbs = 15
internal fun bulbsFor(look: HouseLook): IntArray? = when (look) {
    HouseLook.CHRISTMAS -> intArrayOf(0xff3b3b, 0x2fd06a, 0xffc53d, 0x3f9bff)
    HouseLook.HALLOWEEN -> intArrayOf(0xff8a2b, 0xa04dff)
    HouseLook.VALENTINE -> intArrayOf(0xff7aa8, 0xff2f58, 0xffd0de)
    HouseLook.NEW_YEAR -> intArrayOf(0xffcf73, 0xfff0c4)
    HouseLook.JULY_4 -> intArrayOf(0xff4545, 0xffffff, 0x3f8bff)
    else -> null
}
internal fun pennantsFor(look: HouseLook): IntArray? = when (look) {
    HouseLook.BIRTHDAY -> intArrayOf(0xff6b8b, 0xffd35e, 0x5cc8e8, 0x9d7bff, 0x6fd08c)
    HouseLook.GAME_DAY -> intArrayOf(0xffffff, 0xe5484d, 0xf5cf45)
    HouseLook.ST_PATRICK -> intArrayOf(0x4fb35c, 0xffffff, 0xf0a03a)
    HouseLook.EASTER -> intArrayOf(0xffc2dc, 0xfff0a8, 0xb9e6ff, 0xcdb9ff)
    else -> null
}

private fun Pen.wreath(x: Float, y: Float, green: Boolean) {
    val r = Dice(6); val pal = if (green) Fir else intArrayOf(0xc4702c, 0xeaa53c, 0x7e3a1d); contact(x, y + 2, 17f, 16f, 0.45f)
    repeat(230) {
        val a = r.roll() * FullTurn; val d = 9 + r.roll() * 5; val e = a + 1.1f + (r.roll() - 0.5f) * 1.6f; val px = x + kotlin.math.cos(a) * d; val py = y + sin(a) * d
        line(tint(pal, 0.5f - sin(a) * 0.2f + (d - 11) * 0.06f + (r.roll() - 0.5f) * 0.5f), if (green) 0.8f else 1.6f, px, py, px + kotlin.math.cos(e) * 4.2f, py + sin(e) * 4.2f)
    }
    for (i in 0 until 9) { val a = i * FullTurn / 9 + 0.3f; val px = x + kotlin.math.cos(a) * 11.5f; val py = y + sin(a) * 11.5f; dot(px, py, 1.6f, if (green) 0xe03545 else 0x7a3a22); flat(px - 0.5f, py - 0.6f, 0.5f, Snow, 0.8f) }
    val v = if (green) 0xd32f3f else 0xe0b04a
    at(x, y + 12, 0.78f) {
        for (e in floatArrayOf(-1f, 1f)) { c.save(); c.scale(e, 1f); path("M0 0L6 13 2.5 11.5 1 14Z", darker(v, 0.15f)); solid("M0 0C4-9 13-9 12-1 12 5 4 5 0 0Z", v); path("M2 0C5-4 10-4 9.5-1 9 2 5 2 2 0Z", darker(v, 0.42f)); c.restore() }
        dot(0f, 0f, 2.8f, v)
    }
}

private fun Pen.chimney(l: Lines, snowy: Boolean) {
    val r = Dice(14); val x = l.chimney - 1; val y = l.chimneyTop; val low = l.top
    box(x, y, 26f, low - y, 0x8d5342)
    var v = y + 2; var j = 0
    while (v < low) {
        var a = x - (j % 2) * 4.4f
        while (a < x + 26) {
            val s = max(x, a); val w = min(x + 26, a + 8.2f) - s; a += 8.8f
            if (w < 0.6f) continue
            val q = mix(mix(0xa35c45, 0x7a4234, r.roll()), 0xc98263, r.roll() * 0.45f)
            rect(s, v, w, 4f, q); rect(s, v, w, 0.7f, lighter(q, 0.25f), 0.6f); rect(s, v + 3.4f, w, 0.6f, darker(q), 0.5f)
        }
        v += 4.6f; j++
    }
    rect(x, y, 26f, low - y, ramp(x, 0f, x + 26, 0f, floatArrayOf(0f, 0.35f, 1f), argb(0xffe9d0, 0.2f), argb(0, 0f), argb(0x120b2c, 0.5f)))
    contact(x + 13, y + 7, 17f, 4f, 0.5f); box(x - 4, y - 5, 34f, 5f, 0xb9806b, 1f); box(x - 2, y, 30f, 3.6f, 0x94594a, 0.6f)
    for (a in floatArrayOf(x + 3, x + 15)) { box(a, y - 13, 8f, 9f, 0xb06a4c, 1.4f); oval(a + 4, y - 12.6f, 3.6f, 1.3f, 0x2a1a22) }
    if (snowy) { at(x - 6, y - 4.4f) { blanket(38f, 7.5f, 2f, 2f) }; for (a in floatArrayOf(x + 2.4f, x + 14.4f)) at(a, y - 13) { blanket(9.4f, 3.4f, a, 0.6f) } }
}

/** A heavy, uneven blanket of snow along a line of [long], hanging [over] it a little. */
internal fun Pen.blanket(long: Float, thick: Float, seed: Float, over: Float) {
    val n = (long / 2).toInt(); val all = Path(); val crest = Path()
    fun end(a: Float) = min(1f, min(a / 5, (long - a) / 7)).coerceAtLeast(0f).pow(0.5f)
    for (i in 0..n) { val a = long * i / n; val y = -thick * end(a) * (0.78f + 0.44f * cloudy(a * 0.05f, seed, 3)); if (i == 0) { all.moveTo(a, y); crest.moveTo(a, y) } else { all.lineTo(a, y); crest.lineTo(a, y) } }
    for (i in n downTo 0) { val a = long * i / n; all.lineTo(a, over * end(a) * (0.25f + 1.5f * cloudy(a * 0.11f, seed + 9, 2).pow(1.6f))) }
    all.close()
    path(all, ramp(0f, -thick, 0f, over + 1, floatArrayOf(0f, 0.45f, 0.8f, 1f), argb(Snow), argb(0xf0f5ff), argb(0xc5d3f0), argb(0x9fb3df)))
    if (long > 60) clipped(all) { var a = 0f; while (a < long) { contact(a + rnd(a.toInt()) * 6, -thick * 0.2f, 7f, 2.4f, 0.12f, 0x4c69b4); a += 9 } }
    outline(crest, Snow, 0.9f, 0.9f)
}

private const val Wall = 0xefe4d0
private fun Pen.siding(x0: Float, y0: Float, x1: Float, y1: Float) {
    var y = y0
    while (y < y1) { rect(x0, y, x1 - x0, 5.2f, ramp(0f, y, 0f, y + 5.2f, floatArrayOf(0f, 0.55f, 0.86f, 1f), argb(lighter(Wall, 0.35f)), argb(mix(Wall, 0xcdbda2, 0.25f)), argb(0xc3b295), argb(0x8c7c68))); y += 5.2f }
    val r = Dice(31); repeat(80) { rect(x0 + r.roll() * (x1 - x0), y0 + r.roll() * (y1 - y0), 8 + r.roll() * 24, 0.5f, 0x7d6a55, 0.07f) }
}

private fun Pen.shell(l: Lines) {
    val x0 = l.left + 1; val x1 = l.right - 1; val r = Dice(31)
    clipped(Path().apply { moveTo(l.cx, l.ridge + 2); lineTo(x1, l.top + 7); lineTo(x0, l.top + 7); close() }) {
        siding(x0, l.ridge + 2, x1, l.top + 7)
        // Shade under the eaves
        for (e in intArrayOf(-1, 1)) { c.save(); c.translate(l.cx, l.ridge); c.scale(e.toFloat(), 1f); c.rotate(l.slope * 360 / FullTurn); rect(0f, 0f, l.side, 24f, ramp(0f, 0f, 0f, 24f, floatArrayOf(0f, 1f), argb(0x1a1236, 0.62f), argb(0x1a1236, 0f))); c.restore() }
    }
    c.save(); c.clipRect(x0, l.top, x1, l.g); siding(x0, l.top, x1, l.g); c.restore()
    // Corner boards, and the beams between the rooms
    for (x in floatArrayOf(x0, x1 - 5.5f)) { box(x, l.top + 5, 5.5f, l.g - l.top - 5, 0xfff7e8); rect(if (x == x0) x + 5.5f else x - 0.7f, l.top + 5, 0.7f, l.g - l.top - 5, 0x5d4a48, 0.45f) }
    fun beam(y: Float, h: Float) { box(x0 + 5.5f, y, x1 - x0 - 11, h, 0xd9c6a8); rect(x0 + 5.5f, y, x1 - x0 - 11, 0.8f, 0xfff6e2, 0.8f); rect(x0 + 5.5f, y + h - 0.8f, x1 - x0 - 11, 0.8f, 0x3c2c3c, 0.4f) }
    beam(l.top, 8f); beam(l.g - 8.4f, 8.4f)
    val down = l.rooms.filter { !it.of.attic }
    for (y in down.map { it.room.top }.distinct()) if (y > l.top + 12) beam(y - 4, 4.4f)
    for (p in down) if (p.room.right < l.right - 12) box(p.room.right - 0.2f, p.room.top, 4.4f, p.room.height(), 0xd9c6a8)
    // Stone footing
    var a = x0; while (a < x1) { val w = 9 + r.roll() * 12; box(a, l.g - 3.5f, min(w, x1 - a) - 0.7f, 6f, mix(0x8d8a92, 0xb7ada4, r.roll()), 1.6f); a += w }
}

private fun Pen.roof(l: Lines, snowy: Boolean) {
    val r = Dice(8); val long = l.side
    for (e in intArrayOf(-1, 1)) {
        c.save(); c.translate(l.cx, l.ridge); c.scale(e.toFloat(), 1f); c.rotate(l.slope * 360 / FullTurn)
        // The board under the edge, then the shingles seen end-on, two rows
        round(-1f, 1f, long + 3, 7.6f, 1.5f, ramp(0f, 1f, 0f, 9f, floatArrayOf(0f, 0.25f, 0.7f, 1f), argb(0x6f4636), argb(0xf6ead6), argb(0xdccab0), argb(0x8f7a68))); rect(0f, 5.7f, long, 0.5f, 0x7a6353, 0.5f)
        for ((y, shift, z) in listOf(Triple(-1.2f, 0f, 1f), Triple(-4.6f, 4.5f, 0.92f))) {
            var a = long + 1 - shift
            while (a > -6) { val q = mix(mix(0xa34a38, 0x7c3329, r.roll()), 0xd07a58, r.roll() * 0.4f); round(a - 8.4f, y - 2.2f, 9.4f * z, 5f, 1.8f, ramp(0f, y - 2.2f, 0f, y + 3, floatArrayOf(0f, 0.5f, 1f), argb(lighter(q, 0.28f)), argb(q), argb(darker(q, 0.45f)))); a -= 8.6f }
        }
        c.restore()
    }
    poly(0x8e3d2f, l.cx - 7, l.ridge - 1, l.cx, l.ridge - 9, l.cx + 7, l.ridge - 1, l.cx, l.ridge + 3)
    if (!snowy) return
    val drop = Path()
    for (e in intArrayOf(-1, 1)) repeat(22) { i ->
        val t = (i + r.roll()) / 22; val x = l.cx + e * l.rw * t; val y = l.ridge + l.rh * t + 10.5f; val h = 3 + r.roll().pow(2) * 13; val w = 1 + h * 0.09f
        drop.rewind(); drop.moveTo(x - w, y); drop.quadTo(x - w * 0.4f, y + h * 0.5f, x, y + h); drop.quadTo(x + w * 0.4f, y + h * 0.5f, x + w, y); drop.close()
        path(drop, ramp(x - w, 0f, x + w, 0f, floatArrayOf(0f, 0.45f, 1f), argb(Snow, 0.95f), argb(0xbcd6f7, 0.75f), argb(0x7f9fd6, 0.8f))); rect(x - w * 0.4f, y + 1, 0.5f, h * 0.5f, Snow, 0.9f)
    }
    for (e in intArrayOf(-1, 1)) { c.save(); c.translate(l.cx, l.ridge - 6); c.scale(e.toFloat(), 1f); c.rotate(l.slope * 360 / FullTurn); c.translate(-5f, 0f); blanket(long + 13, 12f, e + 5f, 4.5f); c.restore() }
    oval(l.cx, l.ridge - 13, 9f, 5.5f, 0xf6f9ff)
    // It lies up against the walls, too.
    at(l.left - 14, l.g + 5) { blanket(l.right - l.left + 28, 9f, 17f, 3f) }
}

// ---------------------------------------------------------------- rooms

private val Papers = intArrayOf(0x5c80ae, 0x5f8893, 0x8674ae, 0x6b7db0)

private fun Pen.loft(l: Lines) {
    rect(l.left, l.atticTop, l.right - l.left, l.top - l.atticTop, 0x4a5a87); boards(l, 0x4a5a87)
    val y = l.atticTop + (l.top - l.atticTop) * 0.62f
    flat(l.cx, y, 18f, 0xfff7e8); dot(l.cx, y, 15f, 0x9cc7e6); line(0xfff7e8, 2f, l.cx - 15, y, l.cx + 15, y); line(0xfff7e8, 2f, l.cx, y - 15, l.cx, y + 15)
}
private fun Pen.boards(l: Lines, v: Int) { var a = l.left; while (a < l.right) { rect(a, l.atticTop, 0.8f, l.top - l.atticTop, darker(v, 0.45f), 0.55f); rect(a + 0.9f, l.atticTop, 0.8f, l.top - l.atticTop, lighter(v, 0.4f), 0.22f); a += 9 } }

private fun Pen.room(l: Lines, p: Place, i: Int, christmas: Boolean) {
    val r = p.room; val tv = p.tv; val attic = p.of.attic; val v = Papers[i % Papers.size]; val w = r.width(); val h = r.height(); val q = Dice((w + r.top).toInt())
    val deep = if (h < 80) 7f else 12f; val back = r.bottom - deep
    rect(r.left, r.top, w, h, ramp(r.left, r.top, r.left, back, floatArrayOf(0f, 0.4f, 1f), argb(darker(v, 0.12f)), argb(v), argb(darker(v, 0.22f))))
    // Each room has its own wall: boards, panels, stripes or paper.
    if (attic) boards(l, v) else when (i % 4) {
        0 -> { val n = max(2, (w / 72).toInt()); val each = w / n; if (h > 90) repeat(n) { a -> frame(r.left + a * each + 6, r.top + 8, each - 12, h - 64, v, 0.5f) } }
        1 -> { var a = r.left; while (a < r.right) { rect(a, r.top, 3f, h, lighter(v), 0.14f); a += 6 } }
        2 -> { var y = r.top + 5; var row = 0; while (y < back) { var x = r.left + 4 + (row % 2) * 4; while (x < r.right) { egg(x - 0.9f, y, 1.4f, 0.8f, lighter(v), 0.22f); egg(x + 0.9f, y, 0.8f, 1.4f, lighter(v), 0.22f); x += 8 }; y += 7; row++ } }
        else -> { var y = r.top + 6; while (y < back) { line(lighter(v), 0.6f, r.left, y, r.right, y, 0.16f); y += 6 } }
    }
    // Panelling, rail and skirting
    if (!attic && h >= 96) {
        val pale = mix(v, 0xe8e2d6, 0.3f); rect(r.left, back - 34, w, 34f, pale)
        var a = r.left + 5; while (a < r.right - 8) { frame(a, back - 29, 17f, 22f, pale, 0.6f); a += 22 }
        box(r.left, back - 36, w, 3f, lighter(pale, 0.25f))
    }
    rect(r.left, back - 4, w, 4f, mix(v, 0xefe9dc, 0.55f)); rect(r.left, back - 4.6f, w, 0.6f, darker(v, 0.5f), 0.5f)
    // Floorboards, running toward you
    rect(r.left, back, w, deep, ramp(0f, back, 0f, r.bottom, floatArrayOf(0f, 1f), argb(0x7d5436), argb(0xb98657)))
    val mid = r.centerX(); for (a in -16..16) { val x = a * w / 28; line(0x4a2d20, 0.6f, mid + x, back, mid + x * 1.14f, r.bottom, 0.6f) }
    rect(r.left, r.bottom - 0.8f, w, 0.8f, 0xe8bf8d, 0.35f)
    // Corners fall into shade.
    if (attic) for (e in intArrayOf(-1, 1)) { c.save(); c.translate(l.cx, l.atticTop); c.scale(e.toFloat(), 1f); c.rotate(atan2(l.top - l.atticTop, l.atticHalf) * 360 / FullTurn); rect(0f, 0f, 320f, 26f, ramp(0f, 0f, 0f, 26f, floatArrayOf(0f, 1f), argb(0x120d2c, 0.55f), argb(0x120d2c, 0f))); c.restore() }
    else {
        rect(r.left, r.top, 20f, h, ramp(r.left, 0f, r.left + 20, 0f, floatArrayOf(0f, 1f), argb(0x120d2c, 0.5f), argb(0x120d2c, 0f))); rect(r.right - 20, r.top, 20f, h, ramp(r.right, 0f, r.right - 20, 0f, floatArrayOf(0f, 1f), argb(0x120d2c, 0.5f), argb(0x120d2c, 0f)))
        rect(r.left, r.top, w, 16f, ramp(0f, r.top, 0f, r.top + 16, floatArrayOf(0f, 1f), argb(0x120d2c, 0.55f), argb(0x120d2c, 0f)))
    }
    stand(p, r.bottom, i)
    // Room for furniture beside the TV's stand, on the left and on the right.
    val side = min(tv.left - r.left, r.right - tv.right) - tv.width() * 0.08f
    if (attic || h >= 96) {
        val inset = if (attic) side * 0.42f else 9f
        val space = side - inset - 6
        if (space > 22) {
            val floor = r.bottom - 3; val z = (space / 45).coerceIn(0.5f, 1.16f)
            when (p.of.furniture) { Furniture.SOFA -> armchair(r.left + inset, floor, z); Furniture.BED -> bed(r.left + inset, floor, z); Furniture.DESK -> desk(r.left + inset, floor, z) }
            plant(r.right - inset - 10, floor, min(z, 1.1f), i * 5 + 4)
            val spot = l.tree
            if (spot != null && spot.first in r.left..r.right && spot.second in r.top..r.bottom) if (christmas) christmasTree(spot.first, r.bottom - 3) else floorLamp(spot.first, floor)
        }
    }
}
private fun Pen.frame(x: Float, y: Float, w: Float, h: Float, v: Int, a: Float) {
    seg(darker(v, 0.5f), 0.8f, x, y, x + w, y, x + w, y + h, x, y + h, x, y, a = a); seg(lighter(v, 0.5f), 0.6f, x + 0.8f, y + h + 0.8f, x + 0.8f, y + 0.8f, x + w, y + 0.8f, a = a * 0.6f)
}

/** What the TV stands on. Beside its words (many floors), it hangs on the wall. */
private fun Pen.stand(p: Place, bottom: Float, i: Int) {
    val tv = p.tv; val r = p.room; val w = tv.width() * 1.16f; val mid = tv.centerX(); val x = mid - w / 2; val top = tv.bottom + 3.4f; val foot = bottom - 4; val wood = 0x8f5b39
    // Its shadow on the wall
    contact(mid + 2, tv.centerY() + 4, tv.width() * 0.66f, tv.height() * 0.78f, 0.6f, 0x0a0820)
    if (bottom - 7 - tv.bottom <= 8 || (!p.of.attic && r.height() < 80)) return
    if (p.of.attic || i == 0) { val rug = if (p.of.attic) 0xc79a4a else 0xb5524c; egg(mid, bottom - 3.4f, w * 0.66f, 4f, rug); outline(Path().apply { addOval(mid - w * 0.6f, bottom - 6.4f, mid + w * 0.6f, bottom - 0.4f, Path.Direction.CW) }, lighter(rug, 0.5f), 0.8f, 0.8f) }
    contact(mid, foot, w * 0.58f, 4f, 0.6f)
    val low = min(foot - 4, top + 24)
    if (low - top > 5) {
        box(x + 2, top, w - 4, low - top, wood)
        val n = if (w > 140) 4 else 3; val each = (w - 8) / n; val h = low - top - 8
        if (h > 3) repeat(n) { a -> val dx = x + 4 + a * each; box(dx + 0.8f, top + 6, each - 1.6f, h, lighter(wood, 0.1f), 1f); seg(darker(wood, 0.5f), 0.6f, dx + 0.8f, top + 6, dx + each - 0.8f, top + 6, dx + each - 0.8f, top + 6 + h, dx + 0.8f, top + 6 + h, dx + 0.8f, top + 6, a = 0.8f); flat(dx + each / 2, top + 6 + h * 0.4f, 0.9f, 0xe6c987) }
    }
    for (a in floatArrayOf(x + 6, x + w - 8)) box(a, low - 1, 2.6f, foot - low + 1, darker(wood, 0.3f))
    box(x, top, w, 4f, lighter(wood, 0.1f), 1.4f); rect(x + 1, top, w - 2, 0.7f, 0xffdcae, 0.55f)
    box(mid - tv.width() * 0.14f, tv.bottom + 1.6f, tv.width() * 0.28f, 2f, 0x20222c, 1f)
}
/** A thin metal edge around the screen, which the app draws. */
private fun Pen.bezel(t: RectF) = round(t.left - 1.6f, t.top - 1.6f, t.width() + 3.2f, t.height() + 3.6f, 3.4f, ramp(t.left, t.top, t.right, t.bottom, floatArrayOf(0f, 0.3f, 1f), argb(0x5b6072), argb(0x1b1d28), argb(0x07080e)))

private fun Pen.armchair(x: Float, floor: Float, z: Float) = at(x, floor, z) {
    val v = 0xc4644a; contact(24f, 0f, 28f, 3.6f, 0.6f)
    for (q in floatArrayOf(6f, 40f)) poly(0x5d3a26, q, -6f, q + 4, -6f, q + 3, 0f, q + 1, 0f)
    solid("M1-7C-2-20-1-36 5-39 13-41 18-37 18-29V-7Z", v); solid("M9-7C9-20 9-32 14-34 19-35 21-31 21-25V-7Z", lighter(v, 0.1f))
    solid("M14-19C14-22 18-22.5 24-22.5 34-22.5 42-22 43-19 44-16 43-14 42-13H15Z", lighter(v, 0.16f)); solid("M12-14H45V-5H8Z", darker(v, 0.1f))
    solid("M10-19C10-23 15-25 21-25 29-25 34-24 35-21 36-18 34-17 33-17 33-12 33-8 32-5H9C8-10 9-15 10-19Z", v)
    outline("M11.5-20C12-23 17-24 21-24 28-24 33-23 34-21", lighter(v, 0.45f), 0.8f, 0.7f); outline("M4-36C3-28 3-18 4-9M33-17C28-19 16-19 12-17", darker(v, 0.5f), 0.6f, 0.5f)
    at(19f, -29f, 1f, -0.25f) { solid("M-6-6Q0-4 6-6 5 0 6 6 0 4-6 6-5 0-6-6Z", 0xe9c46a); line(0xfff1c4, 0.6f, -3f, -4f, -3f, 4f, 0.7f); line(0xfff1c4, 0.6f, 3f, -4f, 3f, 4f, 0.7f) }
}
private fun Pen.bed(x: Float, floor: Float, z: Float) = at(x, floor, z) {
    val wood = 0x8f5b39; val quilt = 0x5b7fb8; contact(26f, 0f, 32f, 3.6f, 0.6f)
    for (q in floatArrayOf(3f, 47f)) box(q, -6f, 3f, 6f, darker(wood, 0.3f))
    solid("M0-4V-33C0-38 6-38 6-33V-4Z", wood); box(4f, -11f, 47f, 7f, wood, 1.5f)
    solid("M5-19H48C51-19 52-16 52-10H5Z", 0xf4ede0); solid("M18-21C28-23 40-22 48-21 52-20 53-16 53-7 42-6 30-8 18-6Z", quilt)
    outline("M27-21V-7M36-22V-7M45-21V-7M18-14C30-15 42-15 53-14", lighter(quilt, 0.4f), 0.6f, 0.6f)
    solid("M6-20C6-26 9-27 14-26 19-26 21-24 20-20 19-17 7-17 6-20Z", 0xfbf6ec)
}
private fun Pen.desk(x: Float, floor: Float, z: Float) = at(x, floor, z) {
    val wood = 0x9a6641; contact(23f, 0f, 27f, 3.2f, 0.55f)
    box(3f, -25f, 3f, 25f, darker(wood, 0.25f)); box(26f, -25f, 17f, 23f, wood, 1f); for (y in floatArrayOf(-23f, -16f, -9f)) { box(27.5f, y, 14f, 6f, lighter(wood, 0.12f), 0.8f); flat(34.5f, y + 3, 0.8f, 0xe6c987) }
    box(0f, -29f, 46f, 4f, lighter(wood, 0.1f), 1.2f); rect(1f, -29f, 44f, 0.7f, 0xffdcae, 0.55f)
    // A lamp, some books, a mug
    oval(9f, -29.6f, 5f, 1.4f, 0x3a3f52); seg(0x4a5068, 1.4f, 9f, -30f, 5f, -41f, 13f, -49f); at(14f, -49f, 1f, 0.7f) { solid("M-3-4H3L6 4H-6Z", 0xd9a441) }
    box(28f, -39f, 3.4f, 10f, 0xb5524c, 0.6f); box(31.6f, -41f, 3.4f, 12f, 0x3f8f7a, 0.6f); box(35.2f, -38f, 3f, 9f, 0xe0c06a, 0.6f); box(20f, -33f, 4.6f, 4f, 0xf4ede0, 0.8f)
}
private fun Pen.plant(x: Float, floor: Float, z: Float, seed: Int) = at(x, floor, z) {
    val r = Dice(seed); val leaf = Path(); contact(0f, 0f, 13f, 3f, 0.6f)
    for (i in 0 until 15) {
        val s = (i / 14f * 2 - 1) * (if (i % 2 == 1) 1f else 0.7f); val h = 25 + r.roll() * 17 - abs(s) * 8; val ex = s * 17; val ey = -12 - h * (1 - abs(s) * 0.3f); val v = mix(0x3e8a51, if (i % 3 != 0) 0x63ad68 else 0x2c6a45, r.roll()); val w = 2.6f + r.roll() * 1.4f; val mx = ex * 0.35f; val my = ey * 0.8f
        leaf.rewind(); leaf.moveTo(0f, -11f); leaf.quadTo(mx - w, my, ex, ey); leaf.quadTo(mx + w * 1.6f, my + 3, 0f, -11f); solid(leaf, v, 0.3f, 0.45f)
        leaf.rewind(); leaf.moveTo(0f, -11f); leaf.quadTo(mx + w * 0.2f, my + 1.4f, ex, ey); outline(leaf, lighter(v, 0.5f), 0.4f, 0.6f)
    }
    solid("M-8-12H8L6 0H-6Z", 0xd17c50); box(-9f, -14.5f, 18f, 4f, 0xde8f63, 1.2f); rect(-8f, -10.6f, 16f, 1f, 0x5a2f25, 0.4f)
}
private fun Pen.floorLamp(x: Float, floor: Float) = at(x, floor) {
    contact(0f, 0f, 10f, 2.6f, 0.6f); oval(0f, -1f, 7f, 1.7f, 0x6d6257); box(-0.9f, -58f, 1.8f, 57f, 0xa58d68); solid("M-7-76H7L13-56H-13Z", 0xf3e3bd)
    for (i in -2..2) line(0xb59f74, 0.5f, i * 2.7f, -75f, i * 5f, -57f, 0.5f); line(0xc9a45c, 1f, -13f, -56f, 13f, -56f)
}
/** Its lights twinkle in [drawDecorations]. */
private fun Pen.christmasTree(x: Float, floor: Float) = at(x, floor) {
    contact(0f, 0f, 30f, 4f, 0.6f); fir(0f, -90f, -8f, 26f, 5, Fir, false, 5f); solid("M-6-8H6L4.5 0H-4.5Z", 0xa4553f)
    val chain = Path()
    for (i in 0 until 5) { val y = -72 + i * 14.5f; val h = 5 + i * 4.6f; chain.rewind(); chain.moveTo(-h, y); chain.quadTo(0f, y + 7, h, y + 2); outline(chain, 0xe8c468, 1.1f, 0.9f) }
    for (i in 0 until 17) { val t = (i + 0.8f) / 18; val y = -80 + t * 72; val px = sin(i * 2.4f + 0.6f) * (2 + t * 20); dot(px, y, 2.5f, intArrayOf(0xe2434f, 0xf0c25a, 0x4d8fe0, 0xe9eef8)[i % 4]); flat(px - 0.8f, y - 0.9f, 0.7f, Snow, 0.95f) }
    gift(-24f, -12f, 15f, 12f, 0xc93a48, 0xffe3a1, false); gift(8f, -9f, 14f, 9f, 0x3f78c9, Snow, false)
}
internal fun Pen.gift(x: Float, y: Float, w: Float, h: Float, v: Int, ribbon: Int, snowy: Boolean) {
    contact(x + w / 2 + 2, y + h, w * 0.72f, h * 0.12f + 1.5f, 0.5f); box(x, y, w, h, v, 1.4f)
    rect(x, y, w, h, ramp(x, 0f, x + w, 0f, floatArrayOf(0f, 0.5f, 1f), argb(Snow, 0.16f), argb(Snow, 0f), argb(0x0c0a28, 0.3f)))
    for (i in 0 until (w * h / 90).toInt()) flat(x + 3 + rnd(i + w.toInt()) * (w - 6), y + h * 0.3f + rnd(i + h.toInt()) * h * 0.62f, 0.8f, lighter(v, 0.45f), 0.6f)
    box(x + w * 0.41f, y, w * 0.18f, h, ribbon); box(x - w * 0.05f, y - 1, w * 1.1f, h * 0.24f, lighter(v, 0.08f), 1.4f); box(x + w * 0.41f, y - 1, w * 0.18f, h * 0.24f, lighter(ribbon, 0.2f)); rect(x, y + h * 0.23f, w, 1f, 0x0c0a28, 0.28f)
    at(x + w / 2, y - 1, w / 34) {
        for (e in intArrayOf(-1, 1)) { c.save(); c.scale(e.toFloat(), 1f); solid("M0 0C4-11 15-13 14-5 13 0 5 1 0 0Z", ribbon); path("M2-1C5-7 11-8 10.5-5 10-2 5-1 2-1Z", darker(ribbon)); path("M0 0L11 7 8 8 6 10Z", darker(ribbon, 0.12f)); c.restore() }
        dot(0f, -1.5f, 3f, ribbon)
    }
    if (snowy) at(x - w * 0.05f, y - 0.2f) { blanket(w * 0.42f, 2.6f, w, 1.2f) }
}
