package app.tvremote.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import app.tvremote.R
import app.tvremote.core.search.StreamingService

/**
 * An app's own logo for the touchpad: the full name with nothing behind it, white with its
 * colored parts kept, and the same shape blurred ([glow], drawn in [glowColor]) so the pad looks
 * lit by it. [w] and [h] are its size on a full pad. The blur is baked in: Android only blurs
 * live from version 12.
 */
internal class PadLogo(
    @DrawableRes val logo: Int,
    @DrawableRes val glow: Int,
    val w: Dp,
    val h: Dp,
    val glowColor: Color,
)

/** The blurred logo's picture reaches this far past the logo on every side. */
internal val GLOW_EDGE = 48.dp

private val PAD_LOGOS = mapOf(
    "netflix" to PadLogo(R.drawable.pad_logo_netflix, R.drawable.pad_glow_netflix, 196.dp, 53.dp, Color(0xFFE50914)),
    "hbo" to PadLogo(R.drawable.pad_logo_hbo, R.drawable.pad_glow_hbo, 212.dp, 37.dp, Color(0xFF3A22E8)),
    "apple" to PadLogo(R.drawable.pad_logo_apple, R.drawable.pad_glow_apple, 122.dp, 61.dp, Color(0xFFD8D8E4)),
    "disney" to PadLogo(R.drawable.pad_logo_disney, R.drawable.pad_glow_disney, 158.dp, 87.dp, Color(0xFF0E4FC4)),
    "paramount" to PadLogo(R.drawable.pad_logo_paramount, R.drawable.pad_glow_paramount, 204.dp, 48.dp, Color(0xFF0064FF)),
    "peacock" to PadLogo(R.drawable.pad_logo_peacock, R.drawable.pad_glow_peacock, 190.dp, 59.dp, Color(0xFFB98CFF)),
    "prime" to PadLogo(R.drawable.pad_logo_prime, R.drawable.pad_glow_prime, 176.dp, 56.dp, Color(0xFF00A8E1)),
    "youtubetv" to PadLogo(R.drawable.pad_logo_youtubetv, R.drawable.pad_glow_youtubetv, 214.dp, 40.dp, Color(0xFFFF0000)),
    "youtube" to PadLogo(R.drawable.pad_logo_youtube, R.drawable.pad_glow_youtube, 176.dp, 40.dp, Color(0xFFFF0000)),
    "hulu" to PadLogo(R.drawable.pad_logo_hulu, R.drawable.pad_glow_hulu, 138.dp, 46.dp, Color(0xFF1CE783)),
)

/** Where [PadLitLogo] puts a logo on a whole pad [w] by [h] dp (no TV arrows, nothing in the corner), in dp. */
internal fun padLogoSpot(logo: PadLogo, w: Float, h: Float): androidx.compose.ui.geometry.Rect {
    val zone = h / 2 - 38f
    val s = minOf(1f, zone / 107f, (w - 32f) / logo.w.value).coerceAtLeast(0.15f)
    val size = androidx.compose.ui.geometry.Size(logo.w.value * s, logo.h.value * s)
    return androidx.compose.ui.geometry.Rect(Offset(w / 2 - size.width / 2, zone / 2 + 4f - size.height / 2), size)
}

internal fun padLogo(svc: StreamingService?): PadLogo? = svc?.let { PAD_LOGOS[it.apiId] }

/** The color an app washes the pad with. Black brands get one of their own (grey looked unfinished). */
internal fun washColor(svc: StreamingService?): Color = when (svc?.apiId) {
    null -> Palette.SurfaceHighest
    "hbo" -> Color(0xFF3A22E8)
    "apple" -> Color(0xFF8E8E9A)
    "disney" -> Color(0xFF0E4FC4)
    else -> runCatching { Color(android.graphics.Color.parseColor(svc.colorHex)) }.getOrNull()?.takeIf { it != Color.Black } ?: Palette.SurfaceHighest
}

/** Peacock's feather colors, spread softly across the top of the pad. */
internal fun DrawScope.peacockWash() {
    drawRect(Color(0xFF151518))
    // A soft oval of [c], centered at ([x], [y]) and reaching ([rx], [ry]), all as parts of the pad.
    fun spot(c: Color, alpha: Float, x: Float, y: Float, rx: Float, ry: Float) {
        val center = Offset(size.width * x, size.height * y)
        val r = size.width * rx
        withTransform({ scale(1f, size.height * ry / r, center) }) {
            drawCircle(Brush.radialGradient(listOf(c.copy(alpha = alpha), Color.Transparent), center = center, radius = r), radius = r, center = center)
        }
    }
    spot(Color(0xFF0A8FD8), 0.40f, 0.96f, 0.60f, 0.60f, 0.60f)
    spot(Color(0xFF5A4FCF), 0.67f, 0.82f, 0.20f, 0.70f, 0.80f)
    spot(Color(0xFFEE3A43), 0.40f, 0.50f, 0.08f, 0.60f, 0.70f)
    spot(Color(0xFFF7B500), 0.33f, 0.18f, 0.18f, 0.60f, 0.70f)
}

/** A device's own app icon (a Roku channel's), with the color of its edge for the pad to melt it into. */
internal class PadIcon(val image: ImageBitmap, val edge: Color)

internal fun padIcon(bytes: ByteArray?): PadIcon? {
    val bmp = bytes?.let { runCatching { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } ?: return null
    if (bmp.width < 8 || bmp.height < 8) return null
    val rim = ArrayList<Int>()
    fun take(x: Int, y: Int) { bmp.getPixel(x, y).let { if (android.graphics.Color.alpha(it) >= 128) rim += it } }
    for (i in 0 until 40) {
        val x = i * (bmp.width - 1) / 39
        val y = i * (bmp.height - 1) / 39
        take(x, 2); take(x, bmp.height - 3); take(2, y); take(bmp.width - 3, y)
    }
    // A see-through edge has no color to melt into: the quiet grey.
    if (rim.size < 40) return PadIcon(meltedEdges(bmp, null).asImageBitmap(), Palette.SurfaceHighest)
    fun mean(part: (Int) -> Int) = rim.sumOf { part(it) } / rim.size
    val edge = android.graphics.Color.rgb(mean(android.graphics.Color::red), mean(android.graphics.Color::green), mean(android.graphics.Color::blue))
    // One flat color all around: that's only the tile behind the logo, so it goes and the logo stays.
    val flat = rim.count { colorGap(it, edge) < 28f } >= rim.size * 0.9f
    // A white tile would light the pad up like a lamp: it glows a soft grey instead.
    val bright = Color(edge).luminance() > 0.6f
    return PadIcon(meltedEdges(bmp, edge.takeIf { flat }).asImageBitmap(), if (bright) Color(0xFF8E8E9A) else Color(edge))
}

/** How different two colors look, 0 to about 440. */
private fun colorGap(a: Int, b: Int): Float {
    val r = (a shr 16 and 0xFF) - (b shr 16 and 0xFF)
    val g = (a shr 8 and 0xFF) - (b shr 8 and 0xFF)
    val bl = (a and 0xFF) - (b and 0xFF)
    return kotlin.math.sqrt((r * r + g * g + bl * bl).toFloat())
}

/**
 * Fades a picture out toward all four edges, so its square disappears into what's behind it.
 * With a [tile] color, everything in that color goes too, leaving only the logo drawn on it.
 */
private fun meltedEdges(src: android.graphics.Bitmap, tile: Int?): android.graphics.Bitmap {
    val w = src.width
    val h = src.height
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    // 0 at the very edge to 1 a sixth of the way in, easing at both ends (sooner when the tile goes anyway).
    fun ramp(i: Int, n: Int): Float {
        val t = (minOf(i, n - 1 - i) / (n * (if (tile != null) 0.04f else 0.16f))).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }
    val across = FloatArray(w) { ramp(it, w) }
    for (y in 0 until h) {
        val down = ramp(y, h)
        for (x in 0 until w) {
            val p = px[y * w + x]
            val keep = if (tile == null) 1f else ((colorGap(p, tile) - 20f) / 70f).coerceIn(0f, 1f)
            px[y * w + x] = (((p ushr 24) * down * across[x] * keep).toInt() shl 24) or (p and 0xFFFFFF)
        }
    }
    return android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888)
}

/**
 * Which app is on, when that's all the pad knows: its logo lit into the pad, between the top
 * edge and the ring. An app without a logo here shows the icon its device sent ([icon]) with the
 * edges melted into the pad, and one with only a name shows the name as its logo.
 *
 * Draw it over the pad's dark fade, so the fade doesn't grey it. [reserveTop] is the room the TV
 * pad's small arrows take at the top left (the logo moves beside them), and [clearEnd] keeps the
 * top right corner free (Starting's ✕). [centered] puts it in the middle, where there's no ring.
 */
@Composable
internal fun BoxScope.PadLitLogo(
    app: String?, svc: StreamingService?, touch: Float, tag: String,
    icon: PadIcon? = null, reserveTop: Dp = 0.dp, clearEnd: Dp = 0.dp, centered: Boolean = false,
) {
    val logo = padLogo(svc)
    if (logo == null && icon == null && app.isNullOrBlank()) return
    BoxWithConstraints(Modifier.matchParentSize().graphicsLayer { alpha = 1f - 0.6f * touch }) {
        val beside = reserveTop > 0.dp
        // The room it has: above the ring, or to the right of the small arrows.
        val zone = if (centered) maxHeight else if (beside) reserveTop else maxHeight / 2 - 38.dp
        val left = if (beside) reserveTop + 8.dp else 16.dp
        val right = max(16.dp, clearEnd)
        // Without the arrows it stays in the pad's middle, so both sides give up the same room.
        val width = if (beside) maxWidth - left - right else maxWidth - max(left, right) * 2
        val centerX = if (beside) left + width / 2 else maxWidth / 2
        val centerY = zone / 2 + (if (centered) 0.dp else if (beside) 6.dp else 4.dp)
        fun at(w: Dp, h: Dp) = Modifier.offset(centerX - w / 2, centerY - h / 2)
        when {
            logo != null -> {
                val s = minOf(1f, zone / 107.dp, width / logo.w).coerceAtLeast(0.15f)
                val w = logo.w * s
                val h = logo.h * s
                val edge = GLOW_EDGE * s
                // A wide soft light, then the logo's own shape glowing, then the logo.
                SoftLight(logo.glowColor, at(w * 1.7f, h * 3.2f).size(w * 1.7f, h * 3.2f))
                Image(
                    painterResource(logo.glow), null, contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(logo.glowColor),
                    modifier = at(w + edge * 2, h + edge * 2).requiredSize(w + edge * 2, h + edge * 2),
                )
                Image(
                    painterResource(logo.logo), svc?.displayName, contentScale = ContentScale.FillBounds, alpha = 0.94f,
                    modifier = at(w, h).size(w, h).testTag(tag),
                )
            }
            icon != null -> {
                // Channel icons are wider than tall: shown whole, never cropped to a square.
                val ratio = (icon.image.width.toFloat() / icon.image.height).coerceIn(0.6f, 2.4f)
                var h = min(zone - 14.dp, 96.dp)
                var w = h * ratio
                if (w > width) { w = width; h = w / ratio }
                SoftLight(icon.edge, at(w * 1.6f, h * 2f).size(w * 1.6f, h * 2f))
                Image(
                    icon.image, app, contentScale = ContentScale.Fit,
                    modifier = at(w, h).size(w, h).testTag(tag),
                )
            }
            else -> Box(at(width, 60.dp).size(width, 60.dp), contentAlignment = Alignment.Center) {
                // As big as the name allows, in dp like the logos: it's a picture, so large text doesn't grow it.
                val name = app.orEmpty()
                val big = with(LocalDensity.current) { (width / (0.62f * name.length.coerceAtLeast(1))).coerceIn(16.dp, 36.dp).toSp() }
                FitText(
                    name, color = Color.White.copy(alpha = 0.85f), fontSize = big,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.ExtraBold, lineHeight = TextUnit.Unspecified,
                        shadow = Shadow(Color.White.copy(alpha = 0.4f), blurRadius = 60f),
                    ),
                    modifier = Modifier.testTag(tag),
                )
            }
        }
    }
}

/** A soft oval of light filling its box, brightest in the middle. */
@Composable
private fun SoftLight(color: Color, modifier: Modifier) = Box(
    modifier.drawBehind {
        withTransform({ scale(1f, size.height / size.width, center) }) {
            val r = size.width / 2f
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.4f), Color.Transparent), center = center, radius = r), radius = r)
        }
    },
)
