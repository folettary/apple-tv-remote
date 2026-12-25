package app.tvremote.service

import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.tvremote.R
import app.tvremote.StartingPadApp
import app.tvremote.TvRemoteApp
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.RoomVolume
import app.tvremote.ui.DeviceState
import app.tvremote.ui.MainActivity
import app.tvremote.ui.Tone
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The notification remote in the look of the app (Ryan, Dec 24: "Mini remote"). Android gives the
 * open one as little as 252 dp and the closed one 48, and on his phone it's 268 dp wide.
 * SHADE_SHOTS=folder saves pictures of it, SHADE_ART=file fills the pad with that picture.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w385dp-h834dp-xxhdpi", application = StartingPadApp::class)
class ShadeRemoteTest {
    private val app get() = ApplicationProvider.getApplicationContext<TvRemoteApp>()
    private val dp get() = app.resources.displayMetrics.density

    private fun on(detail: String? = null) = DeviceState(Tone.ON, "On", detail)
    private val both = listOf(ShadeRemote.Line("TV", on("Apple TV")), ShadeRemote.Line("Apple TV", on("Netflix")))
    private fun np(app: String?, title: String? = null, subtitle: String? = null, paused: Boolean = false, wide: String? = null, device: String = "Apple TV") =
        DeviceHub.NowPlaying(device, paused, app = app, title = title, subtitle = subtitle, wideArtUrl = wide)

    private fun playing(n: DeviceHub.NowPlaying, lines: List<ShadeRemote.Line> = both, volume: RoomVolume? = RoomVolume(36), canMove: Boolean = true) =
        ShadeRemote.words(n, null, null).let { ShadeRemote.State(lines, it.first, it.second, n.app, n, on = true, volume = volume, canMove = canMove) }

    private val off get() = DeviceState(Tone.ASLEEP, "Standby").let { st ->
        ShadeRemote.words(null, null, st).let { ShadeRemote.State(listOf(ShadeRemote.Line("TV", st), ShadeRemote.Line("Apple TV", DeviceState(Tone.ASLEEP, "Asleep"))), it.first, it.second) }
    }

    private val states: Map<String, ShadeRemote.State> get() = mapOf(
        "netflix" to playing(np("Netflix")),
        "show" to playing(np("Apple TV+", "Severance", "S2 E4", wide = "x")),
        "paused" to playing(np("Apple TV+", "Severance", "S2 E4", paused = true, wide = "x"), volume = RoomVolume(36, muted = true)),
        "long" to playing(np("Paramount+", "The Lord of the Rings: The Return of the King", "Extended Edition", wide = "x"), canMove = false),
        "off" to off,
        "atv gone" to off.copy(lines = listOf(ShadeRemote.Line("TV", on("HDMI 2")), ShadeRemote.Line("Apple TV", DeviceState(Tone.PROBLEM, "Can't reach"))), title = "HDMI 2", sub = "On the TV", on = true),
        "problem" to DeviceState(Tone.PROBLEM, "Can't reach").let { st -> ShadeRemote.words(null, null, st).let { ShadeRemote.State(listOf(ShadeRemote.Line("Fire TV", st)), it.first, it.second) } },
        "roku" to playing(np("Peacock", device = "Roku"), listOf(ShadeRemote.Line("Roku TV", on("Peacock"))), volume = null),
        "unknown" to playing(np("Crunchyroll", device = "Roku"), listOf(ShadeRemote.Line("Roku", on("Crunchyroll")), ShadeRemote.Line("LG", on())), volume = null, canMove = false),
        "disney" to playing(np("Disney+", device = "Fire TV", paused = true), listOf(ShadeRemote.Line("Fire TV", on("Disney+")))),
        "youtubetv" to playing(np("YouTube TV")),
    )

    private val art: Bitmap by lazy {
        System.getenv("SHADE_ART")?.let { BitmapFactory.decodeFile(it) }
            ?: Bitmap.createBitmap(840, 458, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF7FA0B0.toInt()) }
    }

    private fun lay(v: RemoteViews, width: Int = 268): View {
        val host = FrameLayout(app)
        val view = v.apply(app, host)
        host.addView(view)
        host.measure(View.MeasureSpec.makeMeasureSpec((width * dp).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        host.layout(0, 0, host.measuredWidth, host.measuredHeight)
        return host
    }

    private fun big(s: ShadeRemote.State) = ShadeRemote.big(app, s, ShadeRemote.picture(app, s, art.takeIf { s.np?.let { n -> ShadeRemote.artKey(n) } != null }))

    private fun shot(name: String, view: View) {
        val dir = System.getenv("SHADE_SHOTS")?.let { File(it) } ?: return
        dir.mkdirs()
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        Canvas(bmp).also { it.drawColor(0xFF1D1D22.toInt()); view.draw(it) }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun View.box(): android.graphics.Rect = android.graphics.Rect(0, 0, width, height).also { r ->
        var v: View = this
        while (v.parent is View) { r.offset(v.left, v.top); v = v.parent as View }
    }

    /** Visible, with everything around it (isShown needs a window). */
    private val View.seen: Boolean get() = visibility == View.VISIBLE && (parent as? View)?.seen != false

    private val arrows = listOf(R.id.n_up, R.id.n_down, R.id.n_left, R.id.n_right, R.id.n_select)
    private val keys = listOf(R.id.n_back, R.id.n_home, R.id.n_power, R.id.n_open, R.id.n_play, R.id.n_mute, R.id.n_mute_wide, R.id.n_move, R.id.n_vol_up, R.id.n_vol_down)
    private fun name(id: Int) = app.resources.getResourceEntryName(id)

    /** Fits what Android allows, and every key can be pressed: big enough, and no two share a place. */
    private fun check(tag: String, host: View) {
        val high = host.height / dp
        assertTrue("$tag is $high dp tall", high <= 252f)
        val shown = (arrows + keys).mapNotNull { id -> host.findViewById<View>(id)?.takeIf { it.seen }?.let { id to it.box() } }
        assertEquals("$tag: keys", 14, shown.size + if (shown.any { it.first == R.id.n_move }) 0 else 1)
        shown.forEach { (id, b) -> assertTrue("$tag: ${name(id)} is ${b.width() / dp} x ${b.height() / dp}", b.width() >= 37 * dp && b.height() >= 38 * dp && b.left >= 0 && b.right <= host.width) }
        for ((i, a) in shown.withIndex()) for (b in shown.drop(i + 1)) {
            assertTrue("$tag: ${name(a.first)} over ${name(b.first)}", !android.graphics.Rect.intersects(a.second, b.second))
        }
        // The words stay in their half, and the title clear of the device lines.
        val words = listOf(R.id.n_line1, R.id.n_line2, R.id.n_title, R.id.n_sub).map { host.findViewById<TextView>(it) }.filter { it.seen }.map { it.box() }
        for ((a, b) in words.zipWithNext()) assertTrue("$tag: words overlap", a.bottom <= b.top)
        val pad = host.findViewById<View>(R.id.n_picture).box()
        words.forEach { assertTrue("$tag: words out of the pad", it.bottom <= pad.bottom - 8 * dp) }
        for (id in arrows) {
            val circle = host.findViewById<View>(id).box().apply { inset((8 * dp).toInt(), (8 * dp).toInt()) }
            words.forEach { assertTrue("$tag: words under ${name(id)}", !android.graphics.Rect.intersects(it, circle)) }
        }
    }

    @Test fun everyStateFits() {
        for ((name, s) in states) {
            lay(big(s)).also { check(name, it); shot("big-$name", it) }
            lay(ShadeRemote.small(app, s)).also { assertTrue("$name closed", it.height <= 48 * dp); shot("small-$name", it) }
        }
    }

    @Test @Config(fontScale = 1.3f) fun largeTextFits() {
        for ((name, s) in states) lay(big(s)).also { check("$name, large text", it); shot("large-$name", it) }
    }

    @Test fun narrowAndWidePhonesFit() {
        for (w in listOf(243, 300, 340)) lay(big(states.getValue("show")), w).also { check("$w dp", it); shot("w$w", it) }
    }

    @Test fun wordsSayWhatsOn() {
        fun words(n: DeviceHub.NowPlaying) = ShadeRemote.words(n, null, null)
        assertEquals("Severance" to "S2 E4 · Apple TV+", words(np("Apple TV+", "Severance", "S2 E4")))
        assertEquals("Severance" to "Paused · Apple TV+", words(np("Apple TV+", "Severance", "S2 E4", paused = true)))
        assertEquals("A movie has no episode", "Dune" to "HBO Max", words(np("HBO Max", "Dune")))
        assertEquals("The logo says Netflix", "Playing" to "on Apple TV", words(np("Netflix")))
        assertEquals("No logo built in: its name", "Crunchyroll" to "Paused", words(np("Crunchyroll", paused = true)))
        assertEquals("Netflix" to "On the TV", ShadeRemote.words(null, "Netflix", on("Netflix")))
        assertEquals("HDMI 2" to "On the TV", ShadeRemote.words(null, null, on("HDMI 2")))
        assertEquals("Off" to "Press power to start", ShadeRemote.words(null, null, DeviceState(Tone.OFF, "Off")))
        assertEquals("Connecting…" to null, ShadeRemote.words(null, null, DeviceState(Tone.BUSY, "Connecting…")))
        assertEquals("Can't reach" to "Open the app to see why", ShadeRemote.words(null, null, DeviceState(Tone.PROBLEM, "Can't reach")))
    }

    @Test fun volumeKeySaysWhatIsKnown() {
        fun label(v: RoomVolume?) = lay(ShadeRemote.small(app, off.copy(volume = v))).findViewById<TextView>(R.id.n_vol).text.toString()
        assertEquals("VOL", label(null))
        assertEquals("36", label(RoomVolume(36)))
        assertEquals("MUTE", label(RoomVolume(36, muted = true)))
    }

    @Test fun thePictureIsOnlyRedrawnWhenItChanges() {
        val s = states.getValue("show")
        assertEquals(ShadeRemote.pictureKey(s), ShadeRemote.pictureKey(s.copy(volume = RoomVolume(37))))
        assertTrue(ShadeRemote.pictureKey(s) != ShadeRemote.pictureKey(s.copy(np = s.np!!.copy(paused = true))))
        assertNull("Nothing on: the plain pad", ShadeRemote.picture(app, off, null))
        // Android drops a notification's views over 5 MB.
        assertTrue(ShadeRemote.picture(app, s, art)!!.byteCount < 4_000_000)
    }

    /** The notification the service really posts: every key sends its own press. */
    @Test fun everyKeyIsWired() {
        val service = Robolectric.buildService(RemoteService::class.java).create()
        try {
            val n: Notification = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(RemoteService.NOTIFICATION_ID)
                ?: shadowOf(service.get()).lastForegroundNotification
            fun sends(v: RemoteViews, vararg want: Pair<Int, String>) {
                val host = lay(v)
                for ((id, action) in want) {
                    shadowOf(app).clearBroadcastIntents()
                    assertNotNull(name(id), host.findViewById<View>(id))
                    host.findViewById<View>(id).performClick()
                    shadowOf(android.os.Looper.getMainLooper()).idle()
                    assertEquals(name(id), action, shadowOf(app).broadcastIntents.lastOrNull()?.action)
                }
            }
            sends(
                n.bigContentView, R.id.n_up to ActionReceiver.UP, R.id.n_down to ActionReceiver.DOWN, R.id.n_left to ActionReceiver.LEFT,
                R.id.n_right to ActionReceiver.RIGHT, R.id.n_select to ActionReceiver.SELECT, R.id.n_back to ActionReceiver.BACK, R.id.n_home to ActionReceiver.HOME,
                R.id.n_power to ActionReceiver.POWER_TOGGLE, R.id.n_play to ActionReceiver.PLAY_PAUSE, R.id.n_mute to ActionReceiver.MUTE,
                R.id.n_mute_wide to ActionReceiver.MUTE, R.id.n_vol_up to ActionReceiver.VOL_UP, R.id.n_vol_down to ActionReceiver.VOL_DOWN,
            )
            sends(
                n.contentView, R.id.n_vol_up to ActionReceiver.VOL_UP, R.id.n_vol_down to ActionReceiver.VOL_DOWN, R.id.n_mute to ActionReceiver.MUTE,
                R.id.n_play to ActionReceiver.PLAY_PAUSE, R.id.n_power to ActionReceiver.POWER_TOGGLE,
            )
            val host = lay(n.bigContentView)
            for (id in listOf(R.id.n_open, R.id.n_move)) {
                while (shadowOf(app).nextStartedActivity != null) Unit
                host.findViewById<View>(id).performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val i = shadowOf(app).nextStartedActivity
                assertNotNull(name(id), i)
                assertEquals(name(id), id == R.id.n_move, i.getBooleanExtra(MainActivity.EXTRA_MOVE, false))
            }
            assertNull("No plain system buttons", n.actions)
        } finally {
            service.destroy()
        }
    }
}
