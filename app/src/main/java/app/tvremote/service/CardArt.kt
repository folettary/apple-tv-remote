package app.tvremote.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import app.tvremote.devices.DeviceHub

/**
 * The picture behind the phone's media card, made at the card's own size so it's never stretched.
 * Android shrinks media pictures to 320 dp (about 840 px on a 1080 px phone) and the card is
 * about that wide and 2.4 times as wide as it is tall, so the picture is cut to exactly that.
 *
 * In order: the device's own picture if it's wide and sharp, TMDB's wide backdrop or episode
 * still, the device's picture from its address. A small or tall picture (a poster, an app icon)
 * becomes a soft wash of its colors instead of a stretched blur, and with no picture at all the
 * card gets a gradient in the app's color. The remote's touchpad below it asks for its own [aspect] (ShadeRemote).
 */
object CardArt {
    private const val ASPECT = 2.4f
    /** Narrower than this and the card would have to stretch it. */
    private const val SHARP_W = 640

    fun build(context: Context, np: DeviceHub.NowPlaying, aspect: Float = ASPECT): Bitmap {
        val w = (320 * context.resources.displayMetrics.density).toInt().coerceIn(480, 1280)
        val h = (w / aspect).toInt()
        var fallback: Bitmap? = null
        fun consider(load: (Int) -> Bitmap?): Bitmap? {
            val b = runCatching { load(w) }.getOrNull() ?: return null
            if (b.width >= SHARP_W && b.width >= b.height * 1.2f) return crop(b, w, h)
            if (fallback == null) fallback = b
            return null
        }
        np.artwork?.let { bytes -> consider { decode(bytes, it) } }?.let { return it }
        np.wideArtUrl?.let { url -> consider { fetch(url, it) } }?.let { return it }
        np.artworkUrl?.let { url -> consider { fetch(url, it) } }?.let { return it }
        return fallback?.let { wash(it, w, h) } ?: gradient(np.app, w, h)
    }

    /** Decodes no bigger than needed: at least [minW] wide where the picture has it. */
    private fun decode(bytes: ByteArray, minW: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= minW) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun fetch(url: String, minW: Int): Bitmap? {
        val c = java.net.URL(url).openConnection().apply { connectTimeout = 6000; readTimeout = 8000 }
        val bytes = c.getInputStream().use { it.readBytes() }
        return decode(bytes, minW)
    }

    /** Fills [w]×[h], cut from the middle (a little above center, where faces usually are). */
    private fun crop(src: Bitmap, w: Int, h: Int): Bitmap {
        val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val cw = (w / scale).toInt().coerceAtMost(src.width)
        val ch = (h / scale).toInt().coerceAtMost(src.height)
        val left = (src.width - cw) / 2
        val top = ((src.height - ch) * 0.4f).toInt()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, Rect(left, top, left + cw, top + ch), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    /** A small or tall picture as a soft wash of its own colors: deliberate, not a stretched blur. */
    private fun wash(src: Bitmap, w: Int, h: Int): Bitmap {
        val tiny = Bitmap.createScaledBitmap(src, 12, 5, true)
        val out = Bitmap.createScaledBitmap(tiny, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawColor(Color.argb(90, 0, 0, 0))
        return out
    }

    /** No picture at all: a dark gradient in the app's color. */
    private fun gradient(app: String?, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), appColor(app), Color.rgb(14, 14, 20), Shader.TileMode.CLAMP)
        }
        Canvas(out).drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        return out
    }

    /** Each app's color, a little darkened so white text reads on it. */
    internal fun appColor(app: String?): Int {
        val a = app?.lowercase().orEmpty()
        return when {
            "netflix" in a -> Color.rgb(122, 14, 20)
            "disney" in a -> Color.rgb(16, 42, 110)
            "hbo" in a || a == "max" -> Color.rgb(52, 26, 110)
            "prime" in a || "amazon" in a -> Color.rgb(10, 62, 110)
            "hulu" in a -> Color.rgb(14, 92, 52)
            "peacock" in a -> Color.rgb(40, 40, 52)
            "paramount" in a -> Color.rgb(10, 44, 120)
            "youtube" in a -> Color.rgb(120, 16, 16)
            "apple" in a -> Color.rgb(48, 48, 56)
            else -> Color.rgb(36, 44, 70)
        }
    }
}
