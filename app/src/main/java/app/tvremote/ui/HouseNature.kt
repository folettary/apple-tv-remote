package app.tvremote.ui

import android.graphics.Bitmap
import android.graphics.Path
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/* The sky's and the garden's pictures: clouds, smoke, the moon, trees grown branch by branch, and the ground. */

// ---------------------------------------------------------------- the sky, the same all year

/** One cloud: all of it, and the parts the light gets to from the left or from the right. */
internal class Cloud(val body: Bitmap, val lit: List<Bitmap>)

internal object SkyArt {
    private val sheets = List(5) { lazy { grown(11 + it * 13) } }
    private val wisps = List(6) { lazy { puff(it + 1) } }
    fun cloud(i: Int): Cloud = sheets[i].value
    fun wisp(i: Int): Bitmap = wisps[i].value
    val moon: Bitmap by lazy { moon(160) }
    val flake: Bitmap by lazy { softDot(32) { t -> if (t < 0.42f) 1f - t * 0.24f else (1 - t) / 0.58f * 0.9f } }
    val blurredFlake: Bitmap by lazy { softDot(48) { t -> if (t < 0.5f) 0.6f - t * 0.54f else (1 - t) / 0.5f * 0.33f } }

    /** What takes the longest, each to be painted on its own thread. */
    val parts: List<Lazy<*>> get() = sheets + wisps

    /** Lumps of air with the light worn down on its way through them. */
    private fun grown(seed: Int, w: Int = 230, h: Int = 120): Cloud {
        val r = Dice(seed); val d = FloatArray(w * h)
        val n = 26; val peak = 0.32f + r.roll() * 0.36f
        val balls = Array(n) { i ->
            val t = (i + 0.5f) / n
            val up = exp(-((t - peak) / 0.27f).pow(2)) * 0.85f + 0.15f * sin(t * PI.toFloat())
            val q = (9 + up * 20) * (0.75f + r.roll() * 0.5f)
            floatArrayOf(w * (0.13f + 0.74f * t) + (r.roll() - 0.5f) * 10, max(q * 1.28f + 6, h * 0.74f - q * 0.6f - up * h * r.roll() * 0.42f), q)
        }
        for (y in 0 until h) for (x in 0 until w) {
            val wx = x + (cloudy(x * 0.035f + seed, y * 0.035f, 3) - 0.5f) * 15; val wy = y + (cloudy(x * 0.035f + 40, y * 0.035f + seed, 3) - 0.5f) * 13
            var v = 0f
            for (b in balls) { val a = wx - b[0]; val c = wy - b[1]; val e = 1 - (a * a + c * c) / (b[2] * b[2] * 1.5f); if (e > 0) v += e }
            if (v > 0f) v = v * 1.1f - (1 - cloudy(x * 0.055f + seed * 3, y * 0.06f, 5)) * 0.95f
            d[y * w + x] = v * (1 - easeBetween(h * 0.68f, h * 0.9f, y + (noise(x * 0.09f, seed.toFloat()) - 0.5f) * 9))
        }
        fun alpha(i: Int) = easeBetween(0f, 0.85f, d[i])
        fun lit(dx: Float) = mask(w, h) { x, y ->
            val a = alpha(y * w + x)
            if (a <= 0f) 0f else {
                var t = 0f
                for (j in 1 until 15) { val p = (x + dx * j * 2.3f).toInt(); val q = (y - 0.83f * j * 2.3f).toInt(); if (p < 0 || q < 0 || p >= w) break; t += d[q * w + p].coerceIn(0f, 1.3f) }
                a * (exp(-t * 0.21f) * 1.3f).coerceIn(0f, 1f)
            }
        }
        return Cloud(mask(w, h) { x, y -> alpha(y * w + x) }, listOf(lit(-0.55f), lit(0.55f)))
    }

    /** A wisp of smoke, curled in on itself. */
    private fun puff(seed: Int, n: Int = 80) = mask(n, n) { x, y ->
        val u = x * 2f / n - 1; val v = y * 2f / n - 1
        val a = cloudy(x * 0.05f + seed * 9, y * 0.05f, 3); val b = cloudy(x * 0.05f, y * 0.05f + seed * 5, 3)
        val f = cloudy(u * 2.2f + a * 2.6f + seed, v * 2.2f + b * 2.6f, 4)
        easeBetween(0f, 0.75f, 1 - hypot(u, v) + (f - 0.5f) * 0.7f) * (f * 1.9f - 0.35f).coerceIn(0f, 1f)
    }

    private fun moon(n: Int): Bitmap {
        val r = Dice(5); val pits = Array(26) { floatArrayOf(r.roll() * 2 - 1, r.roll() * 2 - 1, 0.03f + r.roll() * r.roll() * 0.16f) }
        val px = IntArray(n * n)
        for (y in 0 until n) for (x in 0 until n) {
            val u = (x + 0.5f) / n * 2 - 1; val v = (y + 0.5f) / n * 2 - 1; val d = hypot(u, v)
            if (d >= 1f) continue
            var g = 1 - 0.24f * easeBetween(0.48f, 0.66f, cloudy(u * 1.7f + 3, v * 1.7f + 8, 4)) - 0.1f * cloudy(u * 7 + 20, v * 7 + 20, 3)
            for ((a, b, s) in pits) { val e = hypot(u - a, v - b) / s; if (e < 1.2f) g += if (e < 1) -0.07f + 0.12f * easeBetween(0.6f, 1f, e) * (if (u < a) -1 else 1) else 0.05f }
            g = (g * (0.72f + 0.28f * sqrt(1 - d * d))).coerceIn(0f, 1f)
            px[y * n + x] = argb(((255 * g).toInt() shl 16) or ((249 * g).toInt() shl 8) or (230 * g).toInt(), (1 - d) * n / 2)
        }
        return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
    }

}

// ---------------------------------------------------------------- the garden, one for each season

/** Trees are painted from the fork of the trunk, which is their 0; the trunk runs on down past any lawn. */
internal const val TrunkBelow = 520f
/** The ground repeats, mirrored, past its own width. */
internal const val GroundWide = 411f

internal class Garden private constructor(val hills: Painting, val ground: Painting, val left: TreeArt, val right: TreeArt) {
    companion object {
        /** [hills] are far off, from [HillsUp] over the ground to there. */
        suspend fun painted(season: Season, u: Float): Garden = coroutineScope {
            val hills = async { Painting(0f, -HillsUp, GroundWide, HillsUp - 100, u) { paintHills(season) } }
            val ground = async { Painting(0f, -4f, GroundWide, 194f, u) { paintGround(season) } }
            val left = async { TreeArt(season, u, 1) }
            val right = async { TreeArt(season, u, -1) }
            Garden(hills.await(), ground.await(), left.await(), right.await())
        }
    }
}
internal const val HillsUp = 420f

/** A tree in pieces that move a little apart in the wind: the leaves behind, the wood, the leaves in front. */
internal class TreeArt(season: Season, u: Float, side: Int) {
    val wood: Painting
    val leaves: List<Painting>
    init {
        if (season == Season.WINTER && side < 0) {
            wood = Painting(-84f, -84f, 168f, 84 + TrunkBelow, u) { fir(0f, -82f, 392f, 64f, 12, Fir, true, 10.5f) }
            leaves = emptyList()
        } else {
            val t = if (side > 0) Growth(4, 13f, if (season == Season.WINTER) 0.84f else 0.72f, 1) else Growth(19, 10f, 0.66f, -1)
            wood = Painting(-75f, -140f, 190f.takeIf { side > 0 } ?: 150f, 140 + TrunkBelow, u) { wood(t, 0x80604a, season == Season.WINTER) }
            leaves = if (season == Season.WINTER) emptyList() else List(3) { i -> Painting(-80f, -140f, 200f, 220f, u) { leaves(t.tips, LeafColors.getValue(season), i, (if (side > 0) 40 else 50) + i) } }
        }
    }
}

internal val LeafColors = mapOf(Season.SPRING to intArrayOf(0xf3b6cf, 0xfbd6e4, 0xd98bb0), Season.SUMMER to intArrayOf(0x3f8f45, 0x62b257, 0x2b6b3a), Season.FALL to intArrayOf(0xd9722a, 0xf0a03a, 0xa9441f))
internal val Fir = intArrayOf(0x2f6b4a, 0x5c9a68, 0x143a2f)

/** Dark, plain or lit, for [t] from 0 to 1. [pal] is plain, lit, dark. */
internal fun tint(pal: IntArray, t: Float): Int { val q = t.coerceIn(0f, 1f); return if (q < 0.5f) mix(pal[2], pal[0], q * 2) else mix(pal[0], pal[1], q * 2 - 1) }

/** A tree that grew: limbs split and thin out. [wood] is every piece of it, thickest first; the twigs end at [tips]. */
private class Growth(seed: Int, girth: Float, private val big: Float, side: Int) {
    val wood = ArrayList<FloatArray>(); val tips = ArrayList<FloatArray>()
    private val r = Dice(seed)
    init {
        var px = -8f * side; var py = TrunkBelow
        for (i in 1..30) { val t = i / 30f; val x = between(-8f * side, 0f, t) + sin(t * 7) * 1.6f; val y = between(TrunkBelow, 0f, t); wood += floatArrayOf(px, py, x, y, girth * (1.25f - 0.55f * t)); px = x; py = y }
        limb(px, py, -1.98f, 46 * big, girth * 0.56f, 5); limb(px, py, -1.28f, 50 * big, girth * 0.6f, 5); limb(px, py + 14, if (side > 0) -0.62f else -2.5f, 50 * big, girth * 0.44f, 5)
    }
    private fun limb(x: Float, y: Float, turn: Float, long: Float, w: Float, n: Int) {
        var a = turn; var px = x; var py = y
        for (i in 0 until 5) {
            a += (r.roll() - 0.5f) * 0.3f - cos(a) * 0.015f * (n - 3)
            val nx = px + cos(a) * long / 5; val ny = py + sin(a) * long / 5
            wood += floatArrayOf(px, py, nx, ny, w * (1 - 0.34f * i / 5)); px = nx; py = ny
            if (n > 0 && i in 2..3 && r.roll() < 0.55f) limb(px, py, a + (if (r.roll() < 0.5f) -1 else 1) * (0.5f + r.roll() * 0.5f), long * (0.45f + r.roll() * 0.25f), w * (1 - 0.34f * (i + 1) / 5) * 0.55f, n - 2)
        }
        if (n <= 0 || w < 0.6f) { tips += floatArrayOf(px, py); return }
        limb(px, py, a - 0.22f - r.roll() * 0.38f, long * (0.68f + r.roll() * 0.16f), w * 0.62f, n - 1)
        limb(px, py, a + 0.22f + r.roll() * 0.38f, long * (0.68f + r.roll() * 0.16f), w * 0.58f, n - 1)
    }
}

private fun Pen.wood(t: Growth, v: Int, snowy: Boolean) {
    val r = Dice(3); val dark = darker(v, 0.45f); val lit = lighter(v, 0.24f)
    for ((a, b, x, y, w) in t.wood) line(dark, w, a, b, x, y)
    for ((a, b, x, y, w) in t.wood) if (w > 1) line(v, w * 0.68f, a - w * 0.12f, b - w * 0.06f, x - w * 0.12f, y - w * 0.06f)
    for ((a, b, x, y, w) in t.wood) if (w > 1.6f) line(lit, w * 0.2f, a - w * 0.27f, b - w * 0.1f, x - w * 0.27f, y - w * 0.1f, 0.8f)
    // Bark
    for ((a, b, x, y, w) in t.wood) if (w > 5) repeat(9) {
        val q = (r.roll() - 0.5f) * w * 0.8f; val s = r.roll(); val l = 0.25f + r.roll() * 0.35f
        line(if (r.roll() < 0.6f) darker(v, 0.55f) else lit, 0.5f + r.roll() * 0.5f, between(a, x, s) + q, between(b, y, s), between(a, x, s + l) + q + r.roll() - 0.5f, between(b, y, s + l), 0.55f)
    }
    if (snowy) for ((a, b, x, y, w) in t.wood) {
        val level = abs(x - a) / hypot(x - a, y - b)
        if (level < 0.42f) continue
        val thick = min(3.4f, 0.8f + w * 0.5f) * level; val q = w * 0.36f
        line(0xc3d2ee, thick, a, b - q, x, y - q); line(Snow, thick * 0.66f, a, b - q - thick * 0.22f, x, y - q - thick * 0.22f)
    }
}

private fun Pen.leaves(tips: List<FloatArray>, pal: IntArray, part: Int, seed: Int) {
    val r = Dice(seed); val mid = tips.map { it[1] }.average().toFloat()
    for ((cx, cy) in tips.filterIndexed { i, _ -> i % 3 == part }.sortedByDescending { it[1] }) {
        val big = 9 + r.roll() * 9 - part * 1.5f
        repeat(46) {
            val a = r.roll() * FullTurn; val d = sqrt(r.roll()) * big; val dx = cos(a) * d; val dy = sin(a) * d * 0.8f
            val v = tint(pal, 0.46f - dy / big * 0.5f - dx / big * 0.26f + (part - 1) * 0.2f - (cy - mid) / 190 + (r.roll() - 0.5f) * 0.3f)
            val l = 1.7f + r.roll() * 1.7f
            c.save(); c.rotate(r.roll() * 360, cx + dx, cy + dy); egg(cx + dx, cy + dy, l, l * 0.56f, v); c.restore()
        }
    }
}

/** Every needle of a fir, tier over tier, with snow lying on the boughs if there is any. */
internal fun Pen.fir(cx: Float, top: Float, base: Float, half0: Float, seed: Int, pal: IntArray, snowy: Boolean, step: Float) {
    val r = Dice(seed); val tall = base - top
    box(cx - half0 * 0.06f, top + tall * 0.5f, half0 * 0.12f, tall * 0.5f + 4, 0x5b3d2b)
    val tiers = (tall / step).toInt()
    // Needles of one shade go down together.
    val shades = 9; val needles = Array(shades) { FloatArray(4 * 400) }; val many = IntArray(shades)
    fun lay() { for (i in 0 until shades) { if (many[i] > 0) lines(needles[i], many[i], tint(pal, i / (shades - 1f)), 0.7f); many[i] = 0 } }
    for (i in tiers downTo 0) {
        val t = i / tiers.toFloat(); val y = top + tall * t * 0.985f; val half = half0 * (0.05f + 0.95f * t.pow(0.86f)) * (0.88f + r.roll() * 0.2f)
        val n = max(3, (half / 2.6f + 0.5f).toInt())
        for (s in FloatArray(n) { j -> j / (n - 1f) * 2 - 1 + (r.roll() - 0.5f) * 0.12f }.sortedByDescending { abs(it) }) {
            val ex = cx + s * half; val ey = y + step * (0.5f + 0.5f * abs(s)) + r.roll() * 2.4f; val sx = cx + s * half * 0.1f; val sy = y - half * 0.24f - step * 0.6f
            val m = max(4, (hypot(ex - sx, ey - sy) / 1.15f).toInt()); val way = atan2(ey - sy, ex - sx)
            for (q in 0 until m) {
                val f = q / m.toFloat(); val x = between(sx, ex, f); val yy = between(sy, ey, f) - sin(f * PI.toFloat()) * half * 0.05f
                val e = (0.35f + 0.65f * f) * (2.4f + step * 0.28f); val a = way + (if (q % 2 == 1) 1 else -1) * (0.5f + r.roll() * 0.5f)
                val k = ((f * 0.75f - s * 0.22f + (r.roll() - 0.5f) * 0.3f - 0.02f).coerceIn(0f, 1f) * (shades - 1) + 0.5f).toInt()
                val o = many[k]; needles[k][o] = x; needles[k][o + 1] = yy; needles[k][o + 2] = x + cos(a) * e; needles[k][o + 3] = yy + sin(a) * e + e * 0.3f; many[k] = o + 4
                if (many[k] >= 1600) lay()
            }
            lay()
            if (snowy && r.roll() < 0.8f) {
                val f0 = 0.5f + r.roll() * 0.15f; val w = min(7f, 1.6f + half * 0.085f)
                for (q in 0 until 5) {
                    val f = between(f0, 0.97f, q / 4f); val x = between(sx, ex, f); val yy = between(sy, ey, f) - sin(f * PI.toFloat()) * half * 0.05f - 0.6f; val z = w * (0.65f + 0.35f * sin((q + 0.6f) / 5 * PI.toFloat()))
                    egg(x, yy + 0.5f, z * 0.8f, z * 0.42f, 0xa9bbe0); egg(x - 0.3f, yy - 0.15f, z * 0.72f, z * 0.32f, mix(0xeef4ff, Snow, r.roll()))
                }
            }
        }
    }
}

private val TreeCone = shape("M0-1L-.2 .3 .2 .3Z")
private fun Pen.paintHills(season: Season) {
    val v = when (season) { Season.SPRING -> 0x7fae7a; Season.SUMMER -> 0x5f9a63; Season.FALL -> 0xb98a52; Season.WINTER -> 0xcfdcf0 }
    val w = GroundWide
    fun edge(base: Float, high: Float, f: Float, seed: Float) = FloatArray(140) { i -> base - abs(i * 3 - w / 2) * 0.1f - (cloudy(i * 3 * f + seed, seed, 4) - 0.5f) * high }
    fun land(e: FloatArray) = Path().apply { moveTo(0f, 0f); e.forEachIndexed { i, y -> lineTo(i * 3f, y) }; lineTo(w + 9, 0f); close() }
    val far = edge(-317f, 90f, 0.012f, 4f); val near = edge(-264f, 50f, 0.02f, 12f)
    path(land(far), ramp(0f, -382f, 0f, -232f, floatArrayOf(0f, 1f), argb(mix(v, 0xb9c8ea, 0.45f)), argb(mix(v, 0xdbe6f6, 0.5f))))
    path(land(near), ramp(0f, -302f, 0f, -142f, floatArrayOf(0f, 1f), argb(v), argb(darker(v, 0.25f))))
    // A line of firs along each ridge
    val r = Dice(9)
    for ((line, z, pale) in listOf(Triple(far, 0.55f, 0.55f), Triple(near, 1f, 0.15f))) line.forEachIndexed { i, y ->
        repeat(2) {
            val h = (9 + r.roll() * 15) * z; val x = i * 3 + r.roll() * 3
            at(x, y, h) { path(TreeCone, mix(if (season == Season.FALL && r.roll() < 0.5f) 0xa8622c else 0x2f5f4c, 0xc4d2ee, pale)) }
            if (season == Season.WINTER) at(x, y, h) { path("M0-1L-.14-.3 0-.45 .08-.4Z", 0xeaf1ff, 0.8f) }
        }
    }
}

private fun Pen.paintGround(season: Season) {
    val r = Dice(21); val w = GroundWide; val h = 190f
    if (season == Season.WINTER) {
        rect(0f, 0f, w + 2, h, ramp(0f, 0f, 0f, h, floatArrayOf(0f, 0.5f, 1f), argb(0xdfe8f8), argb(0xf3f7ff), argb(0xcfdcf2)))
        // Drifts: each a soft crest with blue shade behind it
        for (d in listOf(floatArrayOf(60f, 40f, 170f, 22f), floatArrayOf(330f, 46f, 190f, 24f), floatArrayOf(190f, 80f, 210f, 26f), floatArrayOf(20f, 110f, 180f, 28f), floatArrayOf(370f, 124f, 200f, 30f), floatArrayOf(190f, 148f, 230f, 30f))) {
            val (x, y, rx, ry) = d
            c.save(); c.translate(x, y); c.scale(1f, ry / rx)
            fill.shader = android.graphics.RadialGradient(0f, 0f, rx, intArrayOf(argb(Snow, 0f), argb(Snow, 0.6f), argb(Snow, 0.45f), argb(Snow, 0f)), floatArrayOf(0f, 0.75f, 0.9f, 1f), android.graphics.Shader.TileMode.CLAMP)
            fill.color = -0x1000000; c.drawCircle(0f, 0f, rx, fill); c.restore()
            contact(x + rx * 0.3f, y - ry * 1.02f, rx * 0.8f, ry * 0.34f, 0.13f, 0x3f5da8)
        }
        repeat(900) { rect(r.roll() * w, r.roll() * h, 0.8f + r.roll(), 0.5f, if (r.roll() < 0.5f) Snow else 0xa9bde6, 0.12f + r.roll() * 0.25f) }
        // Somebody walked up to the house.
        for (i in 0..12) { val t = i / 12f; val z = 1 - 0.5f * t; val x = between(258f, 300f, t) + (if (i % 2 == 1) 3.4f else -3.4f) * z + sin(t * 5) * 7; val y = between(50f, 9f, t.pow(0.8f)); egg(x, y, 2.3f * z, 3.6f * z, 0x8ea4d6, 0.75f); egg(x + 0.5f, y + 3 * z, 2.2f * z, 1.1f * z, Snow, 0.9f) }
        return
    }
    val pal = GrassColors.getValue(season)
    rect(0f, 0f, w + 2, h, ramp(0f, 0f, 0f, h, floatArrayOf(0f, 1f), argb(pal[0]), argb(darker(pal[2], 0.15f))))
    val blade = Path()
    repeat(6500) { i ->
        val t = i / 6500f; val y = -1 + t * (h + 6); val x = r.roll() * w; val l = (3 + t * 8) * (0.6f + r.roll() * 0.7f)
        blade.rewind(); blade.moveTo(x, y); blade.quadTo(x + (r.roll() - 0.5f) * 2, y - l * 0.6f, x + (r.roll() - 0.5f) * l * 0.9f, y - l)
        outline(blade, tint(pal, cloudy(x * 0.02f, y * 0.04f, 3) * 1.5f - 0.3f + (r.roll() - 0.5f) * 0.6f), 0.6f + t * 0.7f)
    }
    if (season == Season.FALL) repeat(170) { i -> val y = 6 + r.roll() * (h - 6); leaf(r.roll() * w, y, (1.7f + y / 60) * (0.8f + r.roll() * 0.4f), r.roll() * FullTurn, FallLeaves[i % 4], 0.6f) }
}
internal val GrassColors = mapOf(Season.SPRING to intArrayOf(0x5aa14c, 0x93cf6d, 0x2f6e36), Season.SUMMER to intArrayOf(0x4a9440, 0x83c25a, 0x245f2e), Season.FALL to intArrayOf(0x93853f, 0xc2ae5c, 0x5a4f28))
internal val FallLeaves = intArrayOf(0xe07b2c, 0xf0a93a, 0xb5471f, 0xc9952e)

private val MapleLeaf = "M0-9L1.7-5.6 4.2-7 3.7-3.6 8-4 6.4-1.3 8 .3 4.3 1.8 4.7 4 .7 3.3 .5 9H-.5L-.7 3.3-4.7 4-4.3 1.8-8 .3-6.4-1.3-8-4-3.7-3.6-4.2-7-1.7-5.6Z"
internal fun Pen.leaf(x: Float, y: Float, z: Float, turn: Float, v: Int, flip: Float = 1f) = at(x, y, z / 5, turn) {
    c.scale(flip, 1f); solid(MapleLeaf, v)
    if (z > 3.4f) { line(darker(v), 0.7f, 0f, -6f, 0f, 7f, 0.7f); seg(darker(v), 0.5f, -5f, -2f, 0f, 2f, 5f, -2f, a = 0.6f) }
}
