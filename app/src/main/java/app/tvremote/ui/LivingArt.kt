package app.tvremote.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Seconds of drift for the art in the pad: it only counts up while [running], so pausing freezes
 * the picture where it is and Play carries on from there. Stays at 0 with Remove animations on.
 */
@Composable
internal fun rememberDrift(running: Boolean): FloatState {
    val motionOn = rememberMotionOn()
    val drift = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running && motionOn) {
        if (!(running && motionOn)) return@LaunchedEffect
        var last = -1L
        while (true) {
            withFrameMillis { now ->
                if (last >= 0) drift.floatValue += (now - last).coerceAtMost(100) / 1000f
                last = now
            }
        }
    }
    return drift
}

/**
 * The art slowly drifting and zooming across the pad, like the Apple TV's screensaver, and
 * losing some color when [saturation] drops (paused). Only the drawing moves: the layout and
 * every touch stay put.
 */
internal fun Modifier.livingArt(drift: FloatState, saturation: Float): Modifier = graphicsLayer {
    val t = drift.floatValue
    val tau = 2f * PI.toFloat()
    // Never below 1.08 zoomed, so the 10dp wander never shows an edge.
    val s = 1.12f + 0.04f * sin(t * tau / 23f)
    scaleX = s
    scaleY = s
    translationX = 10.dp.toPx() * sin(t * tau / 31f)
    translationY = 8.dp.toPx() * (cos(t * tau / 27f) - 1f) / 2f
    renderEffect = if (Build.VERSION.SDK_INT >= 31 && saturation < 0.995f) {
        val m = android.graphics.ColorMatrix().apply { setSaturation(saturation) }
        android.graphics.RenderEffect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(m)).asComposeRenderEffect()
    } else {
        null
    }
}

/**
 * Two colors from the art (its upper-left and lower-right), brightened enough to glow on the
 * dark page around the pad. Null until the picture has loaded, or when there is none.
 */
@Composable
internal fun rememberArtGlow(art: Any?): List<Color>? {
    val context = LocalContext.current
    var colors by remember(art) { mutableStateOf<List<Color>?>(null) }
    LaunchedEffect(art) {
        if (art == null) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(art).size(48).allowHardware(false).build()
        val bitmap = runCatching {
            ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
        }.getOrNull() ?: return@LaunchedEffect
        colors = withContext(Dispatchers.Default) { glowColors(bitmap) }
    }
    return colors
}

internal fun glowColors(bitmap: Bitmap): List<Color> {
    val small = Bitmap.createScaledBitmap(bitmap, 12, 12, true)
    fun average(cells: List<Pair<Int, Int>>): Color {
        var r = 0f; var g = 0f; var b = 0f; var weight = 0f
        for ((x, y) in cells) {
            val p = small.getPixel(x, y)
            val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(p, it) }
            // Lively pixels count more than greys and near-blacks.
            val w = 0.15f + hsv[1] * hsv[2]
            r += android.graphics.Color.red(p) * w; g += android.graphics.Color.green(p) * w; b += android.graphics.Color.blue(p) * w
            weight += w
        }
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV((r / weight).toInt(), (g / weight).toInt(), (b / weight).toInt(), hsv)
        hsv[1] = hsv[1].coerceIn(0.35f, 0.9f)
        hsv[2] = hsv[2].coerceIn(0.65f, 1f)
        return Color(android.graphics.Color.HSVToColor(hsv))
    }
    val all = (0 until 12).flatMap { x -> (0 until 12).map { y -> x to y } }
    return listOf(average(all.filter { (x, y) -> x + y < 11 }), average(all.filter { (x, y) -> x + y > 11 }))
}
