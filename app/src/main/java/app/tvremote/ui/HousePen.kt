package app.tvremote.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/*
 * What the house is painted with. Everything detailed is painted once, in plain daylight, into a
 * picture; from then on a frame only places those pictures, in the light of the hour. So shaded
 * shapes (those that need a gradient) are for painting, and [flat], [seg], [glow] for every frame.
 */

internal const val FullTurn = (Math.PI * 2).toFloat()
internal const val Snow = 0xffffff

internal fun between(a: Float, b: Float, t: Float) = a + (b - a) * t
/** Between two colors, a little faster and to more places than [mix] needs. */
internal fun lighter(v: Int, by: Float = 0.3f) = mix(v, Snow, by)
internal fun darker(v: Int, by: Float = 0.4f) = mix(v, 0x141a44, by)
internal fun argb(v: Int, a: Float = 1f) = ((a.coerceIn(0f, 1f) * 255 + 0.5f).toInt() shl 24) or (v and 0xffffff)

/** A steady "random" number from 0 to 1 for each [n]. */
internal fun rnd(n: Int): Float = Steady[n and 2047]
private val Steady = FloatArray(2048) { n -> val x = kotlin.math.sin(n * 127.1 + 11.7) * 43758.5453; (x - floor(x)).toFloat() }

/** The same numbers in the same order every time, so a tree is the same tree on every phone. */
internal class Dice(private var a: Int) {
    fun roll(): Float {
        a += 0x6D2B79F5
        var t = (a xor (a ushr 15)) * (1 or a)
        t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
        return ((t xor (t ushr 14)).toLong() and 0xffffffffL) / 4294967296f
    }
}

private val Grid = Dice(7).let { d -> FloatArray(65536) { d.roll() } }
internal fun noise(x: Float, y: Float): Float {
    val a = floor(x).toInt(); val b = floor(y).toInt()
    var u = x - a; var v = y - b
    u = u * u * (3 - 2 * u); v = v * v * (3 - 2 * v)
    val top = between(Grid[((b and 255) shl 8) or (a and 255)], Grid[((b and 255) shl 8) or ((a + 1) and 255)], u)
    val low = between(Grid[(((b + 1) and 255) shl 8) or (a and 255)], Grid[(((b + 1) and 255) shl 8) or ((a + 1) and 255)], u)
    return between(top, low, v)
}
/** Noise with finer noise on it, as in clouds. */
internal fun cloudy(x0: Float, y0: Float, fine: Int): Float {
    var x = x0; var y = y0; var sum = 0f; var a = 0.5f; var all = 0f
    repeat(fine) { sum += a * noise(x, y); all += a; a *= 0.5f; x = x * 2.03f + 17.3f; y = y * 2.03f + 9.1f }
    return sum / all
}

private val shapes = java.util.concurrent.ConcurrentHashMap<String, Path>()
internal fun shape(d: String): Path = shapes.getOrPut(d) { PathParser().parsePathString(d).toPath().asAndroidPath().also { it.computeBounds(RectF(), true) } }

/** A soft round light, white; [Pen.glow] gives it its color. Only its softness is kept, so one does for every color. */
private val Halo: Bitmap by lazy { softDot(96) { t -> Math.pow((1 - t).toDouble(), 2.6).toFloat() } }

/** A round picture that is only see-through or not: [f] from its middle (0) to its edge (1). */
internal fun softDot(n: Int, f: (Float) -> Float): Bitmap = mask(n, n) { x, y -> val r = kotlin.math.hypot(x + 0.5f - n / 2f, y + 0.5f - n / 2f) / (n / 2f); if (r >= 1f) 0f else f(r) }

/** A picture without colors, a quarter of the memory; it's drawn in the paint's color. */
internal inline fun mask(w: Int, h: Int, f: (Int, Int) -> Float): Bitmap {
    val px = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) px[y * w + x] = (f(x, y).coerceIn(0f, 1f) * 255).toInt() shl 24
    return Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8).apply { setPixels(px, 0, w, 0, 0, w, h) }
}

/** Draws in dp on [c], which is scaled to match. Shaded shapes get their light from the top left. */
internal class Pen(var c: Canvas) {
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val soft = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val add = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val box = RectF()
    private val tmp = Path()

    private fun plain(v: Int, a: Float): Paint { fill.shader = null; fill.color = argb(v, a); return fill }
    private fun shaded(s: Shader): Paint { fill.color = -0x1000000; fill.shader = s; return fill }
    private fun pencil(v: Int, w: Float, a: Float): Paint { stroke.color = argb(v, a); stroke.strokeWidth = w; return stroke }

    fun ramp(x0: Float, y0: Float, x1: Float, y1: Float, at: FloatArray, vararg colors: Int): Shader = LinearGradient(x0, y0, x1, y1, colors, at, Shader.TileMode.CLAMP)
    private fun volume(x0: Float, y0: Float, x1: Float, y1: Float, v: Int, up: Float, down: Float, a: Float = 1f) =
        ramp(x0, y0, x1, y1, Thirds, argb(lighter(v, up), a), argb(v, a), argb(darker(v, down), a))
    fun sphere(x: Float, y: Float, r: Float, v: Int, a: Float = 1f, up: Float = 0.32f, down: Float = 0.42f): Shader =
        RadialGradient(x - r * 0.22f, y - r * 0.25f, r * 1.2f, intArrayOf(argb(lighter(v, up), a), argb(v, a), argb(darker(v, down), a)), Balls, Shader.TileMode.CLAMP)

    // ---- for painting

    fun dot(x: Float, y: Float, r: Float, v: Int, a: Float = 1f) { if (r > 0f) c.drawCircle(x, y, r, if (r < 2.2f) plain(v, a) else shaded(sphere(x, y, r, v, a))) }
    fun oval(x: Float, y: Float, a: Float, b: Float, v: Int, alpha: Float = 1f, turn: Float = 0f) {
        if (a <= 0f || b <= 0f) return
        val p = if (min(a, b) < 2.4f || alpha < 0.85f) plain(v, alpha) else shaded(volume(x - a * 0.5f, y - b, x + a * 0.5f, y + b, v, 0.3f, 0.4f, alpha))
        box.set(x - a, y - b, x + a, y + b)
        if (turn == 0f) c.drawOval(box, p) else { c.save(); c.rotate(turn * 360 / FullTurn, x, y); c.drawOval(box, p); c.restore() }
    }
    fun box(x: Float, y: Float, w: Float, h: Float, v: Int, r: Float = 0f, a: Float = 1f) {
        if (w <= 0f || h <= 0f) return
        block(x, y, w, h, r, if (min(w, h) < 4f) plain(v, a) else shaded(volume(x, y, x + w * 0.7f, y + h, v, 0.22f, 0.36f, a)))
    }
    private fun block(x: Float, y: Float, w: Float, h: Float, r: Float, p: Paint) { if (r > 0f) c.drawRoundRect(x, y, x + w, y + h, r, r, p) else c.drawRect(x, y, x + w, y + h, p) }
    fun poly(v: Int, vararg p: Float) {
        var l = Float.MAX_VALUE; var t = l; var r = -l; var b = -l
        for (i in p.indices step 2) { l = min(l, p[i]); r = max(r, p[i]); t = min(t, p[i + 1]); b = max(b, p[i + 1]) }
        c.drawPath(points(p, true), if (min(r - l, b - t) < 5f) plain(v, 1f) else shaded(volume(l, t, l + (r - l) * 0.8f, b, v, 0.22f, 0.36f)))
    }
    /** A drawn shape, shaded over its own size. */
    fun solid(p: Path, v: Int, up: Float = 0.3f, down: Float = 0.4f) { p.computeBounds(box, true); c.drawPath(p, shaded(volume(box.left, box.top, box.left + box.width() * 0.7f, box.bottom, v, up, down))) }
    fun solid(d: String, v: Int, up: Float = 0.3f, down: Float = 0.4f) = solid(shape(d), v, up, down)
    fun rect(x: Float, y: Float, w: Float, h: Float, s: Shader) = c.drawRect(x, y, x + w, y + h, shaded(s))
    fun round(x: Float, y: Float, w: Float, h: Float, r: Float, s: Shader) = c.drawRoundRect(x, y, x + w, y + h, r, r, shaded(s))
    fun path(p: Path, s: Shader) = c.drawPath(p, shaded(s))
    /** Soft darkness where something touches the ground. */
    fun contact(x: Float, y: Float, rx: Float, ry: Float, a: Float = 0.4f, v: Int = 0x070d26) {
        c.save(); c.translate(x, y); c.scale(1f, ry / rx)
        c.drawRect(-rx, -rx, rx, rx, shaded(RadialGradient(0f, 0f, rx, intArrayOf(argb(v, a), argb(v, a * 0.55f), argb(v, 0f)), Fades, Shader.TileMode.CLAMP)))
        c.restore()
    }

    // ---- for painting and for every frame

    fun flat(x: Float, y: Float, r: Float, v: Int, a: Float = 1f) { if (r > 0f && a > 0.004f) c.drawCircle(x, y, r, plain(v, a)) }
    fun egg(x: Float, y: Float, a: Float, b: Float, v: Int, alpha: Float = 1f) { if (alpha > 0.004f) c.drawOval(x - a, y - b, x + a, y + b, plain(v, alpha)) }
    fun rect(x: Float, y: Float, w: Float, h: Float, v: Int, a: Float = 1f) = c.drawRect(x, y, x + w, y + h, plain(v, a))
    fun path(p: Path, v: Int, a: Float = 1f) = c.drawPath(p, plain(v, a))
    fun path(d: String, v: Int, a: Float = 1f) = path(shape(d), v, a)
    fun outline(p: Path, v: Int, w: Float, a: Float = 1f) = c.drawPath(p, pencil(v, w, a))
    fun outline(d: String, v: Int, w: Float, a: Float = 1f) = outline(shape(d), v, w, a)
    fun line(v: Int, w: Float, x0: Float, y0: Float, x1: Float, y1: Float, a: Float = 1f) = c.drawLine(x0, y0, x1, y1, pencil(v, w, a))
    fun seg(v: Int, w: Float, vararg p: Float, a: Float = 1f) = c.drawPath(points(p, false), pencil(v, w, a))
    /** Many separate lines at once: four numbers each. */
    fun lines(p: FloatArray, n: Int, v: Int, w: Float, a: Float = 1f, light: Boolean = false) {
        val q = pencil(v, w, a)
        if (light) q.xfermode = add.xfermode
        c.drawLines(p, 0, n, q)
        q.xfermode = null
    }
    private fun points(p: FloatArray, close: Boolean): Path { tmp.rewind(); tmp.moveTo(p[0], p[1]); for (i in 2 until p.size step 2) tmp.lineTo(p[i], p[i + 1]); if (close) tmp.close(); return tmp }
    /** Light added to what's there. */
    fun glow(x: Float, y: Float, r: Float, v: Int, a: Float) { if (a < 0.01f) return; add.color = argb(v, a); box.set(x - r, y - r, x + r, y + r); c.drawBitmap(Halo, null, box, add) }
    /** A [mask] in one color, [w] by [h] around a point. */
    fun stamp(b: Bitmap, x: Float, y: Float, w: Float, h: Float, v: Int, a: Float) { if (a < 0.01f) return; soft.color = argb(v, a); box.set(x - w / 2, y - h / 2, x + w / 2, y + h / 2); c.drawBitmap(b, null, box, soft) }

    inline fun at(x: Float, y: Float, scale: Float = 1f, turn: Float = 0f, draw: () -> Unit) {
        c.save(); c.translate(x, y); if (turn != 0f) c.rotate(turn * 360 / FullTurn); if (scale != 1f) c.scale(scale, scale); draw(); c.restore()
    }
    inline fun clipped(p: Path, draw: () -> Unit) { c.save(); c.clipPath(p); draw(); c.restore() }

    private companion object {
        val Thirds = floatArrayOf(0f, 0.47f, 1f); val Balls = floatArrayOf(0.04f, 0.5f, 1f); val Fades = floatArrayOf(0f, 0.55f, 1f)
    }
}

/** A picture painted once, [x] and [y] its corner in dp and [u] its pixels per dp. */
internal class Painting(val x: Float, val y: Float, w: Float, h: Float, val u: Float, draw: Pen.() -> Unit) {
    val w = kotlin.math.ceil(w * u).toInt().coerceAtLeast(1)
    val h = kotlin.math.ceil(h * u).toInt().coerceAtLeast(1)
    val art: Bitmap = Bitmap.createBitmap(this.w, this.h, Bitmap.Config.ARGB_8888).let { b ->
        val c = Canvas(b); c.scale(u, u); c.translate(-x, -y)
        Pen(c).draw()
        // Handed to the graphics chip right here, away from the screen's thread, and gone from the app's own memory.
        (if (OnPhone) b.copy(Bitmap.Config.HARDWARE, false)?.also { b.recycle() } else null) ?: b
    }
    private val place = RectF(x, y, x + this.w / u, y + this.h / u)
    fun draw(c: Canvas, p: Paint) = c.drawBitmap(art, null, place, p)
}

/** False in the picture tests, which draw without a graphics chip. */
internal val OnPhone = android.os.Build.FINGERPRINT != "robolectric" && android.os.Build.HARDWARE != "robolectric"
