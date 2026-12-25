package app.tvremote.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.tvremote.R
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.LinkStatus
import app.tvremote.devices.RoomVolume
import app.tvremote.ui.DeviceState
import app.tvremote.ui.GLOW_EDGE
import app.tvremote.ui.PadIcon
import app.tvremote.ui.Palette
import app.tvremote.ui.Tone
import app.tvremote.ui.appleTvStateNow
import app.tvremote.ui.brandWash
import app.tvremote.ui.nowNamed
import app.tvremote.ui.nowService
import app.tvremote.ui.padAppName
import app.tvremote.ui.padArt
import app.tvremote.ui.padIcon
import app.tvremote.ui.padLogo
import app.tvremote.ui.panelStateNow
import app.tvremote.ui.samsungStateNow
import app.tvremote.ui.smartStateNow
import kotlin.math.roundToInt

/**
 * The notification remote: the Remote tab in small. What it says ([State]), the touchpad's
 * picture, and the views. RemoteService posts it.
 */
object ShadeRemote {
    /** "Apple TV" and what it's doing. */
    data class Line(val device: String, val state: DeviceState)

    data class State(
        /** One line per device, in the words of the app's status chips. At most two. */
        val lines: List<Line>,
        /** What's on: a show, "Playing" beside the app's logo, an input, or why nothing is. */
        val title: String,
        val sub: String? = null,
        /** The app in front, for its color and logo. */
        val app: String? = null,
        val np: DeviceHub.NowPlaying? = null,
        val on: Boolean = false,
        val connecting: Boolean = false,
        val volume: RoomVolume? = null,
        /** Something plays and there's another room to move it to. */
        val canMove: Boolean = false,
    ) {
        /** One line for places that only take words. */
        val plain: String get() = if (np != null) listOfNotNull(title, sub).joinToString(" · ")
            else lines.joinToString(" · ") { "${it.device} ${it.state.text.replaceFirstChar(Char::lowercase)}" }.ifEmpty { title }
    }

    fun state(hub: DeviceHub, playing: DeviceHub.NowPlaying?): State {
        // Its place in the show isn't shown here, so moving along doesn't redraw anything.
        val np = playing?.copy(positionMs = null, positionAtMs = 0, durationMs = null)
        val smart = hub.smart
        val tv = if (!hub.hasTv) null else if (smart != null) smartStateNow(hub) else samsungStateNow(hub)
        val atv = if (hub.isSmart) null else appleTvStateNow(hub)
        val lines = listOfNotNull(
            tv?.let { Line(smart?.kindName ?: "TV", it) },
            panelStateNow(hub)?.let { Line(hub.tvPanel?.brand ?: "TV", it) },
            // Music on with the TV off: the Sonos is the one worth the room, like the app's chips.
            if (np?.isMusic == true) Line("Sonos", DeviceState(if (np.paused) Tone.BUSY else Tone.ON, if (np.paused) "Paused" else "Playing"))
            else atv?.let { Line("Apple TV", it) },
        ).takeLast(2)
        val front = if (hub.isSmart && tv?.tone == Tone.ON) padAppName(smart?.frontApp?.value) else null
        val words = words(np, front, panelStateNow(hub)?.takeIf { it.tone != Tone.ON } ?: tv ?: atv)
        val main = if (hub.isSmart) smart?.status?.value else hub.appleTv.status.value
        return State(
            lines, words.first, words.second, app = np?.app ?: front, np = np, on = hub.activeOn.value == true,
            connecting = main == LinkStatus.CONNECTING || (!hub.isSmart && hub.hasTv && hub.activeOn.value == null && main != LinkStatus.CONNECTED),
            volume = hub.roomVolume.value,
            canMove = np != null && !np.isMusic && hub.moves.targets().isNotEmpty(),
        )
    }

    /** The two lines at the bottom of the pad. [front]: the app a Roku, Google TV or Fire TV has open; [main]: the room's main device. */
    internal fun words(np: DeviceHub.NowPlaying?, front: String?, main: DeviceState?): Pair<String, String?> {
        if (np != null) {
            val doing = if (np.paused) "Paused" else "Playing"
            if (nowNamed(np)) {
                val what = listOfNotNull(np.subtitle?.ifBlank { null }, np.app?.ifBlank { null }?.takeIf { it != np.title })
                return np.title.orEmpty() to (if (np.paused) (listOf(doing) + what.takeLast(1)) else what).joinToString(" · ").ifEmpty { doing }
            }
            // The logo already names the app; without one its name is the title.
            val app = np.app?.ifBlank { null }
            return if (app == null || padLogo(nowService(app)) != null) doing to "on ${np.device}" else app to doing
        }
        if (front != null) return front to "On the TV"
        return when (main?.tone) {
            null -> "Nothing set up" to "Open the app to add a TV"
            Tone.ON -> if (main.detail != null) main.detail to "On the TV" else main.word to null
            Tone.IDLE, Tone.BUSY -> main.word to null
            Tone.ASLEEP, Tone.OFF -> "Off" to "Press power to start"
            Tone.PROBLEM -> main.word to "Open the app to see why"
        }
    }

    // ----------------------------------------------------------------------- the touchpad's picture

    private const val W = 268f
    private const val H = 146f
    const val ASPECT = W / H
    /** The logo's place: the left half, between the device lines and the title. */
    private const val LOGO_X = 15f
    private const val LOGO_W = 98f
    private const val LOGO_H = 34f
    private const val LOGO_MID = 73f

    /** What the picture shows: while this stays the same, it isn't drawn again. */
    fun pictureKey(s: State): Any? = if (s.np == null && s.app == null) null else listOf(s.app, s.np?.paused, s.np?.let { artKey(it) }, s.np?.artwork?.size)

    /** Which picture of what's on belongs in the pad, or null when only the app is known (its logo instead). */
    fun artKey(np: DeviceHub.NowPlaying): Any? = if (padArt(np) == null) null else listOf(np.wideArtUrl, np.artworkUrl, np.artwork?.size, np.title)

    /**
     * The picture behind the pad's arrows: [art] with the dark the words sit on, or the app's
     * color with its lit logo. Null with nothing on: the plain dark pad.
     */
    fun picture(context: Context, s: State, art: Bitmap?): Bitmap? {
        if (pictureKey(s) == null) return null
        // Its real size on the phone, but never so big that Android drops it.
        val density = context.resources.displayMetrics.density.coerceAtMost(3.5f)
        val bmp = Bitmap.createBitmap((W * density).roundToInt(), (H * density).roundToInt(), Bitmap.Config.ARGB_8888)
        val svc = nowService(s.app)
        val logo = padLogo(svc)
        val wantsArt = s.np != null && padArt(s.np) != null
        // Only for an app whose logo isn't built in: the icon its device sent.
        val icon = if (logo == null && !wantsArt) padIcon(s.np?.artwork) else null
        val paused = s.np?.paused == true
        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, Canvas(bmp.asImageBitmap()), Size(bmp.width.toFloat(), bmp.height.toFloat())) {
            brandWash(svc, icon?.edge, x = 0.24f, y = 0.45f)
            if (paused && art == null) drawRect(Color.Black.copy(alpha = 0.35f))
            if (art != null) {
                drawRect(Color(0xFF151518))
                fill(art.asImageBitmap(), alpha = if (paused) 0.55f else 1f, filter = if (paused) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.45f) }) else null)
                drawRect(Brush.horizontalGradient(0f to Palette.Background.copy(alpha = 0.82f), 0.45f to Palette.Background.copy(alpha = 0.33f), 1f to Palette.Background.copy(alpha = 0.6f)))
            } else if (!wantsArt) {
                val dim = if (paused) 0.6f else 1f
                if (logo != null) {
                    val k = minOf(LOGO_W / logo.w.value, LOGO_H / logo.h.value)
                    val w = logo.w.value * k
                    val h = logo.h.value * k
                    val edge = GLOW_EDGE.value * k
                    res(context, logo.glow)?.let { image(it, LOGO_X - edge, LOGO_MID - h / 2 - edge, w + edge * 2, h + edge * 2, dim, ColorFilter.tint(logo.glowColor)) }
                    res(context, logo.logo)?.let { image(it, LOGO_X, LOGO_MID - h / 2, w, h, 0.94f * dim) }
                } else if (icon != null) icon(icon, dim)
            }
        }
        return bmp
    }

    private fun DrawScope.icon(icon: PadIcon, dim: Float) {
        val ratio = (icon.image.width.toFloat() / icon.image.height).coerceIn(0.6f, 2.4f)
        val h = minOf(46f, LOGO_W / ratio)
        image(icon.image, LOGO_X, LOGO_MID - h / 2, h * ratio, h, dim)
    }

    private fun res(context: Context, id: Int): ImageBitmap? = BitmapFactory.decodeResource(context.resources, id)?.asImageBitmap()

    /** [i] at a place given in dp. */
    private fun DrawScope.image(i: ImageBitmap, x: Float, y: Float, w: Float, h: Float, alpha: Float, filter: ColorFilter? = null) = drawImage(
        i, dstOffset = IntOffset(x.dp.roundToPx(), y.dp.roundToPx()), dstSize = IntSize(w.dp.roundToPx(), h.dp.roundToPx()),
        alpha = alpha, colorFilter = filter, filterQuality = FilterQuality.High,
    )

    /** [i] over the whole pad, cut from its middle. */
    private fun DrawScope.fill(i: ImageBitmap, alpha: Float, filter: ColorFilter?) {
        val k = maxOf(size.width / i.width, size.height / i.height)
        val src = IntSize((size.width / k).toInt().coerceIn(1, i.width), (size.height / k).toInt().coerceIn(1, i.height))
        drawImage(
            i, srcOffset = IntOffset((i.width - src.width) / 2, (i.height - src.height) / 2), srcSize = src,
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = alpha, colorFilter = filter, filterQuality = FilterQuality.High,
        )
    }

    // ----------------------------------------------------------------------------------- the views

    private val WHITE = Palette.Text.toArgb()

    /** The closed notification: volume, mute, play, power. */
    fun small(context: Context, s: State): RemoteViews = RemoteViews(context.packageName, R.layout.notification_small).also { keys(it, s, R.id.n_mute) }

    /** The open one. */
    fun big(context: Context, s: State, picture: Bitmap?): RemoteViews = RemoteViews(context.packageName, R.layout.notification_big).also { v ->
        keys(v, s, R.id.n_mute, R.id.n_mute_wide)
        if (picture != null) v.setImageViewBitmap(R.id.n_picture, picture) else v.setImageViewResource(R.id.n_picture, android.R.color.transparent)
        listOf(R.id.n_line1, R.id.n_line2).forEachIndexed { i, id ->
            val line = s.lines.getOrNull(i)
            v.setViewVisibility(id, if (line == null) View.GONE else View.VISIBLE)
            if (line != null) v.setTextViewText(id, styled(line))
        }
        v.setTextViewText(R.id.n_title, s.title)
        v.setTextViewText(R.id.n_sub, s.sub.orEmpty())
        v.setViewVisibility(R.id.n_sub, if (s.sub == null) View.GONE else View.VISIBLE)
        v.setViewVisibility(R.id.n_move_cell, if (s.canMove) View.VISIBLE else View.GONE)
        v.setViewVisibility(R.id.n_mute_cell, if (s.canMove) View.VISIBLE else View.GONE)
        v.setViewVisibility(R.id.n_mute_wide_cell, if (s.canMove) View.GONE else View.VISIBLE)
    }

    private fun keys(v: RemoteViews, s: State, vararg mutes: Int) {
        val muted = s.volume?.muted == true
        v.setTextViewText(R.id.n_vol, if (muted) "MUTE" else s.volume?.level?.toString() ?: "VOL")
        for (id in mutes) {
            // A speaker that shows its state where the level is known; otherwise simply the mute key.
            v.setImageViewResource(id, if (s.volume != null && !muted) R.drawable.ic_vol_up else R.drawable.ic_mute)
            v.setInt(id, "setColorFilter", if (muted) Palette.Red.toArgb() else WHITE)
        }
        v.setImageViewResource(R.id.n_play, when (s.np?.paused) { null -> R.drawable.ic_play_pause; true -> R.drawable.ic_play; false -> R.drawable.ic_pause })
        // Green while it's on, so it's clear what a press will do.
        v.setInt(R.id.n_power, "setColorFilter", if (s.on) Palette.Green.toArgb() else WHITE)
        v.setContentDescription(R.id.n_power, if (s.on) "Turn off" else "Turn on")
    }

    /** "● Apple TV Asleep", the dot in the state's color. What app or input is on is the title's job. */
    private fun styled(line: Line): CharSequence {
        val st = line.state
        val sb = SpannableStringBuilder("●  ${line.device}  ")
        sb.setSpan(ForegroundColorSpan(st.color.toArgb()), 0, 1, 0)
        val from = sb.length
        sb.append(st.word)
        sb.setSpan(ForegroundColorSpan((if (st.tone == Tone.PROBLEM) Palette.Red else Color(0xFFC4C4CC)).toArgb()), from, sb.length, 0)
        return sb
    }
}
