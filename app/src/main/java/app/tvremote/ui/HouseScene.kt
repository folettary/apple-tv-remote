package app.tvremote.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Everything around the house that follows the clock and the calendar: the sky behind it, the
 * lawn, and the decorations. All of it is worked out from the time [HouseScene.s] in seconds,
 * nothing is remembered between frames. Decorations keep out of the rooms (but for a Christmas
 * tree), and nothing drifts in front of them, so a lit room still means a TV that's on.
 *
 * This runs for every frame, so it only places paintings, soft masks, dots and lines. Anything with
 * a gradient or a detailed shape belongs in a painting (see HouseStudio.kt), through [still].
 */

/** The free part of the lawn between the buttons and the next house, in dp: where the one big thing stands. */
internal class Lawn(val from: Float, val to: Float)

/** The sky, the hills and the trees behind the house, and the lawn it stands on. */
internal fun DrawScope.drawSurroundings(p: HousePaints, m: HouseMoment, s: Float) = onStage(p, m, s) { behind() }

/** Decorations on the house and the lawn, and whatever is falling. */
internal fun DrawScope.drawDecorations(p: HousePaints, m: HouseMoment, s: Float, lawn: Lawn?) = onStage(p, m, s) { inFront(lawn) }

internal inline fun DrawScope.onStage(p: HousePaints, m: HouseMoment, s: Float, draw: HouseScene.() -> Unit) {
    val c = drawContext.canvas.nativeCanvas
    c.save(); c.scale(p.u, p.u)
    p.scene.set(c, m, s); p.scene.draw()
    c.restore()
}

private const val Heart = "M0 9C-14-1-9-11-4.5-10-1.5-9.5 0-7 0-6 0-7 1.5-9.5 4.5-10 9-11 14-1 0 9Z"
private val Party = intArrayOf(0xff5f82, 0xffd04a, 0x48c2ea, 0x9670ff, 0x5dd083)

internal class HouseScene(private val p: HousePaints) {
    val pen = Pen(Canvas())
    var s = 8f
        private set
    val l = p.lines
    private val w = l.cx * 2
    private val g = l.g
    private val cx = l.cx
    private val ridge = l.ridge
    private val end = g + 128
    private val head = p.lines.plan.head / p.u
    private val snow = p.season == Season.WINTER
    lateinit var light: HouseLight
        private set
    val moonlit get() = light.moonlit
    private val k get() = light.day
    private val dark get() = 1 - light.day
    private var rehearsing = false
    private val many = FloatArray(4 * 480)
    private val skyPaint = Paint()
    private val haze = Paint()
    private var moonNow: Bitmap? = null
    private var moonIs = -1f
    private val spot = RectF()

    private fun isLook(l: HouseLook) = p.look == l

    fun set(c: Canvas, m: HouseMoment, s: Float) {
        pen.c = c; if (s >= 0) this.s = s
        if (!::light.isInitialized || light.m !== m) relight(m)
    }
    private fun relight(m: HouseMoment) {
        light = HouseLight(m, p)
        val sky = light.sky
        skyPaint.shader = android.graphics.LinearGradient(0f, 0f, 0f, g, intArrayOf(argb(sky[0]), argb(mix(sky[0], sky[1], 0.62f)), argb(sky[1]), argb(mix(sky[1], sky[2], 0.6f)), argb(sky[2])), floatArrayOf(0f, 0.3f, 0.55f, 0.78f, 1f), android.graphics.Shader.TileMode.CLAMP)
        haze.shader = android.graphics.LinearGradient(0f, g - 300, 0f, g, argb(sky[2], 0f), argb(sky[2], 0.35f), android.graphics.Shader.TileMode.CLAMP)
    }

    /** Paints every piece this look needs, so that none is painted while you watch. */
    fun rehearse(m: HouseMoment) {
        rehearsing = true
        set(Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)), m, 8f)
        roofTrim(); yard(); centerpiece(); drifting(w); if (isLook(HouseLook.CHRISTMAS)) santa()
        if (isLook(HouseLook.ST_PATRICK)) rainbow(); if (isLook(HouseLook.HALLOWEEN)) bats(); if (isLook(HouseLook.BIRTHDAY)) balloons()
        rehearsing = false
    }

    /** A picture painted the first time and only placed after that. [x], [y], [w], [h]: all the space it takes. */
    fun still(id: String, x: Float, y: Float, w: Float, h: Float, paint: Paint = light.pieces, fine: Float = 1f, draw: Pen.() -> Unit) {
        val a = p.pieces.all[id] ?: Painting(x, y, w, h, p.u * fine, draw).also { p.pieces.all[id] = it }
        if (!rehearsing) a.draw(pen.c, paint)
    }
    private val plain = Paint(Paint.FILTER_BITMAP_FLAG)
    private fun faded(a: Float, from: Paint = light.pieces): Paint { fading.colorFilter = from.colorFilter; fading.alpha = (a.coerceIn(0f, 1f) * 255).toInt(); return fading }
    private val fading = Paint(Paint.FILTER_BITMAP_FLAG)

    /** A color in the light of this moment. */
    private fun t(v: Int) = light.tone(v)
    /** The same for what flies by moonlight. */
    fun tonight(v: Int): Int {
        val n = mix(0x96a0d7, 0xffffff, k)
        fun part(s: Int) = (((v shr s) and 255) * ((n shr s) and 255) / 255 + 8).coerceAtMost(255) shl s
        return part(16) or part(8) or part(0)
    }
    private fun heart(x: Float, y: Float, r: Float, v: Int, a: Float = 1f, turn: Float = 0f) { if (a > 0.01f) pen.at(x, y, r / 10, turn) { still("heart-$v", -13f, -12f, 26f, 23f, faded(a, plain), 0.7f) { heart(v) } } }
    private fun Pen.heart(v: Int) { solid(Heart, v); c.save(); c.rotate(-34f, -5f, -5.5f); egg(-5f, -5.5f, 2.4f, 1.6f, Snow, 0.5f); c.restore() }
    private fun Pen.star(x: Float, y: Float, r: Float, v: Int) = solid(Path().apply { for (i in 0 until 10) { val q = i * FullTurn / 10 - FullTurn / 4; val n = if (i % 2 == 1) r * 0.42f else r; if (i == 0) moveTo(x + cos(q) * n, y + sin(q) * n) else lineTo(x + cos(q) * n, y + sin(q) * n) }; close() }, v)

    // ---- behind the house

    fun behind() {
        val c = pen.c
        c.drawRect(-w, -g, w * 2, g + 2, skyPaint)
        stars(); sunAndMoon()
        if (isLook(HouseLook.ST_PATRICK) && k > 0.1f) rainbow()
        clouds()
        when (p.look) {
            HouseLook.NEW_YEAR, HouseLook.JULY_4 -> fireworks()
            HouseLook.HALLOWEEN -> bats()
            HouseLook.CHRISTMAS -> if (dark > 0.5f) sleigh()
            else -> {}
        }
        hills()
        c.drawRect(-w, g - 300, w * 2, g, haze)
        c.save(); c.clipRect(-w, -g, w * 2, g)
        tree(p.garden.left, 13f, l.top - 56, light.leftTree, 0.4f, 6f)
        tree(p.garden.right, w - 12, l.top - (if (snow) 56 else 32), light.rightTree, 2.1f, if (snow) 3.4f else 5f)
        c.restore()
        if (isLook(HouseLook.BIRTHDAY)) balloons()
        if (snow || p.season == Season.FALL) smoke()
        c.drawRect(-w, g - 4, w * 2, g * 2, light.ground)
        if (!snow) blades()
    }

    /** Side by side for as wide as the screen is and one more on the left, for a camera on its way; every other one is turned around. */
    private fun hills() {
        val h = p.garden.hills; val c = pen.c
        for (i in -1..(w / GroundWide).toInt() + 1) {
            if (c.quickReject(i * GroundWide, g - HillsUp, (i + 1) * GroundWide, g, Canvas.EdgeType.BW)) continue
            val turned = i % 2 != 0
            c.save(); c.translate((if (turned) i + 1 else i) * GroundWide, g); if (turned) c.scale(-1f, 1f)
            h.draw(c, light.hills); c.restore()
        }
    }

    private fun stars() {
        val night = (1f - k * 2.2f).coerceIn(0f, 1f)
        if (night <= 0f) return
        // The faint ones hold still, all in one go; the brighter ones twinkle.
        var n = 0
        for (i in 0 until 90) { many[n++] = rnd(i) * w; many[n++] = 4 + rnd(i + 50) * g * 0.57f }
        pen.stroke.color = argb(0xdfe6ff, night * 0.4f); pen.stroke.strokeWidth = 1.1f; pen.c.drawPoints(many, 0, n, pen.stroke)
        for (i in 90 until 132) {
            val b = rnd(i + 200).pow(1.6f); val x = rnd(i) * w; val y = 4 + rnd(i + 50) * g * 0.57f; val a = night * (0.4f + 0.6f * b) * (0.75f + 0.25f * sin(s * (1 + rnd(i + 9) * 2) + i)) * (1 - y / g * 0.8f)
            pen.flat(x, y, 0.6f + b * 0.7f, if (i % 3 == 0) 0xffe9cf else if (i % 3 == 1) 0xcfdcff else Snow, a); if (b > 0.6f) pen.glow(x, y, 6f, 0xbcd0ff, a * 0.7f)
        }
    }

    /** They cross on the same arc, keeping to the sides, and slip behind the roof at the top of it. */
    private fun sunAndMoon() {
        val m = light.m
        val u = m.way * 2 - 1
        val x = w * (0.5f + 0.4f * sign(u) * abs(u).pow(0.55f))
        val y = between(g - 30, ridge + 22, sin(PI.toFloat() * m.way).coerceAtLeast(0f).pow(0.62f))
        if (m.sunUp) {
            val v = mix(0xff8f3e, 0xffe9a0, easeBetween(0f, 0.5f, m.height))
            pen.glow(x, y, 330f, v, 0.42f); pen.glow(x, y, 110f, lighter(v, 0.2f), 0.6f); pen.glow(x, y, 48f, 0xfff0c8, 0.55f)
            pen.flat(x, y, 20.5f, lighter(v, 0.6f), 0.5f); pen.flat(x, y, 19f, lighter(v, 0.85f))
            return
        }
        val spooky = isLook(HouseLook.HALLOWEEN)
        val r = 19 * if (spooky) 1.9f else 1.1f
        // Halloween gets a full one whatever the real one is doing.
        val phase = if (spooky) 0.5f else m.moon
        val a = easeBetween(0f, 0.25f, -m.height)
        pen.glow(x, y, r * 9, if (spooky) 0xff9a3c else 0x9db4ff, 0.34f * a); pen.glow(x, y, r * 3, if (spooky) 0xffb45e else 0xdfe7ff, 0.5f * a)
        if (moonNow == null || abs(moonIs - phase) > 0.004f) { moonIs = phase; moonNow = moonAt(phase, spooky) }
        plain.alpha = (a * 255).toInt(); spot.set(x - r, y - r, x + r, y + r); pen.c.drawBitmap(moonNow!!, null, spot, plain); plain.alpha = 255
    }
    /** The lit side: half the disc, plus or minus an ellipse. The rest shows faintly. */
    private fun moonAt(phase: Float, orange: Boolean): Bitmap {
        val n = SkyArt.moon.width; val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); val c = Canvas(b); val q = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (orange) q.colorFilter = android.graphics.LightingColorFilter(0xffc178, 0)
        q.alpha = 33; c.drawBitmap(SkyArt.moon, 0f, 0f, q); q.alpha = 255
        val r = n / 2f; val f = cos(FullTurn * phase) * r; val waxing = phase < 0.5f
        val lit = Path().apply { arcTo(RectF(0f, 0f, 2 * r, 2 * r), -90f, if (waxing) 179.9f else -179.9f, true); arcTo(RectF(r - abs(f), 0f, r + abs(f), 2 * r), 90f, if (waxing == (f > 0)) -179.9f else 179.9f, false); close() }
        c.clipPath(lit); c.drawBitmap(SkyArt.moon, 0f, 0f, q)
        return b
    }

    private fun rainbow() = still("rainbow", -70f, ridge - 60, w + 140, 340f, faded(k, plain), 0.35f) {
        stroke.strokeCap = Paint.Cap.BUTT; stroke.maskFilter = BlurMaskFilter(2f, BlurMaskFilter.Blur.NORMAL)
        intArrayOf(0xff4b55, 0xff9a3a, 0xffe14a, 0x4fd06a, 0x4a9bff, 0x9a5cff).forEachIndexed { i, v -> val r = w * 0.637f - i * 6.6f; stroke.color = argb(v, 0.42f); stroke.strokeWidth = 8f; c.drawArc(this@HouseScene.cx - r, ridge + 14 + i * 6.6f, this@HouseScene.cx + r, ridge + 14 + i * 6.6f + r * 2, 180f, 180f, false, stroke) }
    }

    /** Two sheets to each cloud, moving a little apart, so it slowly changes shape. They stay below the words at the top. */
    private fun clouds() {
        val m = light.m; val sky = light.sky
        val side = if (m.sunUp == m.morning) 0 else 1
        val lit = mix(mix(mix(sky[1], 0xaebcf0, 0.42f), Snow, k), 0xffc59a, light.warm * 0.85f)
        val body = mix(mix(mix(sky[1], 0x1c2450, 0.3f), mix(sky[1], 0xdbe6f5, 0.74f), k), mix(sky[1], 0x7a3f78, 0.45f), light.warm * 0.8f)
        val a = between(0.62f, 0.97f, k)
        fun sheet(i: Int, x: Float, y: Float, w: Float, a: Float) { val q = SkyArt.cloud(i % 5); val h = w * 120 / 230; pen.stamp(q.body, x, y, w, h, body, a); pen.stamp(q.lit[side], x, y, w, h, lit, a) }
        for (i in 0 until 5) {
            val z = 92 + rnd(i + 3) * 62; val x = (i * 131 + 36 + s * (2.2f + i * 0.7f)).mod(w + 200) - 100; val y = ridge + 12 + CloudAt[i]
            sheet(i + 2, x + sin(s * 0.07f + i) * 12 + 14, y - 7, z * 0.72f, a * 0.75f); sheet(i, x, y, z, a)
        }
    }

    /** Bends in the wind. The trunk stands still on the ground; the higher up, the more it gives. */
    private fun tree(t: TreeArt, x: Float, y: Float, lit: Paint, n: Float, far: Float) {
        val snowyFir = snow && t.leaves.isEmpty() && n > 1
        if (t.leaves.isEmpty()) { bent(t.wood, x, y, lit, n, far, if (snowyFir) 0.5f else 0f); return }
        bent(t.leaves[0], x, y, lit, n - 0.25f, far, 1.2f); bent(t.wood, x, y, lit, n, far, 0f)
        bent(t.leaves[1], x, y, lit, n - 0.12f, far, 1.4f); bent(t.leaves[2], x, y, lit, n - 0.4f, far * 1.08f, 1.7f)
    }
    private fun bent(a: Painting, x: Float, y: Float, lit: Paint, n: Float, far: Float, flutter: Float) {
        val wide = a.w / p.u; val tall = a.h / p.u; val base = g - y; val high = base + 130
        val wind = sin(s * 0.62f + n) + 0.38f * sin(s * 1.63f + n * 2.1f) + 0.5f * sin(s * 0.17f + n)
        var o = 0
        for (i in 0..Bends) {
            val v = a.y + tall * i / Bends; val up = ((base - v) / high).coerceIn(0f, 1f)
            val d = far * wind * up.pow(2.4f) + flutter * up * sin((y + v) * 0.075f - s * 1.7f + n)
            many[o++] = x + a.x + d; many[o++] = y + v; many[o++] = x + a.x + wide + d; many[o++] = y + v
        }
        pen.c.drawBitmapMesh(a.art, 1, Bends, many, 0, null, 0, lit)
    }

    private fun smoke() {
        val v = mix(mix(mix(light.sky[1], 0xc9d2f2, 0.6f), 0xf4f5f8, k), 0xffd9c4, light.warm * 0.5f); val shade = mix(v, light.sky[0], 0.4f)
        for (i in 23 downTo 0) {
            val q = s * 0.085f + i / 24f; val n = floor(q).toInt(); val e = q - n; val id = i * 7 + n * 3
            val x = l.chimney + 12 + e.pow(1.5f) * 46 + sin(e * 7 - s * 0.55f + rnd(id)) * 9 * e + (if (i % 2 == 1) 6 else -6) * (1 - e); val y = l.pots - 1 - e.pow(0.82f) * 104; val r = 4.5f + e.pow(0.8f) * 25
            pen.at(x, y, 1f, rnd(id) * 6 + e * 1.4f * (if (i % 2 == 1) 1 else -1)) { pen.stamp(SkyArt.wisp(id.mod(6)), 0f, 0f, r * 2, r * 2, mix(v, shade, 0.5f * rnd(id + 2)), 0.58f * (1 - e).pow(1.25f) * minOf(1f, e * 14)) }
        }
    }

    /** The grass nearest you, blowing. */
    private fun blades() {
        val pal = GrassColors.getValue(p.season)
        for (part in 0..1) {
            var n = 0
            for (i in part until 110 step 2) {
                val x = rnd(i) * w; val y = g + 10 + rnd(i + 80) * 130; val h = 5 + (y - g) * 0.055f + rnd(i + 5) * 4; val b = sin(s * 1.3f + x * 0.045f) * 1.8f + (rnd(i + 3) - 0.5f) * 4
                many[n++] = x; many[n++] = y; many[n++] = x + b * 0.3f; many[n++] = y - h * 0.55f; many[n++] = x + b * 0.3f; many[n++] = y - h * 0.55f; many[n++] = x + b; many[n++] = y - h
            }
            pen.lines(many, n, t(pal[1 - part]), 1.1f)
        }
    }

    private fun fireworks() {
        val a = 1f - (k * 1.6f).coerceIn(0f, 1f)
        if (a <= 0f) return
        val colors = if (isLook(HouseLook.JULY_4)) intArrayOf(0xff4545, 0xffffff, 0x4d8dff) else intArrayOf(0xffcf5a, 0xff6fb5, 0x6fdcff, 0xa98bff)
        for (i in 0 until 6) {
            val q = s / 3.4f + i / 6f + 3; val n = floor(q).toInt(); val e0 = q - n; val id = i * 31 + n * 7
            val x = if (rnd(id) < 0.5f) 22 + rnd(id + 1) * 85 else w - 108 + rnd(id + 1) * 85; val y = ridge + 6 + rnd(id + 2) * 110; val v = colors[id % colors.size]
            if (e0 < 0.22f) { val up = between(g - 142, y, 1 - (1 - e0 / 0.22f).pow(2)); for (j in 0 until 10) pen.flat(x + sin(j * 2 + s * 20) * 0.8f, up + j * 3.8f, 1.3f - j * 0.1f, 0xffdf9a, a * (1 - j / 10f)); continue }
            val e = (e0 - 0.22f) / 0.78f; val f = a * (1 - e).pow(1.1f); val r = 58 * (1 - (1 - e).pow(3.4f)); val fall = e * e * 30; val tail = 0.74f + 0.2f * e
            pen.glow(x, y, 130f, v, 0.55f * f * (1 - e)); if (e < 0.1f) pen.glow(x, y, 40f, Snow, 1 - e * 10)
            // A ball of sparks, half of them flickering
            for (part in 0..1) {
                var o = 0
                for (j in part until 58 step 2) { val z = j * 2.39996f; val dy = 1 - 2 * (j + 0.5f) / 58; val m = sqrt(1 - dy * dy); val far = r * (0.9f + rnd(j + id) * 0.2f); val dx = cos(z) * m; many[o++] = x + dx * far * tail; many[o++] = y + dy * far * tail + fall * 0.62f; many[o++] = x + dx * far; many[o++] = y + dy * far + fall }
                pen.lines(many, o, mix(v, Snow, 0.5f * (1 - e)), 1.5f * (1 - e * 0.6f), f * if (part == 0) 1f else 0.6f + 0.4f * sin(s * 30) * e, light = true)
            }
        }
    }

    private fun bats() {
        val v = mix(0x3d2f62, 0x1d1630, k)
        for (i in 0 until 7) {
            val x = (s * (0.05f + rnd(i) * 0.03f) + rnd(i + 7)).mod(1f) * (w + 80) - 40; val y = ridge + 6 + rnd(i + 3) * 160 + sin(s * 1.4f + i) * 14; val f = sin(s * 11 + i * 2)
            pen.at(x, y, 0.8f + rnd(i) * 0.8f, sin(s + i) * 0.15f) {
                // A wing beats as it's seen from the front: it gets lower, then tips the other way.
                for (e in floatArrayOf(-1f, 1f)) { pen.c.save(); pen.c.scale(e, 1f); pen.c.rotate(-8 - 26 * f); still("bat-wing", -1f, -12f, 23f, 18f, plain) { solid("M0-2C4-8 10-9 20-5 18-2 17 0 16 3Q13-1 11 4 8 0 6 5 3 2 0 4Z", v); seg(lighter(v, 0.25f), 0.5f, 0f, -1f, 9f, -5f, 16f, 1f, a = 0.6f) }; pen.c.restore() }
                still("bat", -4f, -8f, 8f, 15f, plain) { oval(0f, 1f, 2.5f, 4.5f, v); path("M-2.5-2-2.800-6.500-.8-4.300H.8L2.800-6.500 2.500-2Z", v); flat(-0.9f, -2f, 0.45f, 0xffd35e); flat(0.9f, -2f, 0.45f, 0xffd35e) }
            }
        }
    }

    /** Santa, every fifteen seconds, around behind the top of the roof, with gold dust left hanging in the air. */
    private fun sleigh() {
        val q = (s / 15f + 0.25f).mod(1f); val far = w + 380
        fun high(a: Float) = ridge + 60 - sin(max(0f, a) * PI.toFloat()) * 38
        for (i in 0 until 60) {
            val a = i / 60f; val at = q - 0.035f - a * 0.3f; val x = -190 + at * far + (rnd(i) - 0.5f) * 10
            if (x < -10 || x > w + 10) continue
            val y = high(at) + 12 + (rnd(i + 40) - 0.5f) * 14 * (0.4f + a) + a * a * 26; val b = (1 - a).pow(1.5f) * (0.45f + 0.55f * sin(s * 9 + i * 2.7f))
            if (b <= 0.03f) continue
            if (i % 3 == 0) pen.glow(x, y, 6f, 0xffc85a, b); pen.flat(x, y, 0.5f + rnd(i + 8) * 0.8f, 0xfff0c0, b)
        }
        val x = -190 + q * far
        if (x > -160 && x < w + 45) pen.at(x, high(q), 0.92f, -cos(q * PI.toFloat()) * 0.2f) { santa() }
    }

    // ---- on the house and the lawn

    fun inFront(lawn: Lawn?) {
        if (snow) sparkle()
        roofTrim(); yard()
        val room = lawn?.let { it.to - it.from } ?: 0f
        if (lawn != null && room > 44) pen.at((lawn.from + lawn.to) / 2, g + 120, (room / 100f).coerceIn(0.45f, 1.1f)) { centerpiece() }
        drifting(lawn?.to ?: w)
    }

    private fun sparkle() {
        for (i in 0 until 46) {
            val b = sin(s * (1 + rnd(i)) + i * 9).coerceAtLeast(0f).pow(8)
            if (b < 0.05f) continue
            val q = rnd(i + 2); val x = if (i < 34) rnd(i + 70) * w else cx + (if (i % 2 == 1) 1 else -1) * l.rw * q; val y = if (i < 34) g + 10 + rnd(i + 31) * 122 else ridge - 12 + l.rh * q
            pen.glow(x, y, 5f, 0xdfeaff, 0.9f * b); pen.flat(x, y, 0.7f, Snow, b)
        }
    }

    /** Lights and pennants along the roof. The light falls on the snow and the board beside each bulb, and stops above the rooms. */
    private fun roofTrim() {
        val bulbs = bulbsFor(p.look); val shine = between(1f, 0.55f, k); val hearts = isLook(HouseLook.VALENTINE)
        if (bulbs != null) for (e in intArrayOf(-1, 1)) for (i in 1..Bulbs) {
            val q = (i - 0.4f) / Bulbs; val x = cx + e * l.rw * q; val y = ridge + 17.5f + l.rh * q; val v = bulbs[i % bulbs.size]; val f = 0.72f + 0.28f * sin(s * 1.6f + i * FullTurn / bulbs.size + e)
            if (y < l.top - 32) pen.glow(x, y - 4, 24f, v, 0.55f * f * shine)
            pen.glow(x, y, 11f, v, 0.75f * f * shine)
            pen.at(x, y, 1f, sin(s * 1.2f + i) * 0.1f) {
                if (hearts) heart(0f, 0f, 4.6f, v) else still("bulb-$v", -4f, -5f, 8f, 12f, plain, 1.3f) { solid("M0 6C-3.4 3-3.4-2.5 0-2.5S3.4 3 0 6Z", lighter(v, 0.12f)); egg(-0.5f, 0.6f, 1f, 2f, Snow, 0.75f); rect(-1.3f, -4f, 2.6f, 2.2f, 0x1d3a26) }
            }
        }
        val flags = pennantsFor(p.look)
        if (flags != null) for (e in intArrayOf(-1, 1)) for (i in 0 until 12) {
            val q = (i + 0.5f) / 12; val v = flags[i % flags.size]
            pen.at(cx + e * l.rw * q, ridge + 10 + l.rh * q, 1f, e * l.slope + sin(s * 2 + i) * 0.1f) { still("pennant-$v", -8f, -1f, 16f, 18f) { solid("M-7.5 0H7.5L0 16Z", v, 0.22f, 0.3f); rect(-7f, 0f, 14f, 1.4f, darker(v, 0.5f), 0.35f) } }
        }
        if (isLook(HouseLook.HALLOWEEN)) {
            val x = l.right - 5; val y = l.top + 46 + sin(s * 0.8f) * 16
            pen.line(0xe8e6f5, 0.7f, x, l.top + 12, x, y, 0.7f)
            pen.at(x, y) { still("spider", -12f, -10f, 24f, 24f) { val v = 0x5a4a78; for (e in intArrayOf(-1, 1)) for (i in 0 until 4) { val d = Path(); d.moveTo(0f, 0f); d.quadTo(e * 7f, -7 + i * 2.5f, e * (8 + i * 0.5f), -1 + i * 3.4f); outline(d, v, 1f) }; oval(0f, 3f, 4.4f, 5.2f, v); dot(0f, -2f, 2.8f, v); flat(-1f, -2.5f, 0.6f, 0xff5b3a); flat(1f, -2.5f, 0.6f, 0xff5b3a) } }
        }
        // The lights on the tree inside.
        val f = l.tree
        if (isLook(HouseLook.CHRISTMAS) && f != null) {
            val (x, y0) = f; val y = y0 + 4
            for (i in 0 until 26) { val q = (i + 0.6f) / 27; val py = y - 82 + q * 72; val px = x + sin(i * 2.17f) * (2 + q * 22); val b = 0.55f + 0.45f * sin(s * 1.9f + i * 1.7f); val v = TreeLights[i % 4]; pen.glow(px, py, 8f, v, 0.75f * b); pen.flat(px, py, 1.15f, lighter(v, 0.55f), 0.6f + 0.4f * b) }
            pen.glow(x, y - 92, 20f, 0xffe08a, 0.8f)
            pen.at(x, y - 92) { still("tree-star", -8f, -8f, 16f, 16f, plain, 1.3f) { star(0f, 0f, 6.5f, 0xffd98a); star(0f, 0f, 3.2f, 0xfffbe8) } }
        }
    }

    /** Small things along the front of the house. */
    private fun yard() {
        val c = pen
        when (p.look) {
            HouseLook.SPRING -> for (i in 0 until 9) flower(22 + i * (w - 44) / 8, g + 28 + rnd(i) * 10, 9, SmallFlowers[i % 3], i)
            HouseLook.EASTER -> {
                for (i in 0 until 8) flower(58 + i * (w - 110) / 7, g + 24 + rnd(i) * 8, 9, EasterFlowers[i % 3], i)
                egg(34f, g + 32, 8f, 0xc5a3ff, 0.2f); egg(w - 39, g + 33, 8f, 0x8fe0a8, -0.2f); egg(w * 0.71f, g + 36, 7f, 0xff9ac4, 0.3f)
            }
            HouseLook.ST_PATRICK -> for (i in 0 until 11) clover(16 + i * (w - 32) / 10, g + 20 + rnd(i) * 18, 5 + rnd(i + 1) * 3)
            HouseLook.HALLOWEEN -> { pumpkin(33f, g + 25, 11f, true, 4); pumpkin(w - 35, g + 25, 11f, true, 5); ghost(w * 0.63f + sin(s * 0.4f) * 46, g + 28 + sin(s * 1.7f) * 4) }
            HouseLook.CHRISTMAS -> { cane(28f, g + 40, 1f); cane(w - 28, g + 40, -1f) }
            HouseLook.JULY_4 -> { sparkler(34f, g + 44); sparkler(w - 35, g + 44) }
            HouseLook.GAME_DAY -> for (i in 0 until 9) { val x = 20 + i * (w - 40) / 8; c.line(t(0x8fa7c9), 2f, x, g + 16, x, g + 24, 0.8f) }
            else -> {}
        }
    }

    /** The one big thing on the lawn. Drawn standing on 0, about 100 wide and 110 tall. */
    private fun centerpiece() {
        when (p.look) {
            HouseLook.WINTER -> snowman()
            HouseLook.SPRING -> for (i in 0 until 15) flower(-36 + i * 5 + rnd(i) * 4, -32 + rnd(i + 2) * 32, 26 + (rnd(i + 5) * 4).toInt() * 4, Tulips[i % 4], i)
            HouseLook.SUMMER -> sunflowersAndPool()
            HouseLook.FALL -> still("leaves", -62f, -92f, 124f, 100f) { leafPile() }
            HouseLook.NEW_YEAR -> newYear()
            HouseLook.VALENTINE -> mailbox()
            HouseLook.ST_PATRICK -> potOfGold()
            HouseLook.EASTER -> bunny()
            HouseLook.JULY_4 -> { flag(-38f, 0.9f, 0); flag(-10f, 1.25f, 1); flag(21f, 0.9f, 2) }
            HouseLook.HALLOWEEN -> { pumpkin(-21f, -21f, 23f, true, 1); pumpkin(24f, -15f, 17f, true, 2); pumpkin(2f, -49f, 14f, true, 3) }
            HouseLook.THANKSGIVING -> turkey()
            HouseLook.CHRISTMAS -> { still("gifts", -56f, -72f, 112f, 84f) { gift(-42f, -38f, 34f, 36f, 0xcf3040, 0xffdf9a, true); gift(6f, -54f, 23f, 27f, 0x3f78c9, 0xffd0de, true); gift(-3f, -28f, 40f, 27f, 0x2f8f55, 0xfbf7f0, true) }; if (dark > 0.4f) pen.glow(0f, -22f, 60f, 0xffb45a, 0.14f) }
            HouseLook.BIRTHDAY -> cake()
            HouseLook.GAME_DAY -> fieldGoal()
        }
    }

    private fun clear(x: Float, y: Float, words: Float): Float {
        fun far(a: Float, b: Float, c1: Float, d1: Float) = (maxOf(a - x, x - c1, b - y, y - d1) / 16).coerceIn(0f, 1f)
        return minOf(far(cx - 80, head + 20, cx + 80, head + 82), if (words < w - 1) far(words, g + 62, w - 80, g + 98) else 1f)
    }

    /** Snow, leaves, petals. Nothing drifts over the rooms, or over the words. */
    private fun drifting(words: Float) {
        val bottom = g + 170
        if (snow) for (i in 0 until 120) {
            val z = rnd(i).pow(1.7f); val near = z > 0.8f; val r = (0.7f + z * 2.1f) * (if (near) 2.1f else 1.35f)
            val x = (rnd(i + 5) * w + sin(s * (0.4f + rnd(i + 2) * 0.5f) + i) * (8 + z * 16) + s * (4 + z * 8)).mod(w + 12) - 6; val y = (rnd(i + 9) * bottom + s * (13 + 34 * z)).mod(bottom + 12) - 6
            if (l.covers(x, y, 0f)) continue
            pen.stamp(if (near) SkyArt.blurredFlake else SkyArt.flake, x, y, r * 2, r * 2, Snow, (if (near) 0.7f else 0.55f + z * 0.45f) * clear(x, y, words) * between(0.88f, 1f, k))
        }
        val confetti = isLook(HouseLook.BIRTHDAY) || isLook(HouseLook.NEW_YEAR)
        val hearts = isLook(HouseLook.VALENTINE)
        val leaves = p.season == Season.FALL
        val petals = isLook(HouseLook.SPRING) || isLook(HouseLook.EASTER)
        if (confetti || hearts || leaves || petals) for (i in 0 until if (confetti) 64 else if (hearts) 20 else 30) {
            val way = s * (16 + rnd(i) * 20) + rnd(i + 3) * 800; val beat = s * (0.8f + rnd(i) * 0.5f) + i * 2
            val y = if (hearts) g + 58 - way.mod(660f) else way.mod(bottom)
            val x = (rnd(i + 6) * w + sin(beat) * 26 + if (hearts) 0f else s * 7).mod(w)
            if (!rehearsing && l.covers(x, y, 4f)) continue
            val a = clear(x, y, words); val turn = cos(beat) * 0.9f + i
            // Turning over as it comes down
            val over = cos(s * (1.4f + rnd(i + 1)) + i * 3); val flip = (if (over < 0) -1 else 1) * (0.25f + 0.75f * abs(over))
            if (a <= 0f && !rehearsing) continue
            when {
                leaves -> pen.at(x, y, 0.8f + rnd(i + 8) * 0.44f, turn) { pen.c.scale(flip, 1f); val v = FallLeaves[i % 4]; still("leaf-$v", -10f, -11f, 20f, 22f, faded(a)) { leaf(0f, 0f, 5f, 0f, v) } }
                petals -> pen.at(x, y, 1f, turn) { pen.c.scale(1f, abs(flip)); val v = if (i % 3 != 0) 0xffc9dc else 0xfff0f5; still("petal-$v", -6f, -5f, 12f, 10f, faded(a)) { solid("M-4.5 0C-3-3.5 2-3.5 4.5-1 3.5 0 3.5 .5 4.5 1.5 2 3.5-3 3-4.5 0Z", v) } }
                hearts -> heart(x, y, 5 + rnd(i + 2) * 5, intArrayOf(0xff7aa8, 0xff3f66, 0xffb6cb)[i % 3], 0.92f * a * sin(PI.toFloat() * way.mod(660f) / 660f), sin(turn) * 0.3f)
                else -> pen.at(x, y, 1f, turn) { val v = Party[i % 5]; val h = 7 * abs(flip); pen.rect(-2f, -h / 2, 4f, h, if (flip > 0) lighter(v, 0.25f) else darker(v, 0.3f), a) }
            }
        }
        if (p.season == Season.SUMMER && dark > 0.5f) for (i in 0 until 22) {
            val x = rnd(i) * w + sin(s * 0.5f + i * 3) * 22; val y = g - 142 + rnd(i + 30) * 250 + cos(s * 0.6f + i) * 14; val b = sin(s * 1.5f + i * 2.1f).coerceAtLeast(0f)
            if (l.covers(x, y, 8f)) continue
            pen.glow(x, y, 16f, 0xd8ff5a, 0.8f * b * dark); pen.flat(x, y, 1.2f, 0xfbffd8, b)
        }
        if ((p.season == Season.SUMMER || petals) && k > 0.5f || rehearsing && !snow) for (i in 0 until 3) butterfly((s * 14 + i * 150).mod(w + 40) - 20, g + 34 + sin(s * 1.1f + i * 2) * 14, i)
    }

    // ---- the things themselves

    private fun butterfly(x: Float, y: Float, i: Int) = pen.at(x, y, 0.85f, 0.5f + sin(s * 1.1f + i) * 0.2f) {
        val v = Wings[i]; val f = 0.2f + 0.8f * abs(sin(s * 8 + i))
        for (e in floatArrayOf(-1f, 1f)) { pen.c.save(); pen.c.scale(e * f, 1f); still("wing-$i", -1f, -12f, 14f, 22f) { solid("M0-1C2-9 10-12 11-7 11.5-3 6 0 0 0Z", v); solid("M0 0C5 0 9 3 7 7 5 9.5 1 6 0 1Z", darker(v, 0.14f)); outline("M0-1C2-9 10-12 11-7 11.5-3 6 0 0 0M0 0C5 0 9 3 7 7", 0x2a1d22, 0.8f, 0.8f); flat(8.5f, -7.5f, 0.9f, Snow, 0.8f) }; pen.c.restore() }
        still("butterfly", -5f, -10f, 10f, 16f) { oval(0f, 0f, 0.9f, 4.6f, 0x2a1d22); outline("M0-4C-1-7-2-8-3-8.5M0-4C1-7 2-8 3-8.5", 0x2a1d22, 0.5f) }
    }

    private fun balloons() { for (i in 0 until 7) balloon((if (i % 2 == 1) w - 81 else 12f) + rnd(i) * 66, (-s * 20 - i * 97).mod(g - 140) + 90, i, 0.8f, 34f) }
    private fun balloon(x: Float, y: Float, i: Int, z: Float, string: Float) = pen.at(x + sin(s + i) * 4, y, z, sin(s * 0.9f + i) * 0.07f) {
        val v = Party[i % 5]
        still("balloon-$v-$string", -15f, -18f, 30f, 38 + string) { val d = Path(); d.moveTo(0f, 17f); d.quadTo(4f, 17 + string / 2, 0f, 17 + string); outline(d, Snow, 0.9f, 0.6f); poly(v, -3f, 19f, 3f, 19f, 0f, 15f); oval(0f, 0f, 13f, 16f, v); c.save(); c.rotate(23f, -4f, -6f); egg(-4f, -6f, 3f, 5f, Snow, 0.5f); c.restore() }
    }

    private fun flower(x: Float, y: Float, tall: Int, v: Int, i: Int) = pen.at(x, y, 1f, sin(s * 1.2f + i) * 0.06f) {
        val h = tall.toFloat()
        still("flower-$tall-$v", -12f, -h - 18, 22f, h + 24) {
            contact(0f, 0f, 8f, 2.4f, 0.4f); line(0x6fbf4e, 2.2f, 0f, 0f, 0f, -h); path("M0-2Q-9-6-8-${h * 0.55f}Q-1-10 0-2", 0x69b34c)
            solid("M-6-${h}Q-8-${h + 11}-5-${h + 14}L-2-${h + 9} 0-${h + 15} 2-${h + 9} 5-${h + 14}Q8-${h + 11} 6-${h}Q0-${h - 4}-6-${h}Z", v)
        }
    }
    private fun egg(x: Float, y: Float, r: Float, v: Int, turn: Float) = pen.at(x, y, r / 10, turn) {
        still("egg-$v", -11f, -13f, 22f, 26f) { contact(0f, 10f, 10f, 2.6f, 0.4f); oval(0f, 0f, 7.8f, 10f, v); seg(Snow, 1.5f, -6f, -1f, -3f, 2f, 0f, -1f, 3f, 2f, 6f, -1f, a = 0.85f); flat(-2f, -5f, 1f, Snow, 0.85f); flat(2f, 6f, 1f, Snow, 0.85f) }
    }
    private fun clover(x: Float, y: Float, r: Float) = pen.at(x, y, r / 10, 0.78f + sin(s + x) * 0.06f) {
        still("clover", -18f, -18f, 36f, 36f) { for (i in 0 until 4) at(0f, 0f, 1f, i * FullTurn / 4) { at(0f, -7.5f, 0.62f) { heart(0x3fae55) } } }
    }

    private fun Pen.pumpkinBody(v: Int = 0xee7d22) {
        contact(0f, 16f, 23f, 5.5f, 0.5f)
        for (e in floatArrayOf(-13f, 13f, -8f, 8f, -3.5f, 3.5f)) { fill.color = -0x1000000; fill.shader = sphere(e * 0.8f, -1f, 17f, mix(v, darker(v), abs(e) / 34), 1f, 0.36f, 0.5f); val a = 9.5f - abs(e) * 0.1f; val b = 16.8f - abs(e) * 0.22f; c.drawOval(e - a, -b, e + a, b, fill) }
        for (e in floatArrayOf(-11f, -5f, 0f, 5f, 11f)) { val d = Path(); d.moveTo(e * 0.45f, -15.5f); d.quadTo(e * 1.5f, 0f, e * 0.45f, 16f); outline(d, darker(v, 0.5f), 0.7f, 0.45f) }
        solid("M-2.5-14C-2-19-4-22-6-23.5L-1.5-25C1-22 2-18 3-14Z", 0x5f7d3a); outline("M2-16C7-22 11-17 9-15 7-13.5 6-17 11-18", 0x5f7d3a, 0.8f)
    }
    private fun pumpkin(x: Float, y: Float, r: Float, face: Boolean, i: Int) = pen.at(x, y, r / 20) {
        still("pumpkin", -24f, -27f, 48f, 50f) { pumpkinBody() }
        if (!face) return@at
        val f = 0.82f + 0.18f * sin(s * 9 + i) * sin(s * 5.3f + i * 3)
        val mouth = "M-11-3-7-10-3-3ZM3-3 7-10 11-3ZM-2 2 0-2 2 2ZM-13 4Q0 9 13 4 10 14 4 13L3 10-1 10-2 14Q-10 13-13 4Z"
        still("face-out", -15f, -12f, 31f, 28f) { at(0.9f, 0.9f) { path(mouth, 0x8a3410) }; path(mouth, 0x3a1408) }
        val b = (dark * 1.4f + 0.15f).coerceIn(0f, 1f) * f
        still("face-lit", -15f, -12f, 31f, 28f, faded(b, plain)) { path(shape(mouth), ramp(0f, 14f, 0f, -10f, floatArrayOf(0f, 1f), argb(0xfff3a8), argb(0xff9a2a))) }
        pen.glow(0f, 2f, 54f, 0xff8f26, 0.55f * dark * f); pen.glow(0f, 20f, 50f, 0xff8a26, 0.3f * dark)
    }

    private fun ghost(x: Float, y: Float) = pen.at(x, y, 1f, sin(s * 0.8f) * 0.08f) {
        pen.glow(0f, 0f, 40f, 0xbcd0ff, 0.4f * dark)
        fun hem(i: Int) = sin(s * 3.4f + i) * 1.8f
        // Only its hem moves: the sheet hangs from a painted top.
        still("ghost", -14f, -18f, 28f, 27f, plain) {
            path(shape("M-11.6 8C-12 3-11-2-11-4-10-13-5-16 0-16 6-16 10-13 11-4 11 1 12 4 11.600 8Z"), ramp(-9f, -14f, 9f, 14f, floatArrayOf(0f, 0.55f, 1f), argb(Snow, 0.95f), argb(0xdfe5fb, 0.93f), argb(0xb4bfe6, 0.9f)))
            for (e in floatArrayOf(-4f, 4f)) { oval(e, -5f, 1.8f, 2.9f, 0x1b1830); flat(e - 0.5f, -6f, 0.6f, Snow); egg(e * 1.75f, -1f, 1.8f, 1f, 0xffb3c8, 0.7f) }; oval(0f, 1f, 1.8f, 2.3f, 0x2b2444)
        }
        hemline.rewind(); hemline.moveTo(-11.6f, 8f); hemline.lineTo(11.6f, 8f); hemline.lineTo(11f, 13f)
        hemline.quadTo(9 + hem(0) * 0.3f, 10 + hem(0), 7f, 13 + hem(1)); hemline.quadTo(4f, 17 + hem(1), 2f, 12 + hem(2)); hemline.quadTo(-1f, 9 + hem(2), -3f, 13 + hem(3)); hemline.quadTo(-6f, 17 + hem(3), -7f, 12 + hem(4)); hemline.quadTo(-9f, 9 + hem(4), -11f, 13f); hemline.close()
        pen.path(hemline, 0xcdd5f2, 0.91f)
    }
    private val hemline = Path()

    private fun cane(x: Float, y: Float, e: Float) = pen.at(x, y) {
        pen.c.scale(e, 1f)
        still("cane", -13f, -38f, 36f, 46f) {
            contact(2f, 0f, 11f, 3.5f, 0.4f)
            val hook = shape("M0 1V-25A7 7 0 0 1 14-25V-21"); outline(hook, 0x8f97bd, 6.8f); outline(hook, Snow, 5.8f)
            stroke.strokeCap = Paint.Cap.BUTT; stroke.pathEffect = android.graphics.DashPathEffect(floatArrayOf(4.2f, 4.6f), 2f); outline(hook, 0xd9283a, 5.8f); stroke.pathEffect = null; stroke.strokeCap = Paint.Cap.ROUND
            at(-1.4f, 0f) { outline(hook, Snow, 1.1f, 0.55f) }
            at(0f, -14f, 0.42f) { val v = 0x2f8f55; for (q in floatArrayOf(-1f, 1f)) { c.save(); c.scale(q, 1f); solid("M0 0C4-11 16-12 15-3 14 4 5 3 0 0Z", v); path("M0 0L10 14 4 13Z", darker(v, 0.2f)); c.restore() }; dot(0f, 0f, 3.5f, v) }
            at(-7f, 2f) { blanket(14f, 3.6f, 28f, 0f) }
        }
    }

    private fun sparkler(x: Float, y: Float) {
        val n = floor(s * 14).toInt()
        pen.line(t(0xb0b6c2), 1.5f, x, y, x, y - 24); pen.glow(x, y - 26, 25f, 0xffd98a, 0.8f * between(1f, 0.5f, k)); pen.glow(x, y - 26, 10f, Snow, 0.8f)
        var o = 0
        for (i in 0 until 16) { val q = i * FullTurn / 16 + rnd(i + n) * 2; val r = 5 + rnd(i * 3 + n) * 12; many[o++] = x + cos(q) * 3; many[o++] = y - 26 + sin(q) * 3; many[o++] = x + cos(q) * r; many[o++] = y - 26 + sin(q) * r }
        pen.lines(many, o, 0xfff3c8, 1f, light = true)
    }

    private fun snowman() {
        val wave = sin(s * 3) * if (sin(s * 0.5f) > -0.2f) 1f else 0.15f; val twig = 0x6d4a35
        still("snowman", -36f, -120f, 78f, 132f) {
            contact(-2f, 1f, 42f, 10f, 0.3f); seg(twig, 2.4f, 12f, -56f, 24f, -64f, 34f, -65f); line(twig, 1.4f, 27f, -64.5f, 32f, -71f)
            for ((y, r) in listOf(-23f to 25f, -56f to 18.5f, -82f to 13.5f)) {
                contact(-4f, y + r * 0.75f, r * 0.95f, r * 0.3f, 0.25f, 0x31488f)
                val d = Path(); for (i in 0..40) { val q = i * FullTurn / 40; val e = r * (1 + 0.035f * sin(q * 5 + r) + 0.02f * sin(q * 11)); if (i == 0) d.moveTo(-4 + e, y) else d.lineTo(-4 + cos(q) * e, y + sin(q) * e) }
                path(d, sphere(-4f, y, r, 0xf6f9ff, 1f, 0.5f, 0.34f))
                for (i in 0 until 26) { val q = rnd(i + r.toInt()) * FullTurn; val e = rnd(i + 60) * r * 0.85f; flat(-4 + cos(q) * e, y + sin(q) * e, 0.7f, if (i % 2 == 1) 0x8fa6dc else Snow, 0.4f) }
            }
            for (x in floatArrayOf(-9f, 0.5f)) { dot(x, -85f, 1.9f, 0x20222e); flat(x - 0.6f, -85.7f, 0.6f, Snow, 0.9f) }
            for (i in 0 until 6) flat(-11 + i * 2.7f, -77.5f + sin(i / 5f * PI.toFloat()) * 2.7f, 0.8f, 0x20222e)
            solid("M-5.5-83C-2-84 6-81 11.5-78.500 5-78-3-78-5.5-79Z", 0xf58a2e); for (y in floatArrayOf(-60f, -52f, -32f, -23f)) { dot(-4f, y, 2f, 0x20222e); flat(-4.7f, y - 0.7f, 0.5f, Snow, 0.8f) }
            val h = 0x2a2e42; val r = 0xcf3040
            solid("M-18-73C-12-68 4-68 10-73L11.5-67.500C4-62-12-62-19.500-67.500Z", r)
            oval(-4f, -93.5f, 17f, 3.6f, h); solid("M-14.5-94L-13.5-114C-10-116 2-116 5.5-114L6.5-94C0-91-8-91-14.5-94Z", h); solid("M-14.3-98.5C-8-95.5 0-95.5 6.3-98.5L6.5-94C0-91-8-91-14.5-94Z", r); oval(-4f, -114f, 9.6f, 1.9f, lighter(h, 0.18f)); at(-13f, -114.5f) { blanket(18f, 4f, 3f, 0.8f) }
        }
        pen.at(-20f, -59f, 1f, wave * 0.12f) { still("snow-arm", -28f, -32f, 32f, 36f) { seg(twig, 2.4f, 0f, 0f, -12f, -11f, -20f, -21f); line(twig, 1.4f, -17f, -17f, -23f, -15f); line(twig, 1.4f, -18f, -19f, -15f, -26f) } }
        pen.at(6f, -69f, 1f, sin(s * 1.6f) * 0.06f) { still("scarf", -7f, -3f, 16f, 32f) { val r = 0xcf3040; solid("M-4 1H5C6 9 6 15 5 23H-4C-3 15-4 9-4 1Z", darker(r, 0.1f)); for (i in 0 until 4) line(0xfff0dc, 1.3f, -3f, 6 + i * 4.5f, 4.500f, 6 + i * 4.5f); for (i in 0 until 5) line(r, 0.8f, -3.3f + i * 1.8f, 23f, -3.5f + i * 1.8f, 26f) } }
    }

    private fun sunflowersAndPool() {
        fun sunflower(x: Float, y: Float, tall: Int, i: Int) = pen.at(x, y, 1f, sin(s * 0.9f + i) * 0.04f) {
            val h = tall.toFloat()
            still("sunflower-$tall", -19f, -h - 19, 38f, h + 25) {
                contact(0f, 0f, 9f, 2.6f, 0.4f); line(0x7cc653, 3f, 0f, 0f, 0f, -h); oval(-6f, -h * 0.4f, 7f, 4f, 0x69b34c, 1f, 0.5f); oval(7f, -h * 0.55f, 8f, 4f, 0x69b34c, 1f, -0.5f)
                for (ring in 0..1) for (j in 0 until 14) { val q = (j + ring * 0.5f) * FullTurn / 14; val d = 11.5f - ring * 2; oval(cos(q) * d, -h + sin(q) * d, 6.4f, 2.8f, if (ring == 0) 0xf0a81e else 0xffcb36, 1f, q) }
                dot(0f, -h, 7.4f, 0x6b4021); for (j in 0 until 40) { val q = j * 2.39996f; val d = sqrt(j / 40f) * 6.4f; flat(cos(q) * d, -h + sin(q) * d, 0.6f, if (j % 2 == 0) 0x9a6534 else 0x3f2413, 0.8f) }
            }
        }
        sunflower(-22f, -20f, 62, 0); sunflower(-4f, -28f, 78, 1); sunflower(-32f, -4f, 34, 2)
        still("pool", -14f, -36f, 76f, 46f) {
            contact(23f, 0f, 42f, 9f, 0.5f); solid("M-8-22Q-8 0 23 0 54 0 54-22Z", 0xff6f61); for (i in 0 until 5) flat(-1f + i * 12, -11 + (if (i == 0 || i == 4) -3f else 0f), 2f, 0xffd0a8, 0.8f)
            oval(23f, -22f, 31f, 9f, 0xff8f7f); oval(23f, -21.5f, 26f, 6.6f, 0x4ab8dd); egg(23f, -19.5f, 20f, 3.4f, 0x8fe0f4, 0.35f)
        }
        pen.egg(18 + sin(s) * 5, -23f, 10f, 1.4f, Snow, 0.35f)
        pen.at(30 + sin(s * 0.8f) * 6, -27 + sin(s * 2), 1f, sin(s * 1.5f) * 0.1f) { still("duck", -8f, -14f, 23f, 22f) { oval(0f, 0f, 7f, 5.6f, 0xffd02e); solid("M-3-1C-1-4 4-3 5 0 3 3-2 3-3-1Z", 0xf0b41e); dot(4f, -7f, 4.5f, 0xffd83d); poly(0xff8f3a, 7f, -8f, 13f, -6f, 7f, -4f); flat(5f, -8f, 0.9f, 0x221d17) } }
    }

    private fun Pen.leafPile() {
        contact(0f, 1f, 58f, 10f, 0.5f); val r = Dice(12); val v = intArrayOf(0xdd7628, 0xf0a93a, 0xb5471f, 0xd19a30, 0x8f3a1c)
        for (i in 0 until 230) { val q = i / 230f; val a = (r.roll() - 0.5f) * 2; val y = r.roll().pow(0.8f); leaf(a * 46 * (1 - y * 0.72f), -1 - y * 44, 5 + r.roll() * 2, r.roll() * FullTurn, mix(v[i % 5], 0x2a1420, (1 - q) * 0.45f), 0.7f + r.roll() * 0.3f) }
        val wood = 0xc49a63; line(darker(wood, 0.35f), 3.6f, 42f, -2f, 21f, -86f); line(wood, 2.2f, 41.5f, -2f, 20.5f, -86f)
        line(0xa9b2bd, 2f, 33f, -19f, 50f, -23f); for (i in 0 until 7) line(0xa9b2bd, 1.2f, 33.5f + i * 2.7f, -19 - i * 0.65f, 35 + i * 2.9f, -2 - i * 0.5f)
    }

    private fun newYear() {
        val date = light.m.now.toLocalDate(); val year = (if (date.monthValue == 12) date.year + 1 else date.year).toString()
        for (i in 0 until 5) pen.glow(-44f + i * 22, -76f, 34f, 0xffd98a, 0.32f * between(0.35f, 1f, dark))
        still("year-$year", -56f, -96f, 112f, 42f, plain) {
            fill.textSize = 38f; fill.textAlign = Paint.Align.CENTER; fill.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); fill.color = argb(0x1a2348, 0.45f); c.drawText(year, 0f, -61.5f, fill)
            fill.color = argb(0xb0761c); c.drawText(year, 0f, -62.8f, fill); fill.color = -0x1000000; fill.shader = ramp(0f, -92f, 0f, -62f, floatArrayOf(0f, 0.5f, 1f), argb(0xfff6d8), argb(0xffd985), argb(0xe9a83a)); c.drawText(year, 0f, -64f, fill)
        }
        still("glasses-shade", -40f, -10f, 80f, 20f) { contact(0f, 0f, 38f, 8f, 0.3f) }
        for (e in intArrayOf(-1, 1)) pen.at(e * 14f, 0f, 1f, e * (0.1f + 0.05f * sin(s * 2))) {
            still("glass", -11f, -48f, 22f, 52f) { oval(0f, 0f, 9f, 2.4f, 0xd5e4f5); line(0xc3d5ea, 1.8f, 0f, -1f, 0f, -18f); path("M-6-46H6L5-24Q0-15-5-24Z", 0xeaf3ff, 0.45f); solid("M-5.6-39H5.6L5-24Q0-15-5-24Z", 0xffd15a); line(Snow, 0.9f, -3.8f, -43f, -3.2f, -25f, 0.8f); outline("M-6-46H6", Snow, 0.8f, 0.8f) }
            for (i in 0 until 4) pen.flat(-2 + i * 1.4f, -22 - (s * 12 + i * 5).mod(17f), 0.8f, Snow)
        }
    }

    private fun mailbox() {
        still("mailbox", -34f, -86f, 74f, 94f) {
            contact(0f, 0f, 30f, 7f, 0.35f); box(-4f, -46f, 8f, 46f, 0x8c6248)
            solid("M-28-42V-62Q-28-76-14-76H18Q30-76 30-62V-42Z", 0xe2506b); solid("M-28-42V-62Q-28-76-14-76 0-76 0-62V-42Z", 0xc83c58); outline("M0-42V-62Q0-76-14-76H18", lighter(0xe2506b, 0.5f), 0.8f, 0.6f)
            box(20f, -84f, 3f, 22f, 0xfff2dc); box(20f, -84f, 12f, 8f, 0xfff2dc); at(15f, -54f, 0.7f) { heart(0xffd9e3) }; at(-20f, -76f) { blanket(42f, 5f, 4f, 1.4f) }
        }
        pen.at(-14f, -60f, 1f, -0.12f + sin(s * 2) * 0.04f) { still("letter", -12f, -9f, 24f, 18f) { box(-10f, -7f, 20f, 14f, 0xfff6ec, 1f); outline("M-10-7L0 1 10-7", 0xd9c3b0, 0.7f, 0.8f); at(0f, 0f, 0.4f) { heart(0xff4d6d) } } }
        for (i in 0 until 4) { val q = (s * 0.28f + i / 4f).mod(1f); heart(-18 + sin(q * 6 + i) * 10, -74 - q * 38, 4 + q * 3, 0xff6b8f, sin(q * PI.toFloat())) }
    }

    private fun potOfGold() {
        still("gold", -44f, -70f, 88f, 82f) {
            contact(0f, 0f, 44f, 10f, 0.5f)
            for (i in 0 until 26) { val x = (rnd(i) - 0.5f) * 52; val y = -46 - rnd(i + 4) * 14 * (1 - abs(rnd(i) - 0.5f)); oval(x, y, 6f, 4.4f, if (i % 2 == 1) 0xffd447 else 0xeab32a); outline(Path().apply { addOval(x - 4, y - 2.8f, x + 4, y + 2.8f, Path.Direction.CW) }, 0xb07a12, 0.6f, 0.6f) }
            solid("M-30-42H30Q38-4 20 0H-20Q-38-4-30-42Z", 0x353a4e); box(-35f, -47f, 70f, 8f, 0x474c62, 4f); line(Snow, 1f, -30f, -45.5f, 20f, -45.5f, 0.35f)
        }
        for (i in 0 until 4) { val b = sin((s * 0.7f + i / 4f).mod(1f) * PI.toFloat()); val x = -22f + i * 15; val y = -58f - (i % 2) * 8; pen.glow(x, y, 12 * b, 0xffe9a0, b); pen.line(Snow, 0.9f, x - 5 * b, y, x + 5 * b, y, b); pen.line(Snow, 0.9f, x, y - 5 * b, x, y + 5 * b, b) }
        clover(-46f, -14f, 9f); clover(44f, -4f, 7f)
    }

    private fun bunny() {
        val q = (s / 2.6f).mod(1f); val hop = abs(sin(q * FullTurn)) * 14; val white = 0xfbfaff; val pink = 0xffb0c8
        still("bunny-shade", -40f, -10f, 80f, 20f, faded(1 - hop / 40)) { contact(0f, 0f, 34f, 7f, 0.5f) }
        pen.at(0f, -28 - hop, 1.05f) {
            for (e in intArrayOf(-1, 1)) pen.at(e * 6f, -24f, 1f, e * (0.12f + hop * 0.012f)) { still("ear", -7f, -31f, 14f, 34f) { oval(0f, -14f, 4.8f, 15f, white); oval(0f, -13f, 2.4f, 11f, pink) } }
            still("bunny", -26f, -34f, 52f, 66f) {
                dot(17f, 14f, 6.4f, white); oval(0f, 6f, 17.5f, 20f, white); oval(0f, 9f, 10f, 13f, 0xffffff); for (e in floatArrayOf(-10f, 9f)) { oval(e, 23f, 9f, 4.5f, white); egg(e, 24f, 4f, 1.8f, pink, 0.6f) }
                for (e in floatArrayOf(-6f, 6f)) oval(e, 6f, 3.6f, 5.6f, white); contact(0f, -6f, 11f, 3f, 0.16f)
                dot(0f, -18f, 13f, white); for (e in floatArrayOf(-5f, 5f)) { oval(e, -20f, 2.1f, 2.7f, 0x2a2333); flat(e - 0.6f, -21f, 0.7f, Snow); egg(e * 1.65f, -14f, 2.8f, 1.9f, 0xffb8cc, 0.8f); for (j in -1..1) line(0xb9b2c8, 0.4f, e * 1.3f, -14f + j, e * 2.7f, -14.5f + j * 2.4f, 0.8f) }
                oval(0f, -14.8f, 2f, 1.5f, 0xff8fb0); outline("M0-13.4C-.5-11.500-2.5-11.5-3-12.5M0-13.4C.5-11.5 2.5-11.5 3-12.5", 0x8d7f96, 0.6f)
            }
        }
        egg(-38f, -10f, 11f, 0xff9ac4, -0.2f); egg(42f, -8f, 10f, 0x8fd6ff, 0.25f); egg(32f, -20f, 8f, 0xffe07a, -0.1f)
    }

    /** The cloth is strips of one painted flag, each a little up or down. */
    private fun flag(x: Float, z: Float, i: Int) = pen.at(x, 0f, z) {
        still("pole", -9f, -71f, 18f, 76f) { contact(0f, 0f, 8f, 2.4f, 0.45f); line(0xe8dcc4, 2.5f, 0f, 0f, 0f, -66f); dot(0f, -67f, 2.4f, 0xffd35e) }
        still("cloth", 0f, -65f, 31f, 23f, none) {
            for (j in 0 until 7) rect(0f, -64f + j * 3, 30f, 3f, if (j % 2 == 1) 0xfbfaf5 else 0xcf303c); rect(0f, -64f, 12f, 12f, 0x2a4a9c)
            for ((a, b) in FlagStars) star(a, b, 1.3f, Snow)
        }
        val cloth = p.pieces.all["cloth"] ?: return@at
        if (rehearsing) return@at
        for (j in 0..Folds) { val q = 31f * j / Folds; val y = -65 + sin(s * 4 - q * 0.22f + i) * (q / 14); many[j * 2] = q; many[j * 2 + 1] = y; many[(Folds + 1 + j) * 2] = q; many[(Folds + 1 + j) * 2 + 1] = y + 23 }
        pen.c.drawBitmapMesh(cloth.art, Folds, 1, many, 0, null, 0, light.cloth)
        // Light and shade run along the folds.
        for (j in 0 until 10) { val q = j * 3f; val a = cos(s * 4 - q * 0.22f + i) * minOf(1f, q / 10); pen.rect(q, -64 + sin(s * 4 - q * 0.22f + i) * (q / 14), 3f, 21f, if (a > 0) Snow else 0x0a1030, abs(a) * 0.16f) }
    }
    private val none = Paint().apply { alpha = 0 }

    private fun turkey() {
        still("turkey-shade", -40f, -10f, 88f, 20f) { contact(4f, 0f, 38f, 8f, 0.5f) }
        val bob = sin(s * 2.4f) * 2
        pen.at(4f, -23f, 0.98f) {
            for (i in -4..4) pen.at(0f, 0f, 1f, i * 0.34f + sin(s * 1.2f + i * 0.4f) * 0.03f) { val v = when (abs(i) % 3) { 0 -> 0xa9441f; 1 -> 0xe07b2c; else -> 0xf0b03a }; still("feather-$v", -10f, -50f, 20f, 46f) { oval(0f, -27f, 8f, 21f, v); oval(0f, -40f, 5f, 6f, 0xfff0cd); oval(0f, -38f, 3f, 4f, darker(v, 0.25f)); line(darker(v, 0.35f), 0.7f, 0f, -44f, 0f, -10f, 0.7f); for (j in 0 until 6) for (e in intArrayOf(-1, 1)) line(darker(v, 0.3f), 0.5f, 0f, -14f - j * 4, e * 5.5f, -18f - j * 4, 0.45f) } }
            still("turkey", -21f, -20f, 42f, 46f) { for (e in intArrayOf(-1, 1)) { seg(0xf0a03a, 2f, e * 6f, 16f, e * 6f, 22f, e * 11f, 22f); line(0xf0a03a, 1.6f, e * 6f, 22f, e * 6f, 24f) }; dot(0f, 0f, 18f, 0x7a4a2c); oval(0f, 4f, 11f, 12f, 0x9a6640); for (j in 0 until 12) outline(Path().apply { val x = -7f + (j % 4) * 4.6f; val y = -2f + (j / 4) * 5; moveTo(x - 2, y); quadTo(x, y + 3, x + 2, y) }, 0x5d361f, 0.7f, 0.6f); for (e in floatArrayOf(-1f, 1f)) { c.save(); c.scale(e, 1f); solid("M12-8C20-4 20 8 13 13 10 8 10-2 12-8Z", 0x68401f); c.restore() } }
            pen.at(0f, bob, 1f, bob * 0.02f) { still("turkey-head", -10f, -30f, 20f, 24f) { oval(0f, -19f, 7.5f, 9f, 0x8f5a35); for (e in intArrayOf(-3, 3)) { dot(e.toFloat(), -21f, 2.2f, 0xffffff); flat(e + 0.3f, -21f, 1.1f, 0x1b1620); flat(e - 0.1f, -21.5f, 0.4f, Snow) }; poly(0xffb52e, -3f, -18f, 3f, -18f, 0f, -13f); oval(3f, -12f, 1.9f, 4f, 0xe5484d) } }
        }
        pumpkin(40f, -9f, 10f, false, 0); pumpkin(-34f, -9f, 9f, false, 0)
    }

    private fun cake() {
        balloon(-35f, -68f, 0, 1f, 40f); balloon(37f, -74f, 2, 1f, 46f)
        still("cake", -46f, -74f, 92f, 84f) {
            contact(0f, 0f, 48f, 9f, 0.5f); oval(0f, -1f, 40f, 4f, 0xe9edf6); box(-32f, -32f, 64f, 31f, 0xf5b8cb, 5f); box(-22f, -56f, 44f, 27f, 0xfff1dd, 5f)
            for (i in 0 until 8) oval(-28f + i * 8, -31f, 4.6f, 6f, 0xffffff); for (i in 0 until 6) oval(-19 + i * 7.7f, -55f, 4.4f, 5f, 0xff7fa5)
            for (i in 0 until 34) at(-28 + rnd(i) * 56, -22 + rnd(i + 40) * 18, 1f, rnd(i + 7) * 6) { line(Party[i % 5], 1.1f, -1.2f, 0f, 1.2f, 0f) }
            for (i in 0 until 4) { val x = -15f + i * 10; box(x - 1.5f, -72f, 3f, 15f, Party[(i + 2) % 5]); for (j in 0 until 3) line(Snow, 0.9f, x - 1.2f, -60f - j * 4, x + 1.2f, -62f - j * 4, 0.8f) }
        }
        for (i in 0 until 4) { val x = -15f + i * 10; pen.glow(x, -78f, 20f, 0xffbe4d, 0.7f * between(1f, 0.4f, k)); pen.at(x, -72f, 1f, sin(s * 11 + i * 2) * 0.12f) { still("flame", -4f, -12f, 8f, 14f, plain, 1.4f) { solid("M-2.5-1Q-3-6 0-11 3-6 2.5-1 0 2-2.500-1Z", 0xffb02e, 0.4f, 0f); path("M-1.200-1Q-1.500-4 0-7 1.500-4 1.200-1 0 .5-1.200-1Z", 0xfff6cf) } } }
    }

    private fun fieldGoal() {
        still("goal", -34f, -100f, 68f, 110f) { val v = 0xffc72e; contact(0f, 1f, 26f, 6f, 0.4f); for ((a, b) in listOf(darker(v, 0.4f) to 0f, lighter(v, 0.25f) to -1f)) { val z = if (b == 0f) 1f else 0.4f; line(a, 5.4f * z, b, 0f, b, -32f); line(a, 5.4f * z, -26f, -32 + b, 26f, -32 + b); line(a, 4.4f * z, -26 + b, -32f, -26 + b, -94f); line(a, 4.4f * z, 26 + b, -32f, 26 + b, -94f) } }
        val q0 = (s / 3.2f).mod(1f)
        if (q0 < 0.75f) {
            val q = q0 / 0.75f
            pen.at(between(188f, -4f, q), between(-80f, -70f, q) - sin(q * PI.toFloat()) * 34, between(1f, 0.55f, q), -s * 9) {
                still("ball", -22f, -15f, 44f, 30f) { solid("M-20 0Q-9-13 0-13 9-13 20 0 9 13 0 13-9 13-20 0Z", 0x9a5230); line(Snow, 1.6f, -7f, -3f, 7f, -3f); for (i in -2..2) line(Snow, 1.3f, i * 3f, -5.5f, i * 3f, -0.5f); for (e in intArrayOf(-1, 1)) seg(Snow, 1.5f, e * 13f, -7f, e * 14.5f, 0f, e * 13f, 7f, a = 0.85f) }
            }
        } else { val e = (q0 - 0.75f) * 4; for (i in 0 until 14) { val q = i * FullTurn / 14; pen.flat(cos(q) * 40 * e, -68 + sin(q) * 30 * e, 2.2f, Party[i % 3], 1 - e) } }
    }

    private companion object {
        const val Bends = 36
        const val Folds = 10
        val CloudAt = floatArrayOf(6f, 74f, 20f, 128f, 52f)
        val TreeLights = intArrayOf(0xff5a4a, 0xffc94d, 0x5fb4ff, 0x6be08a)
        val SmallFlowers = intArrayOf(0xffc93d, 0xff8fb5, 0xffffff); val EasterFlowers = intArrayOf(0xffc93d, 0xff8fb5, 0xc77bff); val Tulips = intArrayOf(0xff5d7a, 0xffc93d, 0xc77bff, 0xff9a4d)
        val Wings = intArrayOf(0xff9d2e, 0x6cc4ff, 0xff86b8)
        val FlagStars = listOf(3f to -61f, 8f to -61f, 5.5f to -58f, 3f to -55f, 8f to -55f)
    }
}
