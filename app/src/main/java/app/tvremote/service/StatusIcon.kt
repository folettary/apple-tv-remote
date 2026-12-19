package app.tvremote.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import app.tvremote.R

/**
 * The status bar icon: the state (a house when nothing's on, a TV when it is). While a TV is
 * on, the room's letter sits in a cut-out badge at the bottom right, like an app badge. Drawn on the fly as a
 * white-only bitmap, since Android only takes one small icon.
 */
object StatusIcon {
    /** [tv]: a TV is on. Only those show the room: with everything off, the room says nothing. */
    enum class State(val res: Int, val tv: Boolean) {
        CANT_REACH(R.drawable.ic_house_x, false),
        CONNECTING(R.drawable.ic_house_dots, false),
        READY(R.drawable.ic_house_check, false),
        TV_ON(R.drawable.ic_tv_on, true),
        PLAYING(R.drawable.ic_tv_play, true),
        PAUSED(R.drawable.ic_tv_pause, true),
    }

    /**
     * The room's badge: its first letter, or two letters ("Be", "Ba") when another room in the
     * list starts with the same letter. Null with only one room: there's nothing to tell apart.
     */
    fun badge(room: String, rooms: List<String>): String? {
        val others = rooms.filter { !it.equals(room, ignoreCase = true) }
        if (others.isEmpty()) return null
        val name = room.trim().filter { it.isLetterOrDigit() }
        if (name.isEmpty()) return null
        val one = name.first().uppercaseChar()
        val clash = others.any { o -> o.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar() == one }
        return if (clash && name.length > 1) "$one${name[1].lowercaseChar()}" else one.toString()
    }

    private val cache = java.util.concurrent.ConcurrentHashMap<Pair<State, String>, IconCompat>()

    fun icon(context: Context, state: State, badge: String?): IconCompat {
        if (badge == null || !state.tv) return IconCompat.createWithResource(context, state.res)
        return synchronized(cache) {
            cache.getOrPut(state to badge) { IconCompat.createWithBitmap(draw(context, state, badge)) }
        }
    }

    private fun draw(context: Context, state: State, badge: String): Bitmap {
        val px = (24 * context.resources.displayMetrics.density).toInt().coerceAtLeast(24)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // The state icon, shrunk to leave the corner for the badge.
        val icon = px * 0.78f
        ContextCompat.getDrawable(context, state.res)?.mutate()?.let {
            it.setBounds(0, 0, icon.toInt(), icon.toInt())
            it.draw(canvas)
        }
        // Cut the corner out so the letter doesn't touch the icon's lines.
        val r = px * (if (badge.length > 1) 0.30f else 0.25f)
        val cx = px - r
        val cy = px - r
        val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        canvas.drawCircle(cx, cy, r + px * 0.04f, clear)
        // The letter, white and bold.
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = px * (if (badge.length > 1) 0.36f else 0.44f)
        }
        val fm = text.fontMetrics
        canvas.drawText(badge, cx, cy - (fm.ascent + fm.descent) / 2f, text)
        return bmp
    }
}
