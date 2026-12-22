package app.tvremote.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/*
 * Everything around the house that follows the clock and the calendar: the sky behind it, the
 * lawn, and the decorations. All of it is worked out from the time [s] in seconds, nothing is
 * remembered between frames. Decorations keep out of the rooms (but for a Christmas tree), and
 * nothing drifts in front of them, so a lit room still means a TV that's on.
 */

private const val Tau = (PI * 2).toFloat()

/** The free part of the lawn between the buttons and the next house, in dp: where the one big thing stands. */
internal class Lawn(val from: Float, val to: Float)

/** The sky, the hills and the trees behind the house, and the lawn it stands on. */
internal fun DrawScope.drawSurroundings(plan: HousePlan, m: HouseMoment, s: Float) = scene(plan, m, s) { behind() }

/** Decorations on the house and the lawn, and whatever is falling. */
internal fun DrawScope.drawDecorations(plan: HousePlan, m: HouseMoment, s: Float, lawn: Lawn?) = scene(plan, m, s) { inFront(lawn) }

private inline fun DrawScope.scene(plan: HousePlan, m: HouseMoment, s: Float, crossinline draw: HouseScene.() -> Unit) {
    val dp = density
    val scope = this
    withTransform({ scale(dp, dp, Offset.Zero) }) { HouseScene(scope, plan, dp, m, s).draw() }
}

/** A steady "random" number from 0 to 1 for each [n]. */
private fun rnd(n: Int): Float { val x = sin(n * 127.1 + 11.7) * 43758.5453; return (x - floor(x)).toFloat() }
private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

private val parsed = HashMap<String, Path>()
private fun shape(d: String) = parsed.getOrPut(d) { PathParser().parsePathString(d).toPath() }
private const val HeartShape = "M0 9C-14 -1 -9 -11 -4.5 -10C-1.5 -9.5 0 -7 0 -6C0 -7 1.5 -9.5 4.5 -10C9 -11 14 -1 0 9Z"
private const val LeafShape = "M0 -7Q7 -3 0 7Q-7 -3 0 -7"

private val Party = intArrayOf(0xff6b8b, 0xffd35e, 0x5cc8e8, 0x9d7bff, 0x6fd08c)

private class HouseScene(private val d: DrawScope, plan: HousePlan, dp: Float, private val m: HouseMoment, private val s: Float) {
    private val w = d.size.width / dp
    private val g = plan.ground / dp
    private val cx = plan.ridge.x / dp
    private val ridge = plan.ridge.y / dp
    private val wallTop = plan.walls.top / dp
    private val left = plan.walls.left / dp
    private val right = plan.walls.right / dp
    private val end = g + 128
    private val head = plan.head / dp
    /** Half the roof's width, its height, and its slope. */
    private val rw = right + 8 - cx
    private val rh = wallTop + 5 - ridge
    private val slope = atan2(rh, rw)
    private val chimney = Offset(cx + (right - left) * 0.27f, ridge + (wallTop - ridge) * 0.22f)
    private val tree: Offset? = plan.rooms.firstNotNullOfOrNull { r -> lampSpot(r, dp) }?.let { it / dp }
    /** Above the words of the room under the roof, if there's space for a wreath. */
    private val wreath: Float? = plan.rooms.firstOrNull { it.attic }?.let { it.label.top / dp - 25 }?.takeIf { it - ridge > 52 }

    private val k = m.day
    private val dark = m.dark
    private val snow = m.snow
    private fun isLook(l: HouseLook) = m.look == l

    // ---- drawing, in dp

    private fun c(day: Int, night: Int) = m.tone(day, night)
    /** [v] by day; the same thing in the dark. */
    private fun shade(v: Int, by: Float = 0.42f) = m.tone(v, mix(v, 0x1a2044, by))
    private fun col(v: Int, a: Float = 1f) = Color(0xFF000000.toInt() or v).let { if (a >= 1f) it else it.copy(alpha = a.coerceIn(0f, 1f)) }

    private fun dot(x: Float, y: Float, r: Float, v: Int, a: Float = 1f) { if (r > 0f) d.drawCircle(col(v, a), r, Offset(x, y)) }
    private fun oval(x: Float, y: Float, a: Float, b: Float, v: Int, alpha: Float = 1f, turn: Float = 0f) {
        if (turn == 0f) d.drawOval(col(v, alpha), Offset(x - a, y - b), Size(a * 2, b * 2))
        else at(x, y, 1f, turn) { d.drawOval(col(v, alpha), Offset(-a, -b), Size(a * 2, b * 2)) }
    }
    private fun box(x: Float, y: Float, w: Float, h: Float, v: Int, r: Float = 0f, a: Float = 1f) {
        if (r > 0f) d.drawRoundRect(col(v, a), Offset(x, y), Size(w, h), CornerRadius(r)) else d.drawRect(col(v, a), Offset(x, y), Size(w, h))
    }
    private fun points(p: FloatArray, close: Boolean) = Path().apply {
        moveTo(p[0], p[1]); for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1]); if (close) close()
    }
    private fun poly(v: Int, vararg p: Float, a: Float = 1f) = d.drawPath(points(p, true), col(v, a))
    private fun line(v: Int, width: Float, vararg p: Float, a: Float = 1f) {
        if (p.size == 4) d.drawLine(col(v, a), Offset(p[0], p[1]), Offset(p[2], p[3]), width, StrokeCap.Round)
        else d.drawPath(points(p, false), col(v, a), style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    private fun path(p: String, v: Int, a: Float = 1f) = d.drawPath(shape(p), col(v, a))
    private fun glow(x: Float, y: Float, r: Float, v: Int, a: Float) {
        if (a < 0.01f) return
        val o = Offset(x, y)
        d.drawCircle(Brush.radialGradient(0f to col(v, a), 0.35f to col(v, a * 0.4f), 1f to col(v, 0f), center = o, radius = r), r, o)
    }
    private inline fun at(x: Float, y: Float, scale: Float = 1f, turn: Float = 0f, draw: () -> Unit) =
        d.withTransform({ translate(x, y); if (turn != 0f) rotate(turn * 360f / Tau, Offset.Zero); if (scale != 1f) scale(scale, scale, Offset.Zero) }) { draw() }
    private fun heart(x: Float, y: Float, r: Float, v: Int, a: Float = 1f, turn: Float = 0f) = at(x, y, r / 10f, turn) { path(HeartShape, v, a) }
    private fun star(x: Float, y: Float, r: Float, v: Int, a: Float = 1f) {
        if (r <= 0f) return
        val p = FloatArray(20)
        for (i in 0 until 10) { val q = i * Tau / 10 - Tau / 4; val n = if (i % 2 == 1) r * 0.42f else r; p[i * 2] = x + cos(q) * n; p[i * 2 + 1] = y + sin(q) * n }
        poly(v, *p, a = a)
    }
    private fun shadow(x: Float, y: Float, r: Float) = oval(x, y, r, r * 0.2f, 0x071022, if (snow) 0.16f else 0.26f)

    // ---- behind the house

    fun behind() {
        val sky = m.sky()
        d.drawRect(Brush.verticalGradient(0f to col(sky[0]), 0.55f to col(sky[1]), 1f to col(sky[2]), startY = 0f, endY = g), Offset(-w, -g), Size(w * 3, g * 2 + 2))
        val night = (1f - k * 2.2f).coerceIn(0f, 1f)
        if (night > 0f) for (i in 0 until 34) dot(rnd(i) * w, 34 + rnd(i + 50) * g * 0.6f, if (i % 4 == 0) 1.5f else 0.9f, 0xffffff, night * (0.45f + 0.35f * sin(s * (1 + rnd(i + 9)) + i)))
        sunAndMoon(sky)
        if (isLook(HouseLook.ST_PATRICK) && k > 0.1f) intArrayOf(0xe5484d, 0xf0883a, 0xf5cf45, 0x4fb35c, 0x4a86dd, 0x8a5cc7).forEachIndexed { i, v ->
            val r = w * 0.637f - i * 6.6f
            d.drawArc(col(v, 0.7f * k), 180f, 180f, false, Offset(cx - r, ridge + 14 + i * 6.6f), Size(r * 2, r * 2), style = Stroke(7f))
        }
        // Clouds stay below the words at the top.
        val white = mix(mix(0x39426b, 0xffffff, k), 0xffb796, m.warm * 0.6f)
        for (i in 0 until 4) {
            val x = (i * 137 + 40 + s * (3 + i)).mod(w + 120) - 60; val y = ridge + 16 + i * 47; val z = 0.95f + rnd(i + 3) * 0.5f; val a = lerp(0.14f, 0.84f, k)
            oval(x, y, 22 * z, 12 * z, white, a); oval(x - 19 * z, y + 5 * z, 16 * z, 9 * z, white, a); oval(x + 19 * z, y + 5 * z, 18 * z, 9 * z, white, a); oval(x + 6 * z, y - 8 * z, 14 * z, 11 * z, white, a)
        }
        when (m.look) {
            HouseLook.NEW_YEAR, HouseLook.JULY_4 -> fireworks()
            HouseLook.HALLOWEEN -> bats()
            HouseLook.CHRISTMAS -> if (dark > 0.5f) sleigh()
            else -> {}
        }

        val hill = when (m.season) { Season.SPRING -> c(0x7fb76b, 0x172a33); Season.SUMMER -> c(0x5fa257, 0x152831); Season.FALL -> c(0xc08a45, 0x2a2232); Season.WINTER -> c(0xd3e0f1, 0x2c3661) }
        d.drawPath(Path().apply {
            moveTo(-w, g); lineTo(-w, g - 70); quadraticTo(-w * 0.4f, g - 104, 0f, g - 86); quadraticTo(w * 0.22f, g - 112, w * 0.41f, g - 60)
            quadraticTo(w * 0.83f, g - 110, w, g - 84); quadraticTo(w * 1.5f, g - 110, w * 2, g - 70); lineTo(w * 2, g); close()
        }, col(hill))
        if (m.season == Season.WINTER) { bareTree(16f, wallTop - 82, 1f); pine(w - 15, wallTop - 54, 0.82f) }
        else { leafyTree(16f, wallTop - 82, 1f, 1); leafyTree(w - 15, wallTop - 54, 0.82f, 2) }
        if (isLook(HouseLook.BIRTHDAY)) for (i in 0 until 7) balloon((if (i % 2 == 1) w - 81 else 12f) + rnd(i) * 66, (-s * 20 - i * 97).mod(g - 140) + 90, i, 0.8f, 34f)
        if (snow || m.season == Season.FALL) for (i in 0 until 7) {
            val t = (s * 0.13f + i / 7f).mod(1f)
            dot(chimney.x + 12 + sin(t * 5 + s * 0.5f) * 7 + t * 20, chimney.y - 6 - t * 70, 4 + t * 11, c(0xffffff, 0x9aa5d6), 0.34f * (1 - t) * minOf(1f, t * 6))
        }

        // The lawn, on past the bottom of the screen for the moment the camera is still moving.
        val lawn = when (m.season) { Season.SPRING -> c(0x4f9446, 0x15261f); Season.SUMMER -> c(0x3f8a3a, 0x12241c); Season.FALL -> c(0x8a7a3c, 0x231f1c); Season.WINTER -> c(0xe6eef9, 0x3b4776) }
        d.drawRect(col(lawn), Offset(-w, g), Size(w * 3, g * 2))
        d.drawRect(Brush.verticalGradient(0f to col(c(0xffffff, 0x8090d0), if (snow) 0.22f else 0.1f), 1f to Color.Transparent, startY = g, endY = g + 80), Offset(-w, g), Size(w * 3, 80f))
        d.drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to col(0x04081a, if (snow) 0.1f else 0.28f), startY = g + 80, endY = end), Offset(-w, g + 80), Size(w * 3, g))
        if (snow) { oval(w * 0.17f, end + 14, 150f, 40f, c(0xd6e2f2, 0x33406c)); oval(w * 0.86f, end + 18, 160f, 46f, c(0xdbe6f4, 0x36426f)) }
        else {
            val fall = m.season == Season.FALL
            val hi = if (fall) c(0xa6934a, 0x4a4038) else c(0x6fb45a, 0x24423a); val lo = if (fall) c(0x76672f, 0x3a322e) else c(0x357a35, 0x1d352f)
            for (i in 0 until 46) {
                val x = rnd(i) * w; val y = g + 12 + rnd(i + 80) * 130; val b = sin(s * 1.3f + x * 0.05f) * 1.4f
                line(hi, 1.3f, x, y, x - 2 + b, y - 6); line(lo, 1.3f, x + 2, y, x + 4 + b, y - 7)
            }
        }
    }

    /** They cross on the same arc, keeping to the sides, and slip behind the roof at the top of it. */
    private fun sunAndMoon(sky: List<Int>) {
        val u = m.way * 2 - 1
        val x = w * (0.5f + 0.4f * sign(u) * abs(u).pow(0.55f))
        val y = lerp(g - 30, ridge + 22, sin(PI.toFloat() * m.way).coerceAtLeast(0f).pow(0.62f))
        if (m.sunUp) {
            val v = mix(0xffb15e, 0xfff3b8, easeBetween(0f, 0.5f, m.height))
            glow(x, y, 150f, v, 0.75f)
            if (m.height > 0.2f) for (i in 0 until 12) at(x, y, 1f, s * 0.06f + i * Tau / 12) { poly(v, -3f, -30f, 3f, -30f, 0f, -42 - 3 * sin(s * 1.6f + i * 2), a = 0.55f * easeBetween(0.2f, 0.5f, m.height)) }
            dot(x, y, 21f, v)
            return
        }
        val spooky = isLook(HouseLook.HALLOWEEN)
        val big = if (spooky) 1.75f else 1f
        val r = 19 * big
        // Halloween gets a full one whatever the real one is doing.
        val p = if (spooky) 0.5f else m.moon
        val a = easeBetween(0f, 0.25f, -m.height)
        glow(x, y, 95 * big, if (spooky) 0xffb45e else 0xcfd8ff, 0.34f * a)
        dot(x, y, r, mix(sky[1], 0x8c93b8, 0.22f), a)
        // The lit side: half the disc, plus or minus an ellipse.
        val f = cos(Tau * p) * r
        val waxing = p < 0.5f
        val lit = Path().apply {
            arcTo(Rect(x - r, y - r, x + r, y + r), -90f, if (waxing) 180f else -180f, true)
            val e = Rect(x - abs(f), y - r, x + abs(f), y + r)
            arcTo(e, 90f, if (waxing == (f > 0)) -180f else 180f, false)
            close()
        }
        d.drawPath(lit, col(if (spooky) 0xffd9a0 else 0xf3efdc, a))
        d.clipPath(lit) { dot(x - 6 * big, y - 4 * big, 4 * big, 0xb9b08d, 0.3f * a); dot(x + 5 * big, y + 5 * big, 3 * big, 0xb9b08d, 0.3f * a); dot(x + 3 * big, y - 8 * big, 2 * big, 0xb9b08d, 0.3f * a) }
    }

    private inline fun swaying(x: Float, y: Float, z: Float, n: Int, draw: () -> Unit) = at(x, y, z, sin(s * 0.7f + n) * 0.012f, draw)

    private fun leafyTree(x: Float, y: Float, z: Float, n: Int) = swaying(x, y, z, n) {
        line(c(0x7a573f, 0x23233c), 10f, -6f, g - y + 70, -3f, 60f, 2f, 0f)
        val day: IntArray; val night: IntArray
        when (m.season) {
            Season.SPRING -> { day = intArrayOf(0xf3b6cf, 0xfbd6e4, 0xd98bb0); night = intArrayOf(0x4a3b5e, 0x5d4a72, 0x38304e) }
            Season.FALL -> { day = intArrayOf(0xd9722a, 0xf0a03a, 0xa9441f); night = intArrayOf(0x4d3040, 0x5f3d45, 0x3a2737) }
            else -> { day = intArrayOf(0x3f8f45, 0x62b257, 0x2b6b3a); night = intArrayOf(0x1d3f41, 0x274f4d, 0x163237) }
        }
        val mid = c(day[0], night[0]); val hi = c(day[1], night[1]); val lo = c(day[2], night[2])
        dot(-24f, 16f, 26f, lo); dot(22f, 20f, 30f, lo); dot(48f, 4f, 23f, lo)
        dot(-22f, -8f, 27f, mid); dot(10f, -14f, 34f, mid); dot(40f, -14f, 25f, mid); dot(2f, -42f, 25f, mid)
        dot(-28f, -16f, 14f, hi); dot(4f, -30f, 18f, hi); dot(34f, -24f, 13f, hi); dot(0f, -52f, 11f, hi)
        for (i in 0 until 18) dot(-34 + rnd(i) * 88, -54 + rnd(i + 20) * 76, 2.6f, if (i % 2 == 1) hi else lo)
    }

    private fun bareTree(x: Float, y: Float, z: Float) = swaying(x, y, z, 1) {
        val bark = c(0x7a573f, 0x23233c); val white = c(0xffffff, 0x93a1d3)
        line(bark, 10f, -6f, g - y + 70, -3f, 60f, 2f, 0f)
        Limbs.forEachIndexed { i, p -> line(bark, 5 - i * 0.6f, *p) }
        Limbs.forEach { p -> line(white, 2.4f, *FloatArray(p.size) { if (it % 2 == 1) p[it] - 3 else p[it] }) }
    }

    private fun pine(x: Float, y: Float, z: Float) = swaying(x, y, z, 2) {
        for (i in 0 until 4) {
            val b = -62f + i * 27
            poly(c(0x4c7d63, 0x27405a), 0f, b - 28, -20f - i * 8, b + 22, 20f + i * 8, b + 22)
            poly(c(0xffffff, 0x93a1d3), 0f, b - 30, -9f - i * 2, b - 8, 0f, b - 12, 9f + i * 2, b - 8)
        }
    }

    private fun fireworks() {
        val a = 1f - (k * 1.6f).coerceIn(0f, 1f)
        if (a <= 0f) return
        val colors = if (isLook(HouseLook.JULY_4)) intArrayOf(0xff5b5b, 0xffffff, 0x6aa4ff) else intArrayOf(0xffd35e, 0xff7ab8, 0x7ce0ff, 0xb79bff)
        for (i in 0 until 6) {
            val q = s / 3.1f + i / 6f + 3; val n = floor(q).toInt(); val t = q - n; val id = i * 31 + n * 7
            val x = if (rnd(id) < 0.5f) 20 + rnd(id + 1) * 85 else w - 106 + rnd(id + 1) * 85
            val y = ridge + 6 + rnd(id + 2) * 110; val v = colors[id % colors.size]
            if (t < 0.25f) { val p = lerp(g - 142, y, 1 - (1 - t * 4).pow(2)); line(0xffe9b0, 1.6f, x, p, x, p + 14, a = a) }
            else {
                val e = (t - 0.25f) / 0.75f; val r = 12 + 52 * (1 - (1 - e).pow(3)); val f = a * (1 - e).pow(1.2f); val drop = e * e * 20
                glow(x, y, 90f, v, 0.5f * f)
                for (j in 0 until 22) { val z = j * Tau / 22; val o = (if (j % 2 == 1) 1f else 0.62f) * r; line(v, 1.8f, x + cos(z) * o * 0.72f, y + sin(z) * o * 0.72f + drop * 0.7f, x + cos(z) * o, y + sin(z) * o + drop, a = f) }
            }
        }
    }

    private fun bats() {
        val v = mix(0x7564a8, 0x2a2140, k)
        for (i in 0 until 7) {
            val x = (s * (0.05f + rnd(i) * 0.03f) + rnd(i + 7)).mod(1f) * (w + 80) - 40; val y = ridge + 6 + rnd(i + 3) * 160 + sin(s * 1.4f + i) * 14; val f = sin(s * 11 + i * 2)
            at(x, y, 0.7f + rnd(i) * 0.7f) {
                d.drawPath(Path().apply {
                    moveTo(0f, -3f); quadraticTo(-6f, -9 * f - 4, -17f, -6 * f); quadraticTo(-12f, 2 - 3 * f, -9f, 2 - f); quadraticTo(-5f, 0f, 0f, 5f)
                    quadraticTo(5f, 0f, 9f, 2 - f); quadraticTo(12f, 2 - 3 * f, 17f, -6 * f); quadraticTo(6f, -9 * f - 4, 0f, -3f); close()
                }, col(v))
            }
        }
    }

    /** Santa, every thirteen seconds, just over the roof. */
    private fun sleigh() {
        val t = (s / 13f + 0.25f).mod(1f)
        at(-90 + t * (w + 190), ridge + 42 - sin(t * PI.toFloat()) * 44, 0.95f, -cos(t * PI.toFloat()) * 0.16f) {
            val v = 0xa9b5e6
            for (i in 0 until 24) dot(-34f - i * 4, sin(i + s * 5) * 6, 1.1f, 0xffe08a, (1 - i / 24f) * (0.5f + 0.5f * sin(s * 8 + i)))
            path("M-28 -6Q-30 8 -18 9H4Q12 8 12 -2L6 -1Q4 2 -4 1Q-14 2 -18 -8Z", v)
            line(v, 1.8f, -26f, 13f, 10f, 13f, 16f, 8f); dot(-8f, -6f, 7f, v); dot(-6f, -14f, 4.5f, v); poly(v, -10f, -15f, -2f, -16f, -10f, -23f); dot(-10f, -23f, 1.6f, 0xf5f0ff); dot(-20f, -8f, 7f, v); line(v, 0.9f, 12f, 0f, 66f, -3f)
            for (i in 0 until 3) {
                val q = 26f + i * 18; val y = sin(s * 9 + i) * 2
                oval(q, y - 1, 7f, 3.6f, v); line(v, 3f, q + 5, y - 2, q + 9, y - 9); oval(q + 11, y - 10, 3.5f, 2f, v); line(v, 1f, q + 8, y - 11, q + 6, y - 17, q + 9, y - 15)
                line(v, 1.4f, q - 4, y, q - 8, y + 8); line(v, 1.4f, q + 4, y, q + 8, y + 7)
                if (i == 2) { glow(q + 15, y - 10, 9f, 0xff4b4b, 0.9f); dot(q + 15, y - 10, 1.7f, 0xff5b5b) }
            }
        }
    }

    // ---- on the house and the lawn

    fun inFront(lawn: Lawn?) {
        val edge = when { snow -> c(0xffffff, 0x8c9acb); m.season == Season.FALL -> c(0x6d5a2f, 0x39426f); else -> c(0x2f6b32, 0x39426f) }
        line(edge, if (snow) 3f else 2f, -w, g + 0.5f, w * 2, g + 0.5f)
        roofTrim()
        yard()
        val room = lawn?.let { it.to - it.from } ?: 0f
        if (lawn != null && room > 44) at((lawn.from + lawn.to) / 2, g + 120, (room / 100f).coerceIn(0.45f, 1.1f)) { centerpiece() }
        // Nothing drifts through the rooms, or over the words.
        val house = Path().apply { moveTo(cx, ridge - 6); lineTo(right + 10, wallTop + 4); lineTo(right, wallTop + 8); lineTo(right, g); lineTo(left, g); lineTo(left, wallTop + 8); lineTo(left - 10, wallTop + 4); close() }
        d.clipPath(house, ClipOp.Difference) { drifting(lawn?.to ?: w) }
    }

    /** Lights and garlands along the roof. */
    private fun roofTrim() {
        val bulbs = when (m.look) {
            HouseLook.CHRISTMAS -> intArrayOf(0xff5b5b, 0x5fd38a, 0xffd35e, 0x6cb8ff)
            HouseLook.HALLOWEEN -> intArrayOf(0xff8a2b, 0xa66bff)
            HouseLook.VALENTINE -> intArrayOf(0xff7aa8, 0xff4d6d, 0xffd0de)
            HouseLook.NEW_YEAR -> intArrayOf(0xffe3a1, 0xfff6dc)
            HouseLook.JULY_4 -> intArrayOf(0xff5b5b, 0xffffff, 0x5a9bff)
            else -> null
        }
        if (bulbs != null) for (e in intArrayOf(-1, 1)) {
            line(mix(0x1a2038, 0x54433c, k), 1.2f, cx, ridge + 8, cx + e * rw, ridge + 8 + rh)
            for (i in 1..15) {
                val t = (i - 0.4f) / 15; val x = cx + e * rw * t; val y = ridge + 11 + rh * t; val v = bulbs[i % bulbs.size]; val b = 0.6f + 0.4f * sin(s * 2.2f + i * Tau / bulbs.size)
                glow(x, y, 15f, v, lerp(0.75f, 0.2f, k) * b)
                if (isLook(HouseLook.VALENTINE)) heart(x, y, 4.5f, v) else oval(x, y, 2.7f, 3.6f, mix(v, 0xffffff, 0.25f * b))
            }
        }
        val flags = when (m.look) {
            HouseLook.BIRTHDAY -> Party
            HouseLook.GAME_DAY -> intArrayOf(0xffffff, 0xe5484d, 0xf5cf45)
            HouseLook.ST_PATRICK -> intArrayOf(0x4fb35c, 0xffffff, 0xf0a03a)
            HouseLook.EASTER -> intArrayOf(0xffc2dc, 0xfff0a8, 0xb9e6ff, 0xcdb9ff)
            else -> null
        }
        if (flags != null) for (e in intArrayOf(-1, 1)) for (i in 0 until 12) {
            val t = (i + 0.5f) / 12
            at(cx + e * rw * t, ridge + 8 + rh * t, 1f, e * slope + sin(s * 2 + i) * 0.1f) { poly(shade(flags[i % flags.size], 0.45f), -7f, 0f, 7f, 0f, 0f, 15f) }
        }
        val pines = isLook(HouseLook.CHRISTMAS)
        if (wreath != null && (pines || isLook(HouseLook.THANKSGIVING))) {
            for (i in 0 until 14) dot(cx + cos(i * Tau / 14) * 10, wreath + sin(i * Tau / 14) * 10, 4f, if (pines) (if (i % 2 == 1) c(0x3f9155, 0x2f7a5c) else c(0x2c7040, 0x235c4a)) else when (i % 3) { 0 -> c(0xd9722a, 0x7d4a3c); 1 -> c(0xf0a03a, 0x8d6440); else -> c(0xa9441f, 0x5e3338) })
            heart(cx, wreath + 12, 5f, if (pines) 0xe5484d else 0xf0c25a)
        }
        if (isLook(HouseLook.HALLOWEEN)) {
            val x = right - 5; val y = wallTop + 42 + sin(s * 0.8f) * 16; val v = mix(0x8f7cc4, 0x15101f, k)
            line(0xe8e6f5, 0.8f, x, wallTop + 4, x, y, a = 0.6f); dot(x, y, 4.5f, v)
            for (e in intArrayOf(-1, 1)) for (i in 0 until 3) line(v, 1f, x, y, x + e * 6, y - 4 + i * 3, x + e * 8, y + i * 4)
        }
        // The lights on the tree inside.
        val f = tree
        if (pines && f != null) {
            for (i in 0 until 12) { val t = (i + 1) / 13f; dot(f.x + sin(i * 2.4f) * (4 + t * 17), f.y - 78 + t * 62, 2f, intArrayOf(0xff5a5a, 0xffd35e, 0x6fc4ff, 0xff9ad2)[i % 4], 0.5f + 0.5f * (0.5f + 0.5f * sin(s * 2.5f + i * 1.7f))) }
            glow(f.x, f.y - 88, 20f, 0xffe08a, 0.5f); star(f.x, f.y - 89, 6f, 0xffe08a)
        }
    }

    /** Small things along the front of the house. */
    private fun yard() {
        when (m.look) {
            HouseLook.SPRING -> for (i in 0 until 9) flower(22 + i * (w - 44) / 8, g + 26 + rnd(i) * 10, 9f, intArrayOf(0xffc93d, 0xff8fb5, 0xffffff)[i % 3], i)
            HouseLook.EASTER -> {
                for (i in 0 until 8) flower(58 + i * (w - 110) / 7, g + 22 + rnd(i) * 8, 9f, intArrayOf(0xffc93d, 0xff8fb5, 0xc77bff)[i % 3], i)
                egg(34f, g + 28, 8f, 0xc5a3ff, 0.2f); egg(w - 39, g + 29, 8f, 0x8fe0a8, -0.2f); egg(w * 0.71f, g + 32, 7f, 0xff9ac4, 0.3f)
            }
            HouseLook.ST_PATRICK -> for (i in 0 until 11) clover(16 + i * (w - 32) / 10, g + 20 + rnd(i) * 18, 5 + rnd(i + 1) * 3)
            HouseLook.HALLOWEEN -> {
                pumpkin(33f, g + 25, 11f, true, 4); pumpkin(w - 37, g + 25, 11f, true, 5)
                ghost(w * 0.61f + sin(s * 0.4f) * 50, g + 24 + sin(s * 1.7f) * 4)
            }
            HouseLook.CHRISTMAS -> { cane(30f, g + 40, 1); cane(w - 31, g + 40, -1) }
            HouseLook.JULY_4 -> { sparkler(34f, g + 44); sparkler(w - 35, g + 44) }
            HouseLook.GAME_DAY -> for (i in 0 until 9) line(c(0x8fa7c9, 0xa5b1dd), 2f, 20 + i * (w - 40) / 8, g + 16, 20 + i * (w - 40) / 8, g + 24, a = 0.8f)
            else -> {}
        }
    }

    /** The one big thing on the lawn. Drawn standing on 0, about 100 wide and 110 tall. */
    private fun centerpiece() {
        when (m.look) {
            HouseLook.WINTER -> snowman()
            HouseLook.SPRING -> for (i in 0 until 15) flower(-36 + i * 5 + rnd(i) * 4, -32 + rnd(i + 2) * 32, 26 + rnd(i + 5) * 16, intArrayOf(0xff5d7a, 0xffc93d, 0xc77bff, 0xff9a4d)[i % 4], i)
            HouseLook.SUMMER -> sunflowersAndPool()
            HouseLook.FALL -> leafPile()
            HouseLook.NEW_YEAR -> newYear()
            HouseLook.VALENTINE -> mailbox()
            HouseLook.ST_PATRICK -> potOfGold()
            HouseLook.EASTER -> bunny()
            HouseLook.JULY_4 -> flags()
            HouseLook.HALLOWEEN -> { pumpkin(-19f, -21f, 23f, true, 1); pumpkin(25f, -15f, 17f, true, 2); pumpkin(3f, -49f, 14f, true, 3) }
            HouseLook.THANKSGIVING -> turkey()
            HouseLook.CHRISTMAS -> { gift(-38f, -38f, 34f, 36f, 0xd8434e, 0xffe3a1); gift(2f, -26f, 38f, 25f, 0x3f9a5c, 0xffffff); gift(10f, -53f, 23f, 22f, 0x4a86dd, 0xffd0de) }
            HouseLook.BIRTHDAY -> cake()
            HouseLook.GAME_DAY -> fieldGoal()
        }
    }

    private fun clear(x: Float, y: Float, words: Float): Float {
        fun far(a: Float, b: Float, c1: Float, d1: Float) = (maxOf(a - x, x - c1, b - y, y - d1) / 16).coerceIn(0f, 1f)
        return minOf(far(cx - 80, head + 20, cx + 80, head + 82), if (words < w - 1) far(words, g + 62, w - 80, g + 98) else 1f)
    }

    private fun drifting(words: Float) {
        val bottom = g + 170
        if (snow) for (i in 0 until 80) {
            val z = 0.5f + rnd(i) * 1.5f
            val x = (rnd(i + 5) * w + sin(s * 0.7f + i) * 16 + s * 5).mod(w); val y = (rnd(i + 9) * bottom + s * (14 + 16 * z)).mod(bottom)
            dot(x, y, z + 0.6f, 0xffffff, lerp(0.75f, 0.95f, k) * clear(x, y, words))
        }
        val confetti = isLook(HouseLook.BIRTHDAY) || isLook(HouseLook.NEW_YEAR)
        val hearts = isLook(HouseLook.VALENTINE)
        val leaves = m.season == Season.FALL
        val petals = isLook(HouseLook.SPRING) || isLook(HouseLook.EASTER)
        if (confetti || hearts || leaves || petals) for (i in 0 until if (confetti) 60 else if (hearts) 22 else 34) {
            val way = s * (16 + rnd(i) * 20) + rnd(i + 3) * 800
            val y = if (hearts) g + 58 - way.mod(660f) else way.mod(bottom)
            val x = (rnd(i + 6) * w + sin(s * 0.8f + i * 2) * 24 + if (hearts) 0f else s * 7).mod(w)
            val turn = s * (0.6f + rnd(i)) + i
            val a = clear(x, y, words)
            if (a <= 0f) continue
            when {
                leaves -> at(x, y, 1f, turn) { path(LeafShape, leafColor(i), a) }
                petals -> oval(x, y, 3.6f, 2.2f, c(0xffd3e2, 0xb78fae), 0.95f * a, turn)
                hearts -> heart(x, y, 5 + rnd(i + 2) * 5, intArrayOf(0xff7aa8, 0xff4d6d, 0xffc2d4)[i % 3], 0.85f * a * sin(PI.toFloat() * way.mod(660f) / 660f), sin(turn) * 0.3f)
                else -> at(x, y, 1f, turn) { val h = 7 * abs(cos(s * 3 + i)) + 0.5f; box(-2f, -h / 2, 4f, h, Party[i % 5], a = a) }
            }
        }
        if (m.season == Season.SUMMER && dark > 0.5f) for (i in 0 until 16) {
            val x = rnd(i) * w + sin(s * 0.5f + i * 3) * 22; val y = g - 142 + rnd(i + 30) * 250 + cos(s * 0.6f + i) * 14; val b = sin(s * 1.5f + i * 2.1f).coerceAtLeast(0f)
            glow(x, y, 12f, 0xe6ff7a, 0.8f * b * dark); dot(x, y, 1.6f, 0xf6ffc0, b)
        }
        if ((m.season == Season.SUMMER || petals) && k > 0.5f) for (i in 0 until 3) {
            val x = (s * 14 + i * 150).mod(w + 40) - 20; val y = g + 20 + sin(s * 1.1f + i * 2) * 14; val f = 0.25f + 0.75f * abs(sin(s * 9 + i))
            for (e in intArrayOf(-1, 1)) { oval(x + e * 4 * f, y - 2, 4.4f * f, 5f, intArrayOf(0xffb03a, 0x7fd0ff, 0xff9ac4)[i]); oval(x + e * 3 * f, y + 4, 3 * f, 3.5f, intArrayOf(0xf28a24, 0x58b2ea, 0xf275aa)[i]) }
            line(0x33291f, 1.4f, x, y - 5, x, y + 6)
        }
    }

    // ---- the things themselves

    private fun leafColor(i: Int) = when (i % 4) { 0 -> c(0xe07b2c, 0x8f5236); 1 -> c(0xf0a93a, 0x9c7140); 2 -> c(0xb5471f, 0x703634); else -> c(0xc9952e, 0x80623c) }

    private fun balloon(x: Float, y: Float, i: Int, z: Float, string: Float) = at(x + sin(s + i) * 4, y, z, sin(s * 0.9f + i) * 0.07f) {
        val v = shade(Party[i % 5], 0.3f)
        d.drawPath(Path().apply { moveTo(0f, 17f); quadraticTo(4f, 17 + string / 2, 0f, 17 + string) }, col(0xffffff, 0.6f), style = Stroke(0.9f))
        oval(0f, 0f, 13f, 16f, v); oval(-4f, -6f, 3f, 5f, 0xffffff, 0.4f, 0.4f); poly(v, -3f, 19f, 3f, 19f, 0f, 15f)
    }

    private fun flower(x: Float, y: Float, h: Float, v: Int, i: Int) = at(x, y, 1f, sin(s * 1.2f + i) * 0.06f) {
        line(c(0x2f7a3c, 0x22503f), 2.2f, 0f, 0f, 0f, -h)
        d.drawPath(Path().apply { moveTo(0f, -2f); quadraticTo(-9f, -6f, -8f, -h * 0.55f); quadraticTo(-1f, -10f, 0f, -2f) }, col(c(0x3f8f49, 0x285a47)))
        d.drawPath(Path().apply { moveTo(-6f, -h); quadraticTo(-8f, -h - 11, -5f, -h - 14); lineTo(-2f, -h - 9); lineTo(0f, -h - 15); lineTo(2f, -h - 9); lineTo(5f, -h - 14); quadraticTo(8f, -h - 11, 6f, -h); quadraticTo(0f, -h + 4, -6f, -h) }, col(shade(v)))
    }

    private fun egg(x: Float, y: Float, r: Float, v: Int, turn: Float) {
        oval(x, y, r * 0.78f, r, shade(v, 0.4f), 1f, turn)
        at(x, y, r / 10, turn) { line(0xffffff, 1.5f, -6f, -1f, -3f, 2f, 0f, -1f, 3f, 2f, 6f, -1f, a = 0.85f); dot(-2f, -5f, 1f, 0xffffff, 0.85f); dot(2f, 6f, 1f, 0xffffff, 0.85f) }
    }

    private fun clover(x: Float, y: Float, r: Float) { for (i in 0 until 4) at(x, y, 1f, i * Tau / 4 + 0.78f + sin(s + x) * 0.06f) { heart(0f, -r * 0.75f, r * 0.62f, c(0x3fae55, 0x2a6b4c)) } }

    private fun pumpkin(x: Float, y: Float, r: Float, face: Boolean, i: Int) {
        shadow(x, y + r * 0.8f, r * 1.2f)
        for ((e, v) in PumpkinRibs) oval(x + e * r, y, r * 0.55f, r * 0.82f, shade(v))
        box(x - r * 0.09f, y - r * 1.08f, r * 0.2f, r * 0.34f, c(0x4c7a38, 0x2c4a38), 2f)
        if (!face) return
        val f = 0.8f + 0.2f * sin(s * 9 + i) * sin(s * 5.3f + i * 3)
        glow(x, y, r * 2.6f, 0xffa531, 0.6f * dark * f)
        at(x, y, r / 20) { path("M-11 -3L-7 -10L-3 -3ZM3 -3L7 -10L11 -3ZM-2 2L0 -2L2 2ZM-13 4Q0 9 13 4Q10 14 4 13L3 10L-1 10L-2 14Q-10 13 -13 4Z", mix(0x3a1608, 0xffe07a, (dark * 1.4f + 0.15f).coerceIn(0f, 1f) * f)) }
    }

    private fun ghost(x: Float, y: Float) = at(x, y, 0.95f, sin(s * 0.8f) * 0.08f) {
        fun hem(i: Int) = 10 + sin(s * 4 + i) * 1.6f
        glow(0f, 0f, 32f, 0xdfe4ff, 0.3f * dark)
        d.drawPath(Path().apply {
            moveTo(-11f, 14f); lineTo(-11f, -3f); quadraticTo(-11f, -15f, 0f, -15f); quadraticTo(11f, -15f, 11f, -3f); lineTo(11f, 14f)
            lineTo(7f, hem(0)); lineTo(3.5f, 14f); lineTo(0f, hem(1)); lineTo(-3.5f, 14f); lineTo(-7f, hem(2)); close()
        }, col(0xf4f3ff, 0.92f))
        oval(-4f, -4f, 1.7f, 2.6f, 0x1b1830); oval(4f, -4f, 1.7f, 2.6f, 0x1b1830); oval(0f, 2f, 1.8f, 2.4f, 0x1b1830)
    }

    private fun cane(x: Float, y: Float, e: Int) {
        val hook = Path().apply { moveTo(x, y); lineTo(x, y - 24); arcTo(Rect(x + e * 6 - 6, y - 30, x + e * 6 + 6, y - 18), if (e > 0) 180f else 0f, if (e > 0) 180f else -180f, false) }
        d.drawPath(hook, col(c(0xb9c6dd, 0x3b4776)), style = Stroke(6.5f, cap = StrokeCap.Round)) // so it shows on snow
        d.drawPath(hook, col(0xffffff), style = Stroke(5f, cap = StrokeCap.Round))
        for (i in 0 until 4) line(0xe5484d, 2.6f, x - 2, y - 2 - i * 7, x + 2, y - 5 - i * 7)
        line(0xe5484d, 2.6f, x + e * 5, y - 31.5f, x + e * 7, y - 28.5f)
    }

    private fun sparkler(x: Float, y: Float) {
        val n = floor(s * 14).toInt()
        line(0x8a8f98, 1.5f, x, y, x, y - 24); glow(x, y - 26, 26f, 0xffd98a, 0.7f * lerp(1f, 0.5f, k))
        for (i in 0 until 12) { val q = i * Tau / 12 + rnd(i + n) * 2; val r = 5 + rnd(i * 3 + n) * 11; line(0xfff3c8, 1.2f, x + cos(q) * 3, y - 26 + sin(q) * 3, x + cos(q) * r, y - 26 + sin(q) * r) }
    }

    private fun snowman() {
        shadow(0f, 0f, 36f)
        val v = c(0xffffff, 0xc3cdf0); val low = c(0xcfdcf0, 0x8f9ccf); val stick = c(0x6d4a35, 0x3b2f45)
        fun ball(y: Float, r: Float) { dot(0f, y, r, low); dot(-r * 0.1f, y - r * 0.08f, r * 0.88f, v) }
        ball(-22f, 25f); ball(-55f, 18f); ball(-80f, 13f)
        val wave = sin(s * 3)
        line(stick, 2.4f, -17f, -58f, -34f, -72 + wave * 4, -40f, -80 + wave * 6); line(stick, 2.4f, 17f, -56f, 33f, -66f)
        dot(-5f, -83f, 1.6f, 0x1a1c2c); dot(4f, -83f, 1.6f, 0x1a1c2c); poly(0xff8f3a, -1f, -80f, -1f, -76f, 14f, -76f)
        for (y in intArrayOf(-60, -52, -28)) dot(0f, y.toFloat(), 1.8f, 0x1a1c2c)
        box(-13f, -71f, 27f, 6f, 0xd8434e, 3f); box(6f, -69f, 6f, 17f, 0xc23a45, 2f)
        box(-15f, -93f, 30f, 4f, 0x232843, 2f); box(-9f, -111f, 18f, 19f, 0x232843, 2f); box(-9f, -98f, 18f, 4f, 0xd8434e)
    }

    private fun sunflowersAndPool() {
        val stem = c(0x2f7a3c, 0x22503f); val leaf = c(0x3f8f49, 0x285a47); val petal = c(0xffc62e, 0x8f7748); val seeds = c(0x6b4021, 0x3a2b3b)
        fun sunflower(x: Float, y: Float, h: Float, i: Int) = at(x, y, 1f, sin(s * 0.9f + i) * 0.04f) {
            line(stem, 3f, 0f, 0f, 0f, -h); oval(-6f, -h * 0.4f, 7f, 4f, leaf, 1f, 0.5f); oval(7f, -h * 0.55f, 8f, 4f, leaf, 1f, -0.5f)
            for (j in 0 until 12) { val q = j * Tau / 12; oval(cos(q) * 10, -h + sin(q) * 10, 6f, 3f, petal, 1f, q) }
            dot(0f, -h, 7f, seeds)
        }
        sunflower(-22f, -20f, 62f, 0); sunflower(-4f, -28f, 78f, 1); sunflower(-32f, -4f, 34f, 2)
        shadow(23f, 0f, 34f)
        path("M-8 -22Q-8 0 23 0Q54 0 54 -22Z", c(0xff6f61, 0x7a4660)); oval(23f, -22f, 31f, 9f, c(0xff8f7f, 0x8d5570)); oval(23f, -22f, 26f, 6.5f, c(0x5cc8e8, 0x2d5c86)); oval(18 + sin(s) * 5, -23f, 10f, 1.8f, 0xffffff, 0.4f)
        val duck = c(0xffd83d, 0x9c8748)
        at(30 + sin(s * 0.8f) * 6, -27 + sin(s * 2), 1f, sin(s * 1.5f) * 0.1f) { dot(0f, 0f, 6f, duck); dot(4f, -7f, 4.5f, duck); poly(0xff8f3a, 7f, -8f, 13f, -6f, 7f, -4f); dot(5f, -8f, 0.9f, 0x221d17) }
    }

    private fun leafPile() {
        shadow(0f, 0f, 44f)
        for (i in 0 until 90) { val q = rnd(i + 200); at((rnd(i) - 0.5f) * 86 * (1 - q * 0.72f), -2 - q * 42, 1f, rnd(i + 9) * 6) { path(LeafShape, leafColor(i)) } }
        line(c(0xc49a63, 0x5b4a50), 3f, 38f, -4f, 20f, -86f)
        for (i in -3..3) line(c(0x8a8f98, 0x535a78), 1.6f, 38f, -16f, 39f + i * 4, 0f)
    }

    private fun newYear() {
        val date = m.now.toLocalDate()
        val year = (if (date.monthValue == 12) date.year + 1 else date.year).toString()
        for (i in 0 until 9) glow(-44f + i * 11, -76f, 26f, 0xffd98a, 0.22f * lerp(0.35f, 1f, dark))
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 38f; textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        val canvas = d.drawContext.canvas.nativeCanvas
        ink.color = 0x591A2348; canvas.drawText(year, 0f, -62f, ink)
        ink.color = 0xFF000000.toInt() or mix(0xffe9b8, 0xe0a92e, k); canvas.drawText(year, 0f, -64f, ink)
        shadow(0f, 0f, 34f)
        for (e in intArrayOf(-1, 1)) at(e * 14f, 0f, 1f, e * (0.1f + 0.05f * sin(s * 2))) {
            val glass = c(0xc3d5ea, 0xcdd8fa)
            oval(0f, 0f, 9f, 2.4f, c(0xd5e4f5, 0xa4b2de)); line(c(0xc3d5ea, 0xa4b2de), 1.8f, 0f, -1f, 0f, -18f)
            path("M-6 -46H6L5 -24Q0 -15 -5 -24Z", glass, 0.55f); path("M-5.6 -39H5.6L5 -24Q0 -15 -5 -24Z", 0xffd766)
            for (i in 0 until 4) dot(-2 + i * 1.4f, -22 - (s * 12 + i * 5).mod(17f), 0.9f, 0xffffff)
        }
    }

    private fun mailbox() {
        shadow(0f, 0f, 26f)
        box(-4f, -46f, 8f, 46f, c(0x8c6248, 0x463a4e))
        path("M-28 -42V-62Q-28 -76 -14 -76H18Q30 -76 30 -62V-42Z", c(0xe2506b, 0x8c3c60)); path("M-28 -42V-62Q-28 -76 -14 -76Q0 -76 0 -62V-42Z", c(0xc83c58, 0x74314f))
        box(20f, -82f, 3f, 20f, 0xfff2dc); box(20f, -82f, 12f, 8f, 0xfff2dc); heart(15f, -54f, 7f, 0xffd9e3)
        at(-14f, -60f, 1f, -0.12f + sin(s * 2) * 0.04f) { box(-10f, -7f, 20f, 14f, 0xfff6ec, 1f); heart(0f, 0f, 4f, 0xff4d6d) }
        for (i in 0 until 4) { val t = (s * 0.28f + i / 4f).mod(1f); heart(-18 + sin(t * 6 + i) * 10, -70 - t * 40, 4 + t * 3, 0xff6b8f, sin(t * PI.toFloat())) }
    }

    private fun potOfGold() {
        shadow(0f, 0f, 36f)
        for (i in 0 until 20) dot((rnd(i) - 0.5f) * 50, -44 - rnd(i + 4) * 14 * (1 - abs(rnd(i) - 0.5f)), 5f, if (i % 2 == 1) c(0xffd447, 0xb8954a) else c(0xeab32a, 0x967640))
        path("M-30 -42H30Q38 -4 20 0H-20Q-38 -4 -30 -42Z", c(0x2d3040, 0x191c2e)); box(-35f, -47f, 70f, 8f, c(0x3b3f52, 0x23273d), 4f)
        for (i in 0 until 4) { val b = sin((s * 0.7f + i / 4f).mod(1f) * PI.toFloat()); star(-22f + i * 15, -56f - (i % 2) * 8, 7 * b, 0xfff6c8, b) }
        clover(-46f, -14f, 9f); clover(44f, -4f, 7f)
    }

    private fun bunny() {
        val t = (s / 2.6f).mod(1f); val hop = abs(sin(t * Tau)) * 14; val white = c(0xffffff, 0xb9c2e4); val under = c(0xe3dce6, 0x8f98c0)
        shadow(0f, 0f, 30 - hop * 0.5f)
        at(0f, -28 - hop, 1.05f) {
            dot(17f, 14f, 6f, white); oval(0f, 6f, 18f, 20f, under); oval(-1f, 5f, 16f, 18.5f, white); oval(-10f, 23f, 9f, 4.5f, white); oval(9f, 23f, 9f, 4.5f, white)
            for (e in intArrayOf(-1, 1)) at(e * 6f, -24f, 1f, e * (0.12f + hop * 0.012f)) { oval(0f, -14f, 4.6f, 15f, white); oval(0f, -13f, 2.2f, 11f, 0xffb9cf) }
            dot(0f, -18f, 13f, white); dot(-5f, -20f, 1.9f, 0x2a2333); dot(5f, -20f, 1.9f, 0x2a2333); oval(0f, -14.5f, 2.2f, 1.6f, 0xff8fb0); dot(-8f, -14f, 2.6f, 0xffc8d8, 0.8f); dot(8f, -14f, 2.6f, 0xffc8d8, 0.8f)
        }
        egg(-38f, -10f, 11f, 0xff9ac4, -0.2f); egg(42f, -8f, 10f, 0x8fd6ff, 0.25f); egg(32f, -20f, 8f, 0xffe07a, -0.1f)
    }

    private fun flags() {
        fun flag(x: Float, z: Float, i: Int) = at(x, 0f, z) {
            fun wave(q: Float) = sin(s * 4 - q * 0.22f + i) * (q / 14)
            fun strip(top: Float, bottom: Float, to: Int, v: Int) = d.drawPath(Path().apply {
                moveTo(0f, top); for (q in 3..to step 3) lineTo(q.toFloat(), top + wave(q.toFloat())); for (q in to downTo 0 step 3) lineTo(q.toFloat(), bottom + wave(q.toFloat())); close()
            }, col(v))
            line(c(0xe8dcc4, 0x9095b5), 2.5f, 0f, 0f, 0f, -66f); dot(0f, -67f, 2.4f, 0xffd35e)
            for (j in 0 until 7) strip(-64f + j * 3, -61f + j * 3, 30, shade(if (j % 2 == 1) 0xffffff else 0xd8343f, 0.35f))
            strip(-64f, -52f, 12, c(0x2a4a9c, 0x26356e))
            for ((a, b) in FlagStars) dot(a, b + wave(a), 0.8f, 0xffffff)
        }
        flag(-38f, 0.9f, 0); flag(-10f, 1.25f, 1); flag(21f, 0.9f, 2)
    }

    private fun turkey() {
        shadow(4f, 0f, 30f)
        val bob = sin(s * 2.4f) * 2
        at(4f, -23f, 0.98f) {
            for (i in -4..4) at(0f, 0f, 1f, i * 0.34f + sin(s * 1.2f) * 0.02f) {
                oval(0f, -27f, 8f, 21f, when (abs(i) % 3) { 0 -> c(0xa9441f, 0x5e3036); 1 -> c(0xe07b2c, 0x80503c); else -> c(0xf0b03a, 0x8c7044) }); oval(0f, -41f, 4.5f, 5f, c(0xfff0cd, 0xa39aa6))
            }
            dot(0f, 0f, 18f, c(0x7a4a2c, 0x4a3340)); oval(0f, 4f, 11f, 12f, c(0x94603a, 0x5b4048))
            at(0f, bob, 1f, bob * 0.02f) {
                oval(0f, -19f, 7.5f, 9f, c(0x8f5a35, 0x573c46)); for (e in intArrayOf(-3, 3)) { dot(e.toFloat(), -21f, 1.7f, 0xffffff); dot(e.toFloat(), -21f, 0.9f, 0x1b1620) }
                poly(0xffb52e, -3f, -18f, 3f, -18f, 0f, -13f); oval(3f, -12f, 1.8f, 4f, 0xe5484d)
            }
            for (e in intArrayOf(-1, 1)) line(0xf0a03a, 2f, e * 6f, 16f, e * 6f, 22f, e * 11f, 22f)
        }
        pumpkin(40f, -9f, 10f, false, 0); pumpkin(-34f, -9f, 9f, false, 0)
    }

    private fun gift(x: Float, y: Float, w: Float, h: Float, v: Int, ribbon: Int) {
        shadow(x + w / 2, y + h, w * 0.65f)
        box(x, y, w, h, shade(v, 0.3f), 2f); box(x + w * 0.42f, y, w * 0.16f, h, ribbon)
        box(x - 2, y, w + 4, h * 0.24f, c(mix(v, 0xffffff, 0.18f), mix(v, 0x1a2044, 0.2f)), 2f); box(x + w * 0.42f, y, w * 0.16f, h * 0.24f, ribbon)
        for (e in intArrayOf(-1, 1)) oval(x + w / 2 + e * 6, y - 4, 7f, 4f, ribbon, 1f, e * -0.45f)
    }

    private fun cake() {
        shadow(0f, 0f, 40f); balloon(-35f, -68f, 0, 1f, 40f); balloon(37f, -74f, 2, 1f, 46f)
        box(-32f, -30f, 64f, 30f, c(0xf5b8cb, 0x8d6687), 5f); box(-22f, -54f, 44f, 26f, c(0xfff1dd, 0xa99fb5), 5f)
        for (i in 0 until 8) oval(-28f + i * 8, -29f, 4.4f, 6f, c(0xffffff, 0xc6c5dc)); for (i in 0 until 6) oval(-19 + i * 7.7f, -53f, 4.2f, 5f, c(0xff7fa5, 0xa35a84))
        for (i in 0 until 4) {
            val x = -15f + i * 10; val f = sin(s * 11 + i * 2) * 0.8f
            box(x - 1.5f, -70f, 3f, 14f, intArrayOf(0x5cc8e8, 0xffd35e, 0x9d7bff, 0x6fd08c)[i]); glow(x, -76f, 18f, 0xffbe4d, 0.6f * lerp(1f, 0.4f, k))
            d.drawPath(Path().apply { moveTo(x - 2.5f, -72f); quadraticTo(x - 3, -77f, x + f, -82f); quadraticTo(x + 3, -77f, x + 2.5f, -72f); quadraticTo(x, -69f, x - 2.5f, -72f) }, col(0xffd35e))
        }
    }

    private fun fieldGoal() {
        val post = c(0xffc72e, 0xb8954a)
        shadow(0f, 2f, 22f); line(post, 5f, 0f, 0f, 0f, -32f); line(post, 5f, -26f, -32f, 26f, -32f); line(post, 4f, -26f, -32f, -26f, -94f); line(post, 4f, 26f, -32f, 26f, -94f)
        val t = (s / 3.2f).mod(1f)
        if (t < 0.75f) {
            val q = t / 0.75f
            at(lerp(188f, -4f, q), lerp(-80f, -70f, q) - sin(q * PI.toFloat()) * 34, lerp(1f, 0.55f, q), -s * 9) {
                path("M-20 0Q-9 -13 0 -13Q9 -13 20 0Q9 13 0 13Q-9 13 -20 0Z", c(0x8b4a2b, 0x5a3540)); line(0xffffff, 1.6f, -7f, -3f, 7f, -3f)
                for (i in -2..2) line(0xffffff, 1.3f, i * 3f, -5.5f, i * 3f, -0.5f)
                for (e in intArrayOf(-1, 1)) line(0xffffff, 1.5f, e * 13f, -7f, e * 14.5f, 0f, e * 13f, 7f, a = 0.85f)
            }
        } else { val e = (t - 0.75f) * 4; for (i in 0 until 14) { val q = i * Tau / 14; dot(cos(q) * 40 * e, -68 + sin(q) * 30 * e, 2.2f, Party[i % 3], 1 - e) } }
    }
}

private val Limbs = listOf(floatArrayOf(-1f, 45f, 24f, 4f, 44f, -22f), floatArrayOf(0f, 22f, -16f, -10f, -22f, -44f), floatArrayOf(1f, 6f, 12f, -28f, 10f, -62f), floatArrayOf(24f, 4f, 22f, -20f, 32f, -44f), floatArrayOf(0f, 0f, 30f, -10f, 58f, 6f))
private val PumpkinRibs = listOf(-0.55f to 0xd5651c, 0.55f to 0xd5651c, -0.28f to 0xec7d28, 0.28f to 0xec7d28, 0f to 0xf79238)
private val FlagStars = listOf(3f to -61f, 8f to -61f, 5.5f to -58f, 3f to -55f, 8f to -55f)
