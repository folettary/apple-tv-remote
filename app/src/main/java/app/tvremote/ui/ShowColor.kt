package app.tvremote.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The page's accent color. The app's blue everywhere, except on a title page, which takes the
 * main color of its poster (see [rememberShowAccent]) for its glow, progress bar and counts
 * (Play takes its light, [LocalPlayLight]). Device-agnostic: it only colors the page.
 */
val LocalAccent = compositionLocalOf { Palette.Accent }

/** Text on an accent-colored fill: dark on a light color (amber, mint), white on a deep one. */
fun onAccent(accent: Color): Color = if (accent.luminance() > 0.42f) Palette.Background else Color.White

/** Show accents, per poster, so going back to a page paints it in its color at once. */
private val accents = java.util.concurrent.ConcurrentHashMap<String, Color>()

/**
 * The poster's main lively color, eased toward something that reads on the dark page: never too
 * dark, never neon. Posters that are mostly grey or black (or not loaded) keep the app's blue.
 */
@Composable
fun rememberShowAccent(poster: String?): Color {
    val context = LocalContext.current
    var color by remember(poster) { mutableStateOf(poster?.let { accents[it] } ?: Palette.Accent) }
    LaunchedEffect(poster) {
        if (poster == null || accents.containsKey(poster)) return@LaunchedEffect
        color = colorOf(context, poster, accents, Palette.Accent, ::accentOf) ?: return@LaunchedEffect
    }
    return color
}

/** Works out a poster's color with [pick] and keeps it in [kept]; null when the poster can't be loaded. */
private suspend fun colorOf(
    context: android.content.Context, poster: String, kept: MutableMap<String, Color>, none: Color, pick: (Bitmap) -> Color,
): Color? {
    val request = ImageRequest.Builder(context).data(poster).size(64).allowHardware(false).build()
    val bitmap = runCatching {
        ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
    }.getOrNull() ?: return null
    return (withContext(Dispatchers.Default) { runCatching { pick(bitmap) }.getOrNull() } ?: none).also { kept[poster] = it }
}

/** The light each poster gives off in My List (see [rememberPosterLight]), kept like [accents]. */
private val lights = java.util.concurrent.ConcurrentHashMap<String, Color>()

/** A poster with no color of its own, or one that hasn't loaded, glows a soft moonlight white. */
internal val Moonlight = Color(0xFFC9D2E0)

/**
 * The color of a poster's light in My List: its progress line, ring and line of light. Unlike
 * [rememberShowAccent] it takes muted posters at their word (a sandy poster glows sand) instead of
 * falling back to the app's blue, so every light belongs to the poster it sits on.
 */
@Composable
internal fun rememberPosterLight(poster: String?): Color {
    val context = LocalContext.current
    var color by remember(poster) { mutableStateOf(poster?.let { lights[it] } ?: Moonlight) }
    LaunchedEffect(poster) {
        if (poster == null || lights.containsKey(poster)) return@LaunchedEffect
        color = colorOf(context, poster, lights, Moonlight, ::lightOf) ?: return@LaunchedEffect
    }
    return color
}

/**
 * The poster's main color as a light: the heaviest of 18 hues, weighted by how colorful and bright
 * its pixels are, then set to one brightness so every poster's light is as strong as the next.
 */
internal fun lightOf(bitmap: Bitmap): Color {
    val small = Bitmap.createScaledBitmap(bitmap, 40, 60, true)
    val bins = 18
    val weight = FloatArray(bins)
    val sum = Array(bins) { FloatArray(3) }
    val hsv = FloatArray(3)
    for (x in 0 until small.width) for (y in 0 until small.height) {
        val p = small.getPixel(x, y)
        android.graphics.Color.colorToHSV(p, hsv)
        if (hsv[1] < 0.18f || hsv[2] < 0.2f) continue
        val w = Math.pow(hsv[1].toDouble(), 1.3).toFloat() * Math.pow(hsv[2].toDouble(), 1.2).toFloat()
        val i = ((hsv[0] / 360f) * bins).toInt().coerceIn(0, bins - 1)
        weight[i] += w
        sum[i][0] += android.graphics.Color.red(p) * w
        sum[i][1] += android.graphics.Color.green(p) * w
        sum[i][2] += android.graphics.Color.blue(p) * w
    }
    val best = weight.indices.maxBy { weight[it] }
    val w = weight[best]
    // A black-and-white poster has a speck of color at most.
    if (w < small.width * small.height * 0.004f) return Moonlight
    val hsl = FloatArray(3)
    androidx.core.graphics.ColorUtils.RGBToHSL((sum[best][0] / w).toInt(), (sum[best][1] / w).toInt(), (sum[best][2] / w).toInt(), hsl)
    hsl[1] = hsl[1].coerceIn(0.55f, 0.95f)
    hsl[2] = hsl[2].coerceIn(0.56f, 0.66f)
    return Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
}

/**
 * Picks the poster's strongest hue: pixels are binned by hue (12 bins), each weighted by how lively
 * it is (saturation × brightness), and the heaviest bin's average wins. Too little color in the
 * picture: the app's blue.
 */
internal fun accentOf(bitmap: Bitmap): Color {
    val small = Bitmap.createScaledBitmap(bitmap, 24, 36, true)
    val bins = 12
    val weight = FloatArray(bins)
    val r = FloatArray(bins)
    val g = FloatArray(bins)
    val b = FloatArray(bins)
    var total = 0f
    val hsv = FloatArray(3)
    for (x in 0 until small.width) for (y in 0 until small.height) {
        val p = small.getPixel(x, y)
        android.graphics.Color.colorToHSV(p, hsv)
        val lively = hsv[1] * hsv[2]
        total += 1f
        if (hsv[1] < 0.25f || hsv[2] < 0.22f) continue
        val w = lively * lively
        val i = ((hsv[0] / 360f) * bins).toInt().coerceIn(0, bins - 1)
        weight[i] += w
        r[i] += android.graphics.Color.red(p) * w
        g[i] += android.graphics.Color.green(p) * w
        b[i] += android.graphics.Color.blue(p) * w
    }
    val best = weight.indices.maxByOrNull { weight[it] } ?: return Palette.Accent
    // At least a little of the poster must be colorful, or it's a black-and-white poster.
    if (weight[best] < total * 0.012f) return Palette.Accent
    val w = weight[best]
    android.graphics.Color.RGBToHSV((r[best] / w).toInt(), (g[best] / w).toInt(), (b[best] / w).toInt(), hsv)
    hsv[1] = hsv[1].coerceIn(0.45f, 0.82f)
    hsv[2] = hsv[2].coerceIn(0.82f, 0.96f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}
