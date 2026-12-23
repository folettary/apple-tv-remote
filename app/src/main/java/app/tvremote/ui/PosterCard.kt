package app.tvremote.ui

import android.graphics.Bitmap
import android.graphics.Color.blue
import android.graphics.Color.green
import android.graphics.Color.red
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Room around the words on a poster's strip; in a ring it's a little lower, so the ring's date fits under it. */
private val StripPad = 3.dp
private val StripPadInRing = 2.dp

/**
 * A poster and its strip as one card, everywhere: My List, Coming soon, Discover and actor pages.
 * The whole poster, and attached under it a strip of glass in the poster's own colors with the
 * [line] ([PosterLine]) on it. Nothing ever covers the art. [onArt] only goes on the art, [edge] on
 * the whole card.
 */
@Composable
internal fun PosterCard(
    poster: String?, title: String, modifier: Modifier = Modifier, onArt: Modifier = Modifier, edge: Modifier = Modifier,
    artModifier: Modifier = Modifier, inRing: Boolean = false, line: @Composable () -> Unit,
) {
    // Press and hold: the card leans toward your finger and catches the light (pressTilt).
    Column(modifier.fillMaxWidth().pressTilt(Corners.Control).clip(Corners.Control).background(Palette.SurfaceHigh).then(edge)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).then(onArt).testTag("art")) { PosterArt(poster, title, Modifier.fillMaxSize().then(artModifier)) }
        Box(Modifier.fillMaxWidth().glass(rememberPosterGlass(poster)).stripRoom(inRing).testTag("strip")) { line() }
    }
}

/** [PosterCard] before it's in: the same height, so nothing moves when it arrives. */
@Composable
internal fun PosterCardSkeleton(modifier: Modifier = Modifier, pair: Boolean = false, inRing: Boolean = false) {
    Column(modifier.fillMaxWidth().clip(Corners.Control).background(Palette.SurfaceHigh.copy(alpha = 0.5f))) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).skeleton(androidx.compose.ui.graphics.RectangleShape))
        Box(Modifier.stripRoom(inRing)) { PosterLineSkeleton(pair) }
    }
}

private fun Modifier.stripRoom(inRing: Boolean) = (if (inRing) StripPadInRing else StripPad).let { padding(start = 6.dp, end = 5.dp, top = it, bottom = it) }

/** Paints the strip's [glass] and the thin light along its top edge. It fades in over the plain surface. */
@Composable
private fun Modifier.glass(glass: ImageBitmap?): Modifier {
    // One that's known already is there from the first frame.
    val shown by animateFloatAsState(if (glass == null) 0f else 1f, tween(220), label = "glass")
    return drawBehind {
        if (glass == null) return@drawBehind
        drawImage(glass, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = shown, filterQuality = FilterQuality.Medium)
        drawRect(Color.White.copy(alpha = 0.16f * shown), Offset.Zero, Size(size.width, 1.dp.toPx()))
    }
}

/** Each poster's glass, so a strip that scrolls back in has it at once. A few hundred bytes each. */
private val glasses = ConcurrentHashMap<String, ImageBitmap>()

/** The glass for a poster's strip (see [glassOf]); null until the poster has loaded. */
@Composable
internal fun rememberPosterGlass(poster: String?): ImageBitmap? {
    val context = LocalContext.current
    var glass by remember(poster) { mutableStateOf(poster?.let { glasses[it] }) }
    LaunchedEffect(poster) {
        if (poster.isNullOrBlank() || glass != null) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(poster).size(64).allowHardware(false).build()
        val bitmap = runCatching { ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap }.getOrNull() ?: return@LaunchedEffect
        glass = withContext(Dispatchers.Default) { runCatching { glassOf(bitmap).asImageBitmap() }.getOrNull() }?.also { glasses[poster] = it }
    }
    return glass
}

internal const val GLASS_W = 18
internal const val GLASS_H = 5

/** The brightest the glass gets anywhere (relative luminance): white words on it are always at least 7 to 1. */
internal const val GLASS_BRIGHTEST = 0.1

/** How far the blur reaches, and how tall the strip is, as a share of the poster's width. */
private const val BLUR = 0.095f
private const val TALL = 0.2f

/** The most of a poster's own brightness its glass keeps, so a dark poster's strip is still a shade darker than its art. */
private const val KEPT = 0.85

/**
 * The poster's bottom edge as glass: mirrored, so it reads as the art running on, blurred, a little
 * richer in color, and dimmed just as much as the words on it need. A white poster is dimmed a lot, a
 * dark one keeps its colors. It's a handful of pixels, stretched smoothly over the strip: no live blur
 * to run while you scroll, and the same look on every Android version.
 */
internal fun glassOf(poster: Bitmap): Bitmap {
    val w = 24
    val h = 36
    val small = Bitmap.createScaledBitmap(poster, w, h, true)
    val px = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    val reach = 2 * (BLUR * w).let { it * it }
    val out = Array(GLASS_W * GLASS_H) { FloatArray(3) }
    for (gy in 0 until GLASS_H) for (gx in 0 until GLASS_W) {
        // Mirrored: the strip's top is the poster's last row.
        val cx = (gx + 0.5f) / GLASS_W * w - 0.5f
        val cy = h - 0.5f - (gy + 0.5f) / GLASS_H * TALL * w
        val sum = FloatArray(3)
        var all = 0f
        for (y in h / 2 until h) for (x in 0 until w) {
            val k = exp(-((x - cx) * (x - cx) + (y - cy) * (y - cy)) / reach)
            val p = px[y * w + x]
            sum[0] += red(p) * k; sum[1] += green(p) * k; sum[2] += blue(p) * k
            all += k
        }
        val grey = (0.213f * sum[0] + 0.715f * sum[1] + 0.072f * sum[2]) / all
        out[gy * GLASS_W + gx] = FloatArray(3) { (grey + (sum[it] / all - grey) * 1.7f).coerceIn(0f, 255f) }
    }
    fun color(c: FloatArray, k: Float) = android.graphics.Color.rgb((c[0] * k).toInt(), (c[1] * k).toInt(), (c[2] * k).toInt())
    val brightest = out.maxOf { ColorUtils.calculateLuminance(color(it, 1f)) }
    // Luminance follows a pixel's value to about the power 2.4 at most, so this never lands above the limit by more than a hair.
    val dim = min(KEPT, (GLASS_BRIGHTEST / brightest.coerceAtLeast(0.001)).pow(1 / 2.2)).toFloat()
    return Bitmap.createBitmap(IntArray(out.size) { color(out[it], dim) }, GLASS_W, GLASS_H, Bitmap.Config.ARGB_8888)
}
