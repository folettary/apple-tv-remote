package app.tvremote.ui

import app.tvremote.core.search.Holiday
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * What each holiday's posters hang from on Discover (HolidayShelf.kt), and the little things that
 * stand for it on its button and under its word in the filter line. All in dp, on a [Pen].
 *
 * A row's own space: the first poster's middle is at [FirstPoster] and the next ones are [PosterStep]
 * apart, so everything can sit on a poster or in the gap between two. What stands still is drawn
 * once ([Hanging.stillBack], [Hanging.stillFront]); what moves is drawn from the time in seconds,
 * nothing remembered between frames.
 */

internal const val PosterStep = 104f
internal const val PosterWide = 92f
internal const val FirstPoster = 66f
/** The gap before the first poster; the others follow a [PosterStep] apart. */
private const val FirstGap = 14f

private const val HEART = "M0 9C-14 -1 -9 -11 -4.5 -10C-1.5 -9.5 0 -7 0 -6C0 -7 1.5 -9.5 4.5 -10C9 -11 14 -1 0 9Z"
private const val LEAF = "M0 11V5C-3 7 -7 6 -9 4C-7 3 -7 2 -8 0C-10 -1 -11 -3 -11 -4C-8 -4 -7 -5 -6 -6C-4 -5 -3 -5 -3 -6C-4 -9 -2 -11 0 -13C2 -11 4 -9 3 -6C3 -5 4 -5 6 -6C7 -5 8 -4 11 -4C11 -3 10 -1 8 0C7 2 7 3 9 4C7 6 3 7 0 5Z"
private const val STAR = "M0 -10L2.6 -3.4L9.6 -3.1L4.1 1.3L6 8.1L0 4.2L-6 8.1L-4.1 1.3L-9.6 -3.1L-2.6 -3.4Z"
private const val BAT = "M0 -3L2 -6L3 -3C6 -6 11 -7 16 -6C13 -4 13 -1 13 2C10 0 8 1 7 4C5 2 2 3 0 6C-2 3 -5 2 -7 4C-8 1 -10 0 -13 2C-13 -1 -13 -4 -16 -6C-11 -7 -6 -6 -3 -3L-2 -6Z"

private val Autumn = intArrayOf(0xe07b2c, 0xf0b03a, 0xc9432a, 0xa9441f, 0xd99a2b)
private val Pastel = intArrayOf(0xffb3d1, 0xffe98a, 0xa9dcff, 0xcdb4ff, 0xb7efc0)
private val BulbColors = intArrayOf(0xff5b5b, 0x5fd38a, 0xffd35e, 0x6cb8ff)

private fun turn(degrees: Float) = degrees / 360f * FullTurn
/** Back and forth between -1 and 1, [half] seconds each way; [late] seconds ahead. */
private fun swing(t: Float, half: Float, late: Float) = -cos((t + late) / half * PI).toFloat()
/** How far along a [long]-second loop it is, 0 to 1. */
private fun loop(t: Float, long: Float, late: Float): Float = ((t + late) / long).let { it - floor(it) }
/** In over the first [a] of a loop, out over the last [b]. */
private fun inOut(p: Float, a: Float, b: Float) = minOf(p / a, (1 - p) / b, 1f).coerceAtLeast(0f)

private fun Pen.heart(v: Int, a: Float = 1f) { path(HEART, v, a); outline("M-6 -4Q-6 -7 -4 -7.5", Snow, 1.5f, 0.55f * a) }
private fun Pen.leaf(v: Int, a: Float = 1f) { path(LEAF, v, a); outline("M0 12V-8M0 1L-6 -3M0 1L6 -3", 0, 1f, 0.27f * a) }
private fun Pen.easterEgg(v: Int, on: Int, i: Int) {
    path("M0 -12C6 -12 9 -2 9 3C9 9 5 12 0 12C-5 12 -9 9 -9 3C-9 -2 -6 -12 0 -12Z", v)
    if (i % 2 == 1) { outline("M-8.5 0L-5.5 -3L-2.5 0L0.5 -3L3.5 0L6 -3L8.5 0", on, 2.2f); outline("M-8 6H8", on, 2.2f) }
    else { flat(-3f, -4f, 1.7f, on); flat(3.5f, -1f, 1.7f, on); flat(-4f, 3.5f, 1.7f, on); flat(1.5f, 6.5f, 1.7f, on) }
    outline("M-5 -3Q-4 -8 -1.5 -9.5", Snow, 1.6f, 0.7f)
}
private fun Pen.pumpkin() {
    path("M-1 -8Q-1 -12 3 -13L4 -11Q1 -10 2 -8Z", 0x5d8a3e)
    egg(-6f, 0f, 6f, 8f, 0xcf5d17); egg(6f, 0f, 6f, 8f, 0xcf5d17); egg(0f, 0f, 6.5f, 8.8f, 0xf08a2c)
}
private fun Pen.bulb(v: Int, a: Float = 1f) {
    flat(0f, 0f, 10f, v, 0.16f * a); flat(0f, 0f, 6.5f, v, 0.26f * a)
    rect(-1.7f, -6f, 3.4f, 3f, 0x3a5a45, a)
    path("M0 6C-4 3 -3.6 -3.5 0 -3.5C3.6 -3.5 4 3 0 6Z", v, a)
    outline("M-1.2 -1.5Q-1.8 0.5 -1.2 2", Snow, 0.9f, 0.8f * a)
}
private fun Pen.spider() {
    outline("M-4 -1Q-9 -6 -11 -1M-4 1Q-10 -1 -12 5M-4 3Q-8 4 -9 9M4 -1Q9 -6 11 -1M4 1Q10 -1 12 5M4 3Q8 4 9 9", 0xc9b8f2, 1.2f)
    for ((y, r) in listOf(2f to 5.5f, -4f to 3.4f)) { flat(0f, y, r + 0.5f, 0xc9b8f2); flat(0f, y, r - 0.5f, 0x2a1f45) }
    flat(-1.3f, -4.5f, 1f, 0xff8a2b); flat(1.3f, -4.5f, 1f, 0xff8a2b)
}
/** A pleated half circle of red, white and blue paper, hanging from its flat side. */
internal fun Pen.fan(r: Float) {
    for ((k, v) in listOf(1f to 0xd8323f, 0.74f to 0xf7f5f0, 0.48f to 0x2b4fa8)) path("M${-r * k} 0A${r * k} ${r * k} 0 0 0 ${r * k} 0Z", v)
    for (i in 1 until 10) { val a = PI.toFloat() * i / 10; line(0, 1f, 0f, 0f, cos(a) * r, sin(a) * r, 0.2f) }
    for (k in floatArrayOf(0.27f, 0.5f, 0.73f)) { val a = PI.toFloat() * k; at(cos(a) * r * 0.34f, sin(a) * r * 0.34f, 0.2f) { path(STAR, Snow) } }
}
private fun Pen.mirrorBall(r: Float, i: Int, t: Float) {
    flat(0f, 0f, r + 7f, 0xffe3a1, 0.12f); flat(0f, 0f, r, 0xa9a4b8)
    val n = 5
    for (j in -n until n) {
        val y = (j + 0.5f) * r / n
        val w = sqrt(r * r - y * y)
        for (k in 0 until 7) {
            val a = -PI.toFloat() / 2 + PI.toFloat() * (k + 0.5f) / 7
            val wide = cos(a) * w * 0.4f
            val v = Glass[(rnd(k * 7 + (j + n) * 13) * 5).toInt()]
            rect(sin(a) * w - wide / 2, y - r / n * 0.42f, wide, r / n * 0.84f, v, 0.78f + 0.22f * swing(t, 1.3f, rnd(k * 9 + (j + n) * 5 + i) * 2.6f))
        }
    }
    rect(-2.5f, -r - 3f, 5f, 4f, 0xd9a441)
}
private val Glass = intArrayOf(0xfff6dc, 0xffd98a, 0xd9d4ec, 0x8f88a8, 0xffc95e)

/** One firework, from a spark to its full size and out. */
internal fun Pen.firework(x: Float, y: Float, r: Float, a: Int, b: Int, t: Float, late: Float) {
    val p = loop(t, 3.3f, late)
    val grown = if (p < 0.45f) 0.05f + 0.95f * (1 - (1 - p / 0.45f) * (1 - p / 0.45f)) else 1f + 0.12f * ((p - 0.45f) / 0.35f).coerceAtMost(1f)
    val seen = if (p < 0.08f) p / 0.08f else if (p < 0.45f) 1f else (1 - (p - 0.45f) / 0.35f).coerceAtLeast(0f)
    if (seen <= 0f) return
    at(x, y, grown) {
        for (k in 0 until 16) {
            val long = r * if (k % 2 == 1) 1f else 0.68f
            val cx = cos(k * PI.toFloat() / 8) * long
            val cy = sin(k * PI.toFloat() / 8) * long
            val v = if (k % 2 == 0) a else b
            line(v, 2f, cx * 0.45f, cy * 0.45f, cx, cy, seen)
            flat(cx * 1.14f, cy * 1.14f, 1.6f, v, seen)
        }
    }
}

/** The [i]th of the little things that stand for a holiday, about 14 across. */
internal fun Pen.holidayThing(h: Holiday, i: Int, a: Float = 1f) {
    when (h) {
        Holiday.CHRISTMAS -> bulb(BulbColors[i % 4], a)
        Holiday.NEW_YEAR -> at(0f, 0f, 0.72f) { path(STAR, intArrayOf(0xffd98a, 0xfff3cf, 0xf2b63f)[i % 3]) }
        Holiday.VALENTINE -> at(0f, 0f, 0.66f) { heart(intArrayOf(0xff4d6d, 0xff8fb3, 0xffd0de)[i % 3]) }
        Holiday.EASTER -> at(0f, 0f, 0.6f) { easterEgg(Pastel[i % 5], intArrayOf(Snow, 0xff7fae, Snow, 0xfff3a8)[i % 4], i) }
        Holiday.JULY_4 -> path("M-6 -5H6L0 7Z", intArrayOf(0xe2404c, 0xf7f5f0, 0x3f6fd8)[i % 3])
        Holiday.HALLOWEEN -> if (i % 2 == 1) at(0f, 0f, 0.5f) { path(BAT, 0xa98bff) } else at(0f, 0f, 0.66f) { pumpkin() }
        Holiday.THANKSGIVING -> at(0f, 0f, 0.62f, turn(floatArrayOf(-24f, 18f, -8f, 30f)[i % 4])) { leaf(Autumn[i % 5]) }
    }
}

/** What holds up its things under the word: a wire, a thread, a vine... */
internal fun holidayCord(h: Holiday): Int = when (h) {
    Holiday.CHRISTMAS -> 0x3f7a52
    Holiday.NEW_YEAR -> 0xd9a441
    Holiday.VALENTINE -> 0xe0405f
    Holiday.EASTER -> 0x5fa85a
    Holiday.JULY_4 -> 0xc9c9d4
    Holiday.HALLOWEEN -> 0x8a7bb0
    Holiday.THANKSGIVING -> 0x8a5a36
}

/** What a holiday's posters hang from. The row is [n] posters and [w] dp wide. */
internal abstract class Hanging(
    /** How far down the posters' tops are. */
    val top: Float,
    /** Whether the posters sway where they hang. */
    val sways: Boolean = true,
) {
    /** Behind the posters, and in front of them. */
    open fun stillBack(p: Pen, n: Int, w: Float) {}
    open fun back(p: Pen, n: Int, w: Float, t: Float) {}
    open fun stillFront(p: Pen, n: Int, w: Float) {}
    open fun front(p: Pen, n: Int, w: Float, t: Float) {}
    /** What holds the [i]th poster, from the middle of its top edge. It sways with it. */
    open fun cord(p: Pen, i: Int) {}

    protected fun gap(i: Int) = FirstGap + i * PosterStep
    protected fun poster(i: Int) = FirstPoster + i * PosterStep
    /** Something hanging from [x], [y] and swinging a little. */
    protected inline fun Pen.pendant(x: Float, y: Float, t: Float, late: Int, draw: () -> Unit) = at(x, y, 1f, turn(7f * swing(t, 3.4f, rnd(late and 2047) * 6.8f)), draw)
    /** Things that let go up there and turn as they come down. */
    protected inline fun Pen.falling(count: Int, w: Float, t: Float, least: Float, draw: (Int, Float) -> Unit) {
        for (i in 0 until count) {
            val p = loop(t, least + rnd(i + 9) * 4, rnd(i + 5) * 9)
            val a = inOut(p, 0.15f, 0.2f)
            if (a > 0.01f) at(rnd(i) * w + 24 * p, -10f + 200 * p, 1f, turn(420f * p)) { draw(i, a) }
        }
    }
}

internal fun hangingFor(h: Holiday): Hanging = when (h) {
    Holiday.CHRISTMAS -> Garland
    Holiday.NEW_YEAR -> Tinsel
    Holiday.VALENTINE -> HeartString
    Holiday.EASTER -> Vine
    Holiday.JULY_4 -> Bunting
    Holiday.HALLOWEEN -> Webs
    Holiday.THANKSGIVING -> Branch
}

/** Evergreen, looped over the gaps, with colored lights in it and a red bow on every poster. */
private object Garland : Hanging(top = 40f) {
    private fun y(x: Float) = 9 + 13 * (1 - cos((x - FirstGap) * FullTurn / PosterStep)) / 2
    private val Greens = intArrayOf(0x1f5b37, 0x2f7a4a, 0x46965f, 0x266841)

    override fun stillBack(p: Pen, n: Int, w: Float) {
        var x = -6f; var i = 0
        while (x < w + 6) {
            val long = 9 + rnd(i) * 6
            val a = (rnd(i + 400) - 0.5f) * 2.7f + PI.toFloat() / 2 * if (i % 2 == 1) 1 else -1
            p.line(Greens[i % 4], 1.7f, x, y(x), x + cos(a) * long, y(x) + sin(a) * long * 0.72f)
            x += 1.7f; i++
        }
    }
    override fun front(p: Pen, n: Int, w: Float, t: Float) {
        var x = FirstGap; var i = 0
        while (x < w) {
            // None where a poster's cord comes down.
            if (i % 6 != 3) p.at(x, y(x) + 5, 1.05f) { p.bulb(BulbColors[i % 4], 0.78f + 0.22f * swing(t, 2.4f, rnd(i) * 4.8f)) }
            x += PosterStep / 6; i++
        }
    }
    override fun cord(p: Pen, i: Int) {
        p.line(0xc9a24a, 1.5f, 0f, -17f, 0f, 2f)
        p.at(0f, -15f) {
            p.path("M0 0Q-10 -9 -12 -1Q-10 6 0 0Q10 -9 12 -1Q10 6 0 0ZM0 0L-6 10L-2 8L0 1L2 8L6 10Z", 0xd8323f)
            p.flat(0f, 0f, 2.6f, 0xa81f2c)
        }
    }
}

/** A gold rod with a tinsel curtain, mirror balls and stars in the gaps, and confetti coming down. */
private object Tinsel : Hanging(top = 44f) {
    private val Golds = intArrayOf(0xf2c25a, 0xb98427, 0xffe9b0, 0xd9a441)
    private val Paper = intArrayOf(0xffe3a1, 0xffffff, 0xf2b63f, 0xc7b8ff)

    override fun back(p: Pen, n: Int, w: Float, t: Float) {
        var x = 0f; var i = 0
        while (x < w) {
            p.line(Golds[(rnd(i + 90) * 4).toInt()], 2.3f, x, 0f, x, 20 + rnd(i) * 26, 0.78f + 0.22f * swing(t, 1.3f, rnd(i) * 2.6f))
            x += 3.4f; i++
        }
    }
    override fun stillFront(p: Pen, n: Int, w: Float) {
        p.rect(-4f, -2f, w + 8, 4f, 0xd9a441); p.rect(-4f, -1.6f, w + 8, 1.2f, 0xffe9b0)
    }
    override fun front(p: Pen, n: Int, w: Float, t: Float) {
        for (i in 0 until n) if (i % 2 == 1) p.pendant(gap(i + 1), 0f, t, i) { p.line(0xd9a441, 1f, 0f, 2f, 0f, 17f); p.at(0f, 26f) { p.path(STAR, 0xffe9b0) } }
        else { p.line(0xd9a441, 1f, gap(i + 1), 2f, gap(i + 1), 8f); p.at(gap(i + 1), 26f) { p.mirrorBall(16f, i, t) } }
        p.falling((n * 6.5f).toInt(), w, t, 5f) { i, a -> p.rect(-2f, -3f, 4f, 6f, Paper[i % 4], a) }
    }
    override fun cord(p: Pen, i: Int) {
        p.line(0xd9a441, 1.5f, 0f, -44f, 0f, 0f)
        p.path("M0 -3Q-10 -13 -11 -5Q-9 0 0 -3Q9 0 11 -5Q10 -13 0 -3Z", 0xf2c25a)
    }
}

/** Red thread, paper hearts in the gaps, and a wooden clothespin with a heart on every poster. Hearts drift up. */
private object HeartString : Hanging(top = 27f) {
    private val Papers = intArrayOf(0xff4d6d, 0xffc2d4, 0xff8fb3)
    private val Rising = intArrayOf(0xff7aa8, 0xff4d6d, 0xffc2d4)
    private val Pins = intArrayOf(0xff4d6d, 0xff8fb3, 0xe0304f)

    override fun stillBack(p: Pen, n: Int, w: Float) {
        val d = StringBuilder("M-6 8L$FirstGap 7")
        for (i in 0 until n) d.append("Q${poster(i) - 24} 24 ${poster(i)} 24Q${poster(i) + 24} 24 ${gap(i + 1)} 7")
        p.outline(d.toString(), 0xe0405f, 1.8f)
    }
    override fun front(p: Pen, n: Int, w: Float, t: Float) {
        for (i in 0..n) for (k in 0..2) {
            val s = if (k == 1) 1f else 0.62f
            p.pendant(gap(i) + (k - 1) * 17, if (k == 1) 9f else 12f, t, i * 3 + k) { p.at(0f, 8 * s, s) { p.heart(Papers[(i + if (k == 2) 1 else 0) % 3]) } }
        }
        for (i in 0 until n * 2 + 2) {
            val at = loop(t, 8f, rnd(i + 5) * 8)
            p.at(rnd(i) * w + 14 * at, 170 - 170 * at, 0.45f + rnd(i + 3) * 0.4f) { p.heart(Rising[i % 3], 0.9f * inOut(at, 0.2f, 0.8f)) }
        }
    }
    override fun cord(p: Pen, i: Int) {
        p.rect(-5f, -12f, 4.6f, 23f, 0xd9ab74); p.rect(0.4f, -12f, 4.6f, 23f, 0xc08f57); p.rect(-5.5f, -2f, 11f, 2.4f, 0x8d8f99)
        p.at(0f, -6f, 0.85f) { p.heart(Pins[i % 3]) }
    }
}

/** A flowering vine with painted eggs on ribbons in the gaps, a bow on every poster, and a butterfly. */
private object Vine : Hanging(top = 42f) {
    private fun y(x: Float) = 12 + 6 * sin((x - FirstGap) * FullTurn / PosterStep * 1.5f)
    private val Greens = intArrayOf(0x5fa85a, 0x7cc274, 0x4a8f4e)
    private val Petals = intArrayOf(0xffb3d1, 0xffffff, 0xcdb4ff)

    override fun stillBack(p: Pen, n: Int, w: Float) {
        var x = -4f
        while (x < w + 4) { p.line(0x4d8f4a, 3f, x, y(x), x + 6, y(x + 6)); x += 6 }
        x = 2f; var i = 0
        while (x < w) { p.at(x, y(x), 1f, turn((if (i % 2 == 1) 150 else 25) + rnd(i) * 40)) { p.path("M0 0Q-5 -7 0 -14Q5 -7 0 0Z", Greens[i % 3]) }; x += 9; i++ }
    }
    override fun stillFront(p: Pen, n: Int, w: Float) {
        var x = 12f; var i = 0
        while (x < w) {
            for (k in 0 until 5) p.flat(x + cos(k * 1.257f) * 4.2f, y(x) - 1 + sin(k * 1.257f) * 4.2f, 3.4f, Petals[i % 3])
            p.flat(x, y(x) - 1, 2.3f, 0xffd447)
            x += 26; i++
        }
    }
    override fun front(p: Pen, n: Int, w: Float, t: Float) {
        for (i in 0..n) p.pendant(gap(i), y(gap(i)), t, i) {
            p.line(Pastel[(i + 2) % 5], 1.8f, 0f, 0f, 0f, 14f)
            p.at(0f, 25f, 1.02f) { p.easterEgg(Pastel[(i + 1) % 5], intArrayOf(Snow, 0xff7fae, 0x7a9bff)[i % 3], i) }
        }
        val at = loop(t, 16f, 3f)
        p.at(-20 + (w + 40) * at, 52 + 32 * sin(at * FullTurn * 2.5f)) {
            p.c.save(); p.c.scale(0.68f + 0.32f * swing(t, 0.28f, 0f), 1f)
            p.path("M0 0Q-13 -15 -14 -4Q-13 6 0 0ZM0 0Q13 -15 14 -4Q13 6 0 0Z", 0xffb03a)
            p.path("M0 0Q-9 5 -7 10Q-3 12 0 2ZM0 0Q9 5 7 10Q3 12 0 2Z", 0xffc96b)
            p.c.restore()
            p.line(0x4a3322, 2f, 0f, -4f, 0f, 7f)
        }
    }
    override fun cord(p: Pen, i: Int) {
        p.line(Pastel[i % 5], 2.5f, 0f, -32f, 0f, 0f)
        p.path("M0 -3Q-11 -14 -12 -5Q-10 1 0 -3Q10 1 12 -5Q11 -14 0 -3Z", Pastel[i % 5])
    }
}

/** Pleated red, white and blue fans with the posters tucked in behind them, and fireworks in the gaps. */
private object Bunting : Hanging(top = 32f, sways = false) {
    override fun back(p: Pen, n: Int, w: Float, t: Float) {
        for (i in 0..n) {
            val k = i % 3
            p.firework(gap(i), 34f + (k * 23) % 40, 46f, intArrayOf(0xff5b5b, 0xffffff, 0x5a9bff)[k], intArrayOf(0xffd0c0, 0xffe3a1, 0xcfe2ff)[k], t, k * 1.1f + rnd(i))
        }
    }
    override fun front(p: Pen, n: Int, w: Float, t: Float) {
        for (i in 0..n * 2) p.at(gap(0) + i * PosterStep / 2, 4f) {
            p.c.save(); p.c.scale(1f, 0.995f + 0.055f * swing(t, 3f, rnd(i) * 6))
            p.fan(30f)
            p.c.restore()
        }
        p.rect(-4f, 2f, w + 8, 4f, 0xf7f5f0)
        var x = 40f; var i = 0
        while (x < w) { p.at(x, 5f, 0.75f) { p.path(STAR, if (i % 2 == 1) Snow else 0xffd35e) }; x += PosterStep / 2; i++ }
    }
}

/** Cobwebs across the gaps, spiders going up and down their threads, and bats flying by. */
private object Webs : Hanging(top = 44f) {
    private const val SILK = 0xcfc3ee
    private val Spokes = floatArrayOf(0f, 0.13f, 0.28f, 0.5f, 0.72f, 0.87f, 1f).map { it * PI.toFloat() }
    private val Reach = floatArrayOf(58f, 50f, 42f, 38f, 42f, 50f, 58f)

    override fun stillBack(p: Pen, n: Int, w: Float) {
        for (i in 0..n) p.at(gap(i), 0f) {
            for (k in Spokes.indices) p.line(SILK, 1f, 0f, 0f, cos(Spokes[k]) * Reach[k], sin(Spokes[k]) * Reach[k] * 0.8f, 0.62f)
            for (s in floatArrayOf(0.25f, 0.48f, 0.7f, 0.92f)) {
                val d = StringBuilder()
                for (k in Spokes.indices) {
                    val x = cos(Spokes[k]) * Reach[k] * s; val y = sin(Spokes[k]) * Reach[k] * 0.8f * s
                    if (k == 0) d.append("M$x $y")
                    else { val m = (Spokes[k] + Spokes[k - 1]) / 2; val z = (Reach[k] + Reach[k - 1]) / 2 * s * 0.84f; d.append("Q${cos(m) * z} ${sin(m) * z * 0.8f} $x $y") }
                }
                p.outline(d.toString(), SILK, 0.9f, 0.62f)
            }
        }
    }
    override fun front(p: Pen, n: Int, w: Float, t: Float) {
        for (i in 0 until 6) {
            val at = loop(t, 11f + i % 3 * 2, i * 2.3f)
            val y = floatArrayOf(-12f, 14f, -4f, 50f, 6f, 100f)[i]
            // Across the part you see first, and on past the end of the row.
            p.at(-30 + (max(w, 430f) + 60) * at, y + 16 * sin(at * PI.toFloat())) {
                p.c.save(); p.c.scale(1f, 0.72f + 0.28f * swing(t, 0.22f, i * 0.07f))
                p.path(BAT, 0xa98bff); p.outline(BAT, 0x1a1030, 0.8f)
                p.c.restore()
            }
        }
        for (k in 0..2) {
            val i = 1 + k * 2
            if (i > n) break
            val at = loop(t, 6.5f, k * 2.1f)
            // Down, a moment's wait, and back up.
            val down = if (at < 0.45f) (1 - cos(at / 0.45f * PI.toFloat())) / 2 else if (at < 0.6f) 1f else (1 + cos((at - 0.6f) / 0.4f * PI.toFloat())) / 2
            val y = 16 + 76 * down
            p.line(SILK, 1f, gap(i), -10f, gap(i), y)
            p.at(gap(i), y + 5, 1.15f) { p.spider() }
        }
    }
    override fun cord(p: Pen, i: Int) = p.outline("M0 -44V0M0 -12L-18 1M0 -12L18 1", SILK, 1f, 0.85f)
}

/** A bare branch with the last maple leaves on it, an acorn in each gap, posters tied on with twine, leaves coming down. */
private object Branch : Hanging(top = 43f) {
    private fun y(x: Float) = 13 + 4 * sin(x * 0.031f) + 2 * sin(x * 0.09f)

    override fun stillBack(p: Pen, n: Int, w: Float) {
        for ((v, wide, up) in listOf(Triple(0x5e3b22, 6.5f, 0f), Triple(0x94643c, 2.2f, 1.3f))) {
            var x = -4f
            while (x < w + 4) { p.line(v, wide, x, y(x) - up, x + 8, y(x + 8) - up); x += 8 }
        }
        var x = 20f; var i = 0
        while (x < w) { p.line(0x6f4829, 2.6f, x, y(x), x + 12 + rnd(i) * 8, y(x) + (if (i % 2 == 1) 1 else -1) * (9 + rnd(i + 3) * 5)); x += 37; i++ }
    }
    override fun front(p: Pen, n: Int, w: Float, t: Float) {
        var x = 4f; var i = 0
        while (x < w) {
            // Not over the twine.
            if (abs((x - FirstPoster + PosterStep * 9) % PosterStep) >= 9) p.pendant(x, y(x) + if (i % 2 == 1) 6 else -4, t, i) {
                p.at(0f, 0f, 0.8f + rnd(i + 7) * 0.4f, turn((if (i % 2 == 1) 180 else 0) + (rnd(i) - 0.5f) * 90)) { p.at(0f, 6f) { p.leaf(Autumn[(rnd(i + 2) * 5).toInt()]) } }
            }
            x += 15; i++
        }
        for (k in 0..n) p.pendant(gap(k), y(gap(k)) + 3, t, k + 50) {
            p.line(0x6f4829, 2f, 0f, 0f, 0f, 9f)
            p.path("M-6 13Q-6 22 0 26Q6 22 6 13Z", 0xc98a3f); p.outline("M-3 15Q-3 20 -1 22", 0xffe0a8, 1.3f); p.path("M-8 14Q-8 7 0 7Q8 7 8 14Z", 0x7a4a28)
        }
        p.falling(n * 2, w, t, 8f) { k, a -> p.at(0f, 0f, 0.7f) { p.leaf(Autumn[k % 5], a) } }
    }
    override fun cord(p: Pen, i: Int) {
        p.line(0xd9b98a, 2f, 0f, -26f, 0f, 0f)
        p.outline("M0 -2Q-9 -10 -9 -4Q-7 0 0 -2Q7 0 9 -4Q9 -10 0 -2ZM0 -2L-4 5M0 -2L4 5", 0xd9b98a, 1.7f)
    }
}
