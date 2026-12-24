package app.tvremote.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/** Fewer seasons than this and one picture across the spines is only a sliver: they wear their covers. */
internal const val FewestForPicture = 6

/** The most spines one picture runs across: more would cut its people's heads off. A longer show gets several. */
internal const val MostPerPicture = 14

/** What one spine shows: this part of [image]. */
internal class SpineSlice(val image: ImageBitmap, val at: IntOffset, val size: IntSize)

/** How [count] seasons share out pictures, as even as they go: 28 is two of 14, never 14 and a leftover. */
internal fun pictureRuns(count: Int): List<IntRange> {
    if (count < FewestForPicture) return emptyList()
    val n = (count + MostPerPicture - 1) / MostPerPicture
    return List(n) { i -> (count * i / n) until (count * (i + 1) / n) }
}

/** The part of a [w] by [h] picture that [spines] spines show, starting [left] and [top] (0 to 1) into the room there is. */
internal class Crop(val x: Float, val y: Float, val w: Float, val h: Float)

internal fun cropFor(w: Int, h: Int, spines: Int, left: Float, top: Float): Crop {
    val shape = spines * Deep / BoxH
    val cw = min(w.toFloat(), h * shape)
    val ch = min(h.toFloat(), w / shape)
    return Crop((w - cw) * left, (h - ch) * top, cw, ch)
}

/** Faces are near the top of a wide picture, so a crop keeps more of the top than the bottom. */
private const val KeepTop = 0.2f

/** How well a picture fills a row of spines, 0 to 1, and how far across it to start. */
internal class PictureFit(val score: Float, val left: Float)

/**
 * Judges a small copy of a wide picture for [spines] spines. A good one has something on every
 * spine: wide pictures often leave half the frame empty for a title, and those spines would be blank.
 */
internal fun judgePicture(px: IntArray, w: Int, h: Int, spines: Int): PictureFit {
    // How much there is to see at each point across: edges, in brightness and in color.
    fun diff(a: Int, b: Int) = abs((a shr 16 and 255) - (b shr 16 and 255)) + abs((a shr 8 and 255) - (b shr 8 and 255)) + abs((a and 255) - (b and 255))
    val c0 = cropFor(w, h, spines, 0f, KeepTop)
    val rows = c0.y.toInt() until (c0.y + c0.h).toInt().coerceIn(c0.y.toInt() + 2, h)
    val busy = FloatArray(w) { x ->
        var sum = 0f
        for (y in rows) {
            val p = px[y * w + x]
            if (x + 1 < w) sum += diff(p, px[y * w + x + 1])
            if (y + 1 < h) sum += diff(p, px[(y + 1) * w + x])
        }
        sum / rows.count() / 6f
    }
    var best = PictureFit(0f, 0.5f)
    val steps = if (w - c0.w < 1f) 1 else 13
    for (s in 0 until steps) {
        val left = if (steps == 1) 0f else s / (steps - 1f)
        val x0 = (w - c0.w) * left
        var fit = 0f
        for (i in 0 until spines) {
            val a = (x0 + c0.w * i / spines).toInt().coerceIn(0, w - 1)
            val b = ceil(x0 + c0.w * (i + 1) / spines).toInt().coerceIn(a + 1, w)
            var d = 0f
            for (x in a until b) d += busy[x]
            fit += (d / (b - a) / Lively).coerceAtMost(1f)
        }
        fit /= spines
        // As good either way: nearer the middle.
        fit -= abs(left - 0.5f) * 0.04f
        if (fit > best.score) best = PictureFit(fit, left)
    }
    return best
}

/** This much going on in a spine's worth of picture counts as full. */
private const val Lively = 26f

/** Below this, too much of the picture is empty: the covers look better. */
internal const val GoodFit = 0.62f

/**
 * Where to cut a cover for its spine: the tall strip with the most color and detail, from a small
 * copy of it. The top and bottom are left out, since that's where covers print the title. [turn] picks the
 * next best strip, for seasons that all share one poster.
 */
internal fun stripOf(px: IntArray, w: Int, h: Int, turn: Int = 0): Pair<Float, Float> {
    val sh = (h / StripZoom).toInt().coerceIn(1, h)
    val sw = (sh * Deep / BoxH).toInt().coerceIn(1, w)
    val y0 = ((h - sh) * 0.53f).toInt()
    val score = FloatArray(w) { x ->
        var s = 0f
        for (y in y0 until y0 + sh) {
            val p = px[y * w + x]
            val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            s += maxOf(r, g, b) - minOf(r, g, b)
            if (y + 1 < h) { val q = px[(y + 1) * w + x]; s += 1.5f * abs((r + g + b) - ((q shr 16 and 255) + (q shr 8 and 255) + (q and 255))) / 3f }
        }
        s
    }
    // The very edges are borders and hinges.
    val edge = (w * 0.06f).toInt()
    val spots = (edge..(w - sw - edge).coerceAtLeast(edge)).map { x -> x to (x until min(w, x + sw)).sumOf { score[it].toDouble() } }.sortedByDescending { it.second }.toMutableList()
    val picked = mutableListOf<Int>()
    while (spots.isNotEmpty()) {
        val x = spots.first().first
        picked += x
        spots.removeAll { abs(it.first - x) < sw }
    }
    return picked[turn % picked.size] / w.toFloat() to y0 / h.toFloat()
}

/** How much closer than the cover itself its strip is shown. */
private const val StripZoom = 1.7f

/** The spines' art for one show: null for a spine whose art isn't in yet (it stays a plain color). */
@Stable
internal class SpineArt {
    /** null until it's known whether a picture fits; empty when it doesn't, and the covers are used. */
    var pictures by mutableStateOf<Map<Int, SpineSlice>?>(null)
    val strips = mutableStateMapOf<Int, SpineSlice>()
    /** The strips on their way or here already, by the picture each is cut from. */
    val asked = java.util.concurrent.ConcurrentHashMap<Int, String>()
    fun of(index: Int): SpineSlice? = pictures?.let { it[index] ?: strips[index] }
}

/** Shows' pictures already worked out, so going back to a page has them at once. A few: each is a big bitmap. */
private val keptPictures = object : LinkedHashMap<String, Map<Int, SpineSlice>>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<Int, SpineSlice>>?) = size > 3
}

private val keptStrips = object : LinkedHashMap<String, SpineSlice>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SpineSlice>?) = size > 60
}

/**
 * One wide picture of the show across its seasons' spines. [wides] answers with the show's
 * word-free wide pictures (their TMDB paths), best rated first, or null when it couldn't ask.
 */
@Composable
internal fun rememberSpineArt(showId: String, count: Int, wides: suspend () -> List<String>?): SpineArt {
    val key = "$showId|$count"
    val art = remember(key) { SpineArt().apply { pictures = synchronized(keptPictures) { keptPictures[key] } ?: if (count < FewestForPicture) emptyMap() else null } }
    val context = LocalContext.current
    val density = LocalDensity.current.density
    LaunchedEffect(key) {
        if (art.pictures != null || count <= 0) return@LaunchedEffect
        val paths = runCatching { wides() }.getOrNull()
        val found = if (paths == null) null else loadPictures(context, paths, count, density)
        // Couldn't ask or load: covers for now, and it tries again the next time the page opens.
        if (found != null) synchronized(keptPictures) { keptPictures[key] = found }
        art.pictures = found.orEmpty()
    }
    return art
}

internal suspend fun bitmapOf(context: Context, url: String, w: Int, h: Int, keep: Boolean = false): Bitmap? {
    val request = ImageRequest.Builder(context).data(url).size(w, h).scale(Scale.FILL).precision(Precision.INEXACT).allowHardware(false)
        .apply { if (!keep) memoryCachePolicy(CachePolicy.DISABLED) }.build()
    return ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
}

private fun pixels(b: Bitmap, w: Int, h: Int): IntArray {
    val small = Bitmap.createScaledBitmap(b, w, h, true)
    return IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
}

/** The best pictures for [count] spines, sharp at this screen's [density]. Empty: none fit; null: none could be loaded. */
private suspend fun loadPictures(context: Context, paths: List<String>, count: Int, density: Float): Map<Int, SpineSlice>? = coroutineScope {
    val runs = pictureRuns(count)
    if (runs.isEmpty() || paths.size < runs.size) return@coroutineScope emptyMap()
    val spines = runs.maxOf { it.count() }
    val judged = paths.map { p ->
        async(Dispatchers.Default) { bitmapOf(context, "https://image.tmdb.org/t/p/w300$p", 300, 169)?.let { p to judgePicture(pixels(it, 96, 54), 96, 54, spines) } }
    }.awaitAll().filterNotNull()
    if (judged.isEmpty()) return@coroutineScope null
    // They came best rated first, which breaks near ties.
    val good = judged.withIndex().filter { it.value.second.score >= GoodFit }.sortedByDescending { it.value.second.score - it.index * 0.015f }.map { it.value }
    if (good.size < runs.size) return@coroutineScope emptyMap()
    // Never stretched past its own pixels: the full-size file when TMDB's 1280 one is too small for this screen.
    val tall = BoxH * density * 1.05f
    val part = cropFor(1280, 720, spines, 0f, 0f)
    val zoom = tall / part.h
    val size = if (zoom <= 1f) "w1280" else "original"
    val out = mutableMapOf<Int, SpineSlice>()
    var from = 0
    for (run in runs) {
        val hit = withContext(Dispatchers.IO) {
            var found: Pair<Bitmap, PictureFit>? = null
            while (found == null && from < good.size) {
                val (path, fit) = good[from++]
                found = bitmapOf(context, "https://image.tmdb.org/t/p/$size$path", (1280 * zoom).roundToInt(), (720 * zoom).roundToInt())
                    ?.takeIf { cropFor(it.width, it.height, run.count(), 0f, 0f).h >= tall * 0.95f }?.let { it to fit }
            }
            found
        } ?: return@coroutineScope null
        val (b, fit) = hit
        val image = b.asImageBitmap().apply { prepareToDraw() }
        val c = cropFor(b.width, b.height, run.count(), fit.left, KeepTop)
        run.forEachIndexed { i, spine ->
            val a = (c.x + c.w * i / run.count()).roundToInt(); val z = (c.x + c.w * (i + 1) / run.count()).roundToInt().coerceAtMost(b.width)
            out[spine] = SpineSlice(image, IntOffset(a, c.y.roundToInt()), IntSize(z - a, c.h.roundToInt().coerceAtMost(b.height - c.y.roundToInt())))
        }
    }
    out
}

private val posterSize = Regex("/t/p/w\\d+/")

/** Cuts the strips of cover that [near] spines wear, sharper than the covers themselves are loaded. */
@Composable
internal fun LoadStrips(art: SpineArt, boxes: List<SeasonBox>, showArt: String?, near: IntRange) {
    if (art.pictures?.isEmpty() != true) return
    val context = LocalContext.current
    val tall = (BoxH * LocalDensity.current.density * 1.05f).roundToInt()
    // Not cancelled by sliding on: a strip on its way still arrives.
    val scope = rememberCoroutineScope()
    LaunchedEffect(art, boxes.map { it.art }, showArt, near) {
        for (i in near) {
            val box = boxes.getOrNull(i) ?: continue
            val url = box.art ?: showArt ?: continue
            // Seasons without a cover of their own share the show's poster: each takes another part of it.
            val turn = boxes.subList(0, i).count { (it.art ?: showArt) == url }
            val key = "$url|$turn"
            if (art.asked[i] == key) continue
            art.asked[i] = key
            val kept = synchronized(keptStrips) { keptStrips[key] }
            if (kept != null) { art.strips[i] = kept; continue }
            scope.launch {
                val slice = withContext(Dispatchers.Default) { runCatching { cutStrip(context, url, turn, tall) }.getOrNull() }
                // Couldn't load it: asked again the next time it comes near.
                if (slice == null) { art.asked.remove(i, key); return@launch }
                synchronized(keptStrips) { keptStrips[key] = slice }
                if (art.asked[i] == key) art.strips[i] = slice
            }
        }
    }
}

private suspend fun cutStrip(context: Context, url: String, turn: Int, tall: Int): SpineSlice? {
    val b = bitmapOf(context, url.replace(posterSize, "/t/p/w780/"), 780, 1170) ?: return null
    val (x, y) = stripOf(pixels(b, 122, 183), 122, 183, turn)
    val h = (b.height / StripZoom).toInt(); val w = (h * Deep / BoxH).toInt().coerceIn(1, b.width)
    val m = Matrix().apply { val k = (tall / h.toFloat()).coerceAtMost(1f); setScale(k, k) }
    val cut = Bitmap.createBitmap(b, (x * b.width).toInt().coerceIn(0, b.width - w), (y * b.height).toInt().coerceIn(0, b.height - h), w, h, m, true)
    return SpineSlice(cut.asImageBitmap().apply { prepareToDraw() }, IntOffset.Zero, IntSize(cut.width, cut.height))
}
