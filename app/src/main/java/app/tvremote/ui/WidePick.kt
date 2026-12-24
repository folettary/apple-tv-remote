package app.tvremote.ui

import android.content.Context
import android.graphics.Bitmap
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.sqrt

/*
 * The title page's big picture shouldn't be the poster over again. TMDB's first wide picture often is
 * the poster's own art with more at the sides, so it's compared with the poster, and when it's the
 * same the best rated picture that isn't is used instead.
 */

/** A picture in gray, small enough to compare. */
internal class Gray(val w: Int, val h: Int, val v: FloatArray) {
    /** The same picture at another size, every pixel the average of what it covers. */
    fun at(nw: Int, nh: Int): Gray {
        // Across first, then down.
        fun shrink(src: FloatArray, lines: Int, n: Int, m: Int, step: Int, next: Int, out: FloatArray, outStep: Int, outNext: Int) {
            val r = n.toFloat() / m
            for (i in 0 until m) {
                val from = i * r; val to = (i + 1) * r
                for (l in 0 until lines) {
                    var sum = 0f
                    var p = from.toInt()
                    while (p < to && p < n) { sum += src[p * step + l * next] * (minOf(to, p + 1f) - maxOf(from, p.toFloat())); p++ }
                    out[i * outStep + l * outNext] = sum / r
                }
            }
        }
        val across = FloatArray(nw * h).also { shrink(v, h, w, nw, 1, w, it, 1, nw) }
        return Gray(nw, nh, FloatArray(nw * nh).also { shrink(across, nw, h, nh, nw, 1, it, nw, 1) })
    }

    fun blurred(by: Int): Gray {
        val side = 2 * by + 1
        val across = FloatArray(v.size)
        for (y in 0 until h) for (x in 0 until w) { var s = 0f; for (d in -by..by) s += v[y * w + (x + d).coerceIn(0, w - 1)]; across[y * w + x] = s / side }
        val out = FloatArray(v.size)
        for (y in 0 until h) for (x in 0 until w) { var s = 0f; for (d in -by..by) s += across[(y + d).coerceIn(0, h - 1) * w + x]; out[y * w + x] = s / side }
        return Gray(w, h, out)
    }

    companion object {
        fun of(px: IntArray, w: Int, h: Int) = Gray(w, h, FloatArray(w * h) { val p = px[it]; 0.299f * (p shr 16 and 255) + 0.587f * (p shr 8 and 255) + 0.114f * (p and 255) })
    }
}

/** Spots that stand out in a picture (corners, eyes, the end of a sleeve), and what's right around each. */
private class Spots(val x: IntArray, val y: IntArray, val look: Array<FloatArray>)

private fun spotsIn(picture: Gray, most: Int): Spots {
    val g = picture.blurred(1)
    val w = g.w; val h = g.h; val v = g.v
    val xx = FloatArray(w * h); val yy = FloatArray(w * h); val xy = FloatArray(w * h)
    for (y in 1 until h - 1) for (x in 1 until w - 1) {
        val i = y * w + x
        val dx = v[i + 1] - v[i - 1]; val dy = v[i + w] - v[i - w]
        xx[i] = dx * dx; yy[i] = dy * dy; xy[i] = dx * dy
    }
    val a = Gray(w, h, xx).blurred(2).v; val b = Gray(w, h, yy).blurred(2).v; val c = Gray(w, h, xy).blurred(2).v
    // How much it changes in every direction at once: high on a corner, nothing along an edge or a soft sky.
    val r = FloatArray(w * h) { (a[it] + b[it]) / 2 - sqrt((a[it] - b[it]) * (a[it] - b[it]) / 4 + c[it] * c[it]) }
    val found = ArrayList<Int>()
    for (y in Edge until h - Edge) for (x in Edge until w - Edge) {
        val i = y * w + x
        if (r[i] <= 8f) continue
        var top = true
        for (oy in -3..3) for (ox in -3..3) if (r[i + oy * w + ox] > r[i]) top = false
        if (top) found += i
    }
    val best = found.sortedByDescending { r[it] }.take(most)
    return Spots(IntArray(best.size) { best[it] % w }, IntArray(best.size) { best[it] / w }, Array(best.size) { n ->
        val look = FloatArray(64); var k = 0; var mean = 0f
        for (oy in -7..7 step 2) for (ox in -7..7 step 2) { look[k] = v[best[n] + oy * w + ox]; mean += look[k++] }
        mean /= 64
        var size = 0f
        for (j in look.indices) { look[j] -= mean; size += look[j] * look[j] }
        size = sqrt(size) + 1e-3f
        for (j in look.indices) look[j] /= size
        look
    })
}

private const val Edge = 8

/**
 * How many spots of [poster] are in [wide] too, all moved by the same amount, at the size where most
 * are. Pictures with nothing in common have up to 4 by chance; the same art has from 5 to nearly 100.
 */
internal fun sharedSpots(poster: Gray, wide: Gray): Int {
    val there = spotsIn(wide.at(300, 169), 500)
    if (there.x.size < 2) return 0
    var best = 0
    var size = 66f
    while (size <= 230f) {
        val here = spotsIn(poster.at(size.toInt(), (size * poster.h / poster.w).toInt()), 160)
        val dx = ArrayList<Int>(); val dy = ArrayList<Int>()
        for (n in here.x.indices) {
            var first = -1f; var second = -1f; var hit = 0
            for (m in there.x.indices) {
                val p = here.look[n]; val q = there.look[m]
                var s = 0f
                for (j in 0 until 64) s += p[j] * q[j]
                if (s > first) { second = first; first = s; hit = m } else if (s > second) second = s
            }
            // Alike, and clearly more alike than anything else there.
            if (first > 0.8f && 2 - 2 * first < 0.64f * (2 - 2 * second)) { dx += there.x[hit] - here.x[n]; dy += there.y[hit] - here.y[n] }
        }
        for (i in dx.indices) best = maxOf(best, dx.indices.count { abs(dx[it] - dx[i]) <= 5 && abs(dy[it] - dy[i]) <= 5 })
        size *= 1.12f
    }
    return best
}

internal const val SameArt = 5

/** Too dark, too white or too empty to be a page's big picture (a skyline at night, a drawing on blank paper), judged above where the words go. */
internal fun dull(wide: Gray): Boolean {
    val g = wide.at(96, 54)
    var light = 0f; var change = 0f
    for (y in 4 until 36) for (x in 0 until 95) {
        val i = y * 96 + x
        light += g.v[i]
        change += (abs(g.v[i + 1] - g.v[i]) + abs(g.v[i + 96] - g.v[i])) / 2
    }
    return light / (32 * 95) !in 34f..190f || change / (32 * 95) < 7f
}

private val sizeInUrl = Regex("/t/p/w\\d+/")
private fun small(url: String, size: String) = url.replace(sizeInUrl, "/t/p/$size/")

private suspend fun grayOf(context: Context, url: String, w: Int, h: Int): Gray? {
    val b = bitmapOf(context, url, w, h) ?: return null
    val s = if (b.width == w && b.height == h) b else Bitmap.createScaledBitmap(b, w, h, true)
    return Gray.of(IntArray(w * h).also { s.getPixels(it, 0, w, 0, 0, w, h) }, w, h)
}

/**
 * The wide picture for a title's page: [wide], TMDB's first, unless it's the poster's own art; then
 * the best rated one that's different. [wide] too when there's no such picture. The answer is kept
 * with the title; null when the pictures couldn't be loaded, to be tried again next time.
 */
internal suspend fun pickWide(poster: String, wide: String, load: suspend (String) -> Gray?, others: suspend () -> List<String>?): String? = coroutineScope {
    val p = async { load(small(poster, "w342")) }
    val first = load(small(wide, "w300")) ?: return@coroutineScope null
    val art = p.await() ?: return@coroutineScope null
    if (sharedSpots(art, first) < SameArt) return@coroutineScope wide
    val rest = (others() ?: return@coroutineScope null).map { "https://image.tmdb.org/t/p/w1280$it" }.filter { it != wide }
    // The few best at a time: the first that will do is nearly always among them.
    var missed = false
    for (some in rest.chunked(4)) {
        val fits = some.map { url -> async(Dispatchers.Default) { load(small(url, "w300"))?.let { url to (!dull(it) && sharedSpots(art, it) < SameArt) } } }.awaitAll()
        if (null in fits) missed = true
        fits.firstOrNull { it?.second == true }?.let { return@coroutineScope it.first }
    }
    if (missed) null else wide
}

/** [pickWide] for a title, once: the answer is kept on the phone with its description. */
internal suspend fun bigPictureFor(context: Context, hub: DeviceHub, id: String, poster: String?, wide: String?): String? {
    if (poster == null || wide == null) return wide
    hub.knownWide(id, poster, wide)?.let { return it }
    val pick = withContext(Dispatchers.Default) {
        runCatching {
            // A page waits for this, so not for long.
            withTimeoutOrNull(2500) { pickWide(poster, wide, load = { if ("/w300/" in it) grayOf(context, it, 300, 169) else grayOf(context, it, 240, 360) }, others = { hub.widePictures(id) }) }
        }.getOrNull()
    } ?: return wide
    hub.keepWide(id, poster, wide, pick)
    return pick
}
