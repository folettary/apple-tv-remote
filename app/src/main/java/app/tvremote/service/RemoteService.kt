package app.tvremote.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.tvremote.R
import app.tvremote.TvRemoteApp
import app.tvremote.devices.LinkStatus
import app.tvremote.ui.QuickRemoteActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import app.tvremote.devices.asPlaying

/**
 * Foreground service that keeps the app process (and with it every device connection)
 * alive, and shows the remote in the notification shade.
 */
class RemoteService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val hub get() = (application as TvRemoteApp).hub

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel(this)
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, build(Status(false, "TV …", false, "Apple TV connecting", null, connecting = true), null),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
        )
        hub.keepAlive = true
        running = true
        instance = this
        hub.wake()

        // The TV's now playing as the phone's media player (artwork, seek bar), while something is on.
        val media = NowPlayingMedia(this, hub, scope).also { nowPlayingMedia = it }
        scope.launch { hub.nowPlaying.collect { media.update(it) } }
        // Shuffle on or off: its button comes and goes on the card.
        scope.launch { hub.shuffle.run.map { it?.room }.distinctUntilChanged().collect { media.update(hub.nowPlaying.value) } }

        @OptIn(kotlinx.coroutines.FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        scope.launch {
            hub.activeLinks.flatMapLatest { links ->
            combine(
                combine(hub.activeTvId, combine(hub.roku.status, hub.googleTv.status, hub.fireTv.status) { r, _, _ -> hub.smart?.status?.value ?: r }, hub.prefs.changes, hub.poweringOn) { id, rs, _, _ -> id to rs },
                links.appleTv.status, hub.activeOn, links.appleTv.awake,
                combine(links.sonos.volume, links.sonos.muted) { v, m -> v to m },
            ) { (_, rokuStatus), atv, tvOn, atvAwake, (vol, muted) ->
                if (hub.isSmart) {
                    // A Roku or Google TV room: one device, named.
                    val name = hub.activeName
                    // The same words as the remote's status chip ("Upstairs asleep", "Bedroom on · Netflix").
                    val part = app.tvremote.ui.smartStateNow(hub)?.let { "$name ${lowerFirst(it.text)}" } ?: "$name …"
                    return@combine Status(tvOn == true, part, false, null, null, connecting = rokuStatus == LinkStatus.CONNECTING)
                }
                val tvState = if (!hub.hasTv) null else if (hub.smart != null) app.tvremote.ui.smartStateNow(hub) else app.tvremote.ui.samsungStateNow(hub)
                val tvPart = if (!hub.hasTv) null else "TV " + (tvState?.let { lowerFirst(it.text) } ?: "…")
                val atvPart = if (atv == LinkStatus.NOT_SET_UP) (if (hub.hasTv) null else "Nothing set up")
                    else app.tvremote.ui.appleTvStateNow(hub)?.let { "Apple TV ${lowerFirst(it.text)}" }
                val volPart = when {
                    muted -> "Muted"
                    vol != null -> "Vol $vol"
                    else -> null
                }
                Status(tvOn == true, tvPart ?: hub.activeName, atvAwake == true && atv == LinkStatus.CONNECTED, atvPart, volPart,
                    connecting = atv == LinkStatus.CONNECTING || (hub.hasTv && tvOn == null && atv != LinkStatus.CONNECTED))
            }
            }.combine(
                // Music on the Sonos with the TV off counts as what's on. Its place in the song isn't shown here, so it's left out.
                combine(hub.nowPlaying, hub.frontMusic) { np, m -> m?.copy(positionMs = null, atMs = 0)?.asPlaying() ?: np },
            ) { st, np -> st to np }
                .combine(combine(hub.hereHouse, hub.playReady, hub.prefs.changes) { h, r, _ -> Place(hub.houseName(h), r, hub.activeName, StatusIcon.badge(hub.activeName, h?.let { hub.roomsIn(it) }?.map { it.second }?.takeIf { it.isNotEmpty() } ?: hub.allTvs().map { it.second })) }) { (st, np), place -> Triple(st, np, place) }
                .distinctUntilChanged().debounce(250).collect { (st, np, place) ->
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(st, np, place))
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            hub.keepAlive = false
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY // if the system kills us, come back
    }

    private var nowPlayingMedia: NowPlayingMedia? = null

    override fun onDestroy() {
        running = false
        if (instance === this) instance = null
        nowPlayingMedia?.release()
        scope.cancel()
        hub.keepAlive = false
        super.onDestroy()
    }

    /** What the notification shows about each device. */
    private data class Status(val tvOn: Boolean, val tv: String, val atvOn: Boolean, val atv: String?, val volume: String?, val connecting: Boolean = false) {
        val plain: String get() = listOfNotNull(tv, atv, volume).joinToString(" · ")

        /** "● TV on   ● Apple TV asleep   Vol 23", dots green when on and gray when off. */
        fun styled(): CharSequence {
            val sb = android.text.SpannableStringBuilder()
            fun part(on: Boolean, text: String) {
                if (sb.isNotEmpty()) sb.append("     ")
                val start = sb.length
                // No-break spaces inside a part, so a long line wraps between parts, never mid-part.
                sb.append("●\u00A0")
                sb.setSpan(android.text.style.ForegroundColorSpan(if (on) 0xFF30D158.toInt() else 0xFF8E8E93.toInt()), start, start + 1, 0)
                sb.append(text.replace(' ', '\u00A0'))
            }
            part(tvOn, tv)
            atv?.let { part(atvOn, it) }
            volume?.let { sb.append("     ").append(it.replace(' ', '\u00A0')) }
            return sb
        }
    }

    /** Which house the phone is at (null: none or not known yet), whether it was checked, and the room. */
    private data class Place(val house: String?, val ready: Boolean?, val room: String, val badge: String? = null) {
        /**
         * The notification header, collapsed and expanded: "Dad's House · Living Room", "No house",
         * or nothing before the first check. Android cuts the header line off cleanly if it's long.
         */
        val header: String? get() = if (house != null) "$house · $room" else "No house".takeIf { ready == false }
    }

    private fun build(status: Status, np: app.tvremote.devices.DeviceHub.NowPlaying?, place: Place? = null): Notification {
        val small = RemoteViews(packageName, R.layout.notification_small)
        val big = RemoteViews(packageName, R.layout.notification_big)
        big.setTextViewText(R.id.n_status, status.styled())
        // Power button shows the TV's state: green when it's on.
        val powerTint = if (status.tvOn) 0xFF30D158.toInt() else 0xFFFFFFFF.toInt()
        small.setInt(R.id.n_power, "setColorFilter", powerTint)
        big.setInt(R.id.n_power, "setColorFilter", powerTint)
        for (views in listOf(small, big)) {
            bind(views, R.id.n_vol_down, ActionReceiver.VOL_DOWN)
            bind(views, R.id.n_vol_up, ActionReceiver.VOL_UP)
            bind(views, R.id.n_mute, ActionReceiver.MUTE)
            bind(views, R.id.n_power, ActionReceiver.POWER_TOGGLE)
        }
        bind(small, R.id.n_play, ActionReceiver.PLAY_PAUSE)
        bind(big, R.id.n_play2, ActionReceiver.PLAY_PAUSE)
        bind(big, R.id.n_up, ActionReceiver.UP)
        bind(big, R.id.n_down, ActionReceiver.DOWN)
        bind(big, R.id.n_left, ActionReceiver.LEFT)
        bind(big, R.id.n_right, ActionReceiver.RIGHT)
        bind(big, R.id.n_select, ActionReceiver.SELECT)
        bind(big, R.id.n_back, ActionReceiver.BACK)
        bind(big, R.id.n_home, ActionReceiver.HOME)
        big.setOnClickPendingIntent(R.id.n_open, fullRemoteIntent(this))

        // Now playing: one quiet line. The system media player (NowPlayingMedia) is the
        // full now-playing surface with artwork and the seek bar, so nothing is shown twice.
        big.setViewVisibility(R.id.n_np, if (np != null) android.view.View.VISIBLE else android.view.View.GONE)
        big.setViewVisibility(R.id.n_np_bar, android.view.View.GONE)
        big.setViewVisibility(R.id.n_back10, android.view.View.GONE)
        big.setViewVisibility(R.id.n_fwd10, android.view.View.GONE)
        if (np != null) {
            big.setTextViewText(R.id.n_np_text, listOfNotNull(
                if (np.paused) "❚❚ Paused" else "▶ Playing",
                np.title ?: np.app ?: np.device,
                np.subtitle?.takeIf { np.isMusic },
            ).joinToString("  ·  "))
        }
        val npText = np?.let { (if (it.paused) "Paused" else "Playing") + " · " + (it.app ?: it.device) }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            // Status bar icon, at a glance: a house while nothing's on (x: no device answers, dots:
            // connecting, check: ready), a TV while one is on (empty, play or pause). While a TV is
            // on, the room's letter sits in a corner badge when the house has more than one room.
            .setSmallIcon(StatusIcon.icon(this, iconState(status, np, place), place?.badge))
            .setContentTitle("TV Remote")
            .setContentText(npText ?: status.plain)
            // The header line, shown collapsed and expanded: which house you're connected to.
            .setSubText(place?.header ?: npText ?: status.plain)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(small)
            .setCustomBigContentView(big)
            .setContentIntent(fullRemoteIntent(this))
            // A plain, labeled button under the remote: the obvious way into the full app.
            .addAction(R.drawable.ic_open, "Open full remote", fullRemoteIntent(this))
            // While something plays and there's another room here: move it there (opens the room sheet).
            .apply { if (np != null && !np.isMusic && hub.moves.targets().isNotEmpty()) addAction(R.drawable.ic_move, "Move", moveIntent(this@RemoteService)) }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            // Show the whole remote on the lock screen, even with "hide content" on. The buttons are
            // broadcasts, so they work without unlocking; only "Open full remote" asks to unlock.
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun iconState(status: Status, np: app.tvremote.devices.DeviceHub.NowPlaying?, place: Place?): StatusIcon.State = when {
        np != null && !np.paused -> StatusIcon.State.PLAYING
        np != null -> StatusIcon.State.PAUSED
        status.tvOn -> StatusIcon.State.TV_ON
        place?.ready == false -> StatusIcon.State.CANT_REACH
        status.connecting || place?.ready == null -> StatusIcon.State.CONNECTING
        else -> StatusIcon.State.READY
    }

    private fun clock(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    private fun bind(views: RemoteViews, id: Int, action: String) {
        val intent = Intent(this, ActionReceiver::class.java).setAction(action)
        val pi = PendingIntent.getBroadcast(
            this, action.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        views.setOnClickPendingIntent(id, pi)
    }

    companion object {
        /**
         * A new channel id: a channel's importance can't be raised once made, and the old
         * "remote" channel was low importance, which phones (Samsung included) treat as silent
         * and keep off the lock screen. This one is default importance with no sound or buzz.
         */
        const val CHANNEL_ID = "remote_lock"
        private const val OLD_CHANNEL_ID = "remote"
        const val NOTIFICATION_ID = 1
        const val ACTION_STOP = "app.tvremote.STOP"

        /** True while the notification remote is up. */
        @Volatile var running = false
            private set
        @Volatile private var instance: RemoteService? = null

        /**
         * Starts the notification remote. Call it through [HomeNetwork.check], which starts it
         * only on a network with your devices. False if Android refused.
         */
        fun start(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context, Intent(context, RemoteService::class.java))
            true
        } catch (e: Exception) {
            // Android refuses to start foreground services from the background in some
            // cases; the app starts it again the next time it is opened.
            Log.w("RemoteService", "Could not start service", e)
            false
        }

        fun stop(context: Context) {
            if (!running) return
            runCatching { context.startService(Intent(context, RemoteService::class.java).setAction(ACTION_STOP)) }
                .onFailure { stopNow() }
        }

        /** Takes the notification remote down (left the network with your devices). */
        fun stopNow() {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                instance?.let { s ->
                    s.hub.keepAlive = false
                    ServiceCompat.stopForeground(s, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    s.stopSelf()
                }
            }
        }

        /** The app itself, on the Remote tab: what the notification opens. */
        fun fullRemoteIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 1,
            Intent(context, app.tvremote.ui.MainActivity::class.java)
                .putExtra(app.tvremote.ui.MainActivity.EXTRA_TAB, app.tvremote.ui.MainActivity.TAB_REMOTE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** The Remote tab with the room sheet open, to move what's playing to another room. */
        fun moveIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 2,
            Intent(context, app.tvremote.ui.MainActivity::class.java)
                .putExtra(app.tvremote.ui.MainActivity.EXTRA_TAB, app.tvremote.ui.MainActivity.TAB_REMOTE)
                .putExtra(app.tvremote.ui.MainActivity.EXTRA_MOVE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** The floating quick remote: what the Quick Settings tile opens. */
        fun quickRemoteIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, QuickRemoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun createChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            // Android refuses to delete a channel a running remote is still posted on; it goes next start.
            if (nm.getNotificationChannel(OLD_CHANNEL_ID) != null) runCatching { nm.deleteNotificationChannel(OLD_CHANNEL_ID) }
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Remote controls", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "Always-available remote in the notification shade and on the lock screen"
                        setShowBadge(false)
                        // Never makes a sound or buzzes: it's a remote, not an alert.
                        setSound(null, null)
                        enableVibration(false)
                        enableLights(false)
                        // The buttons show on the lock screen even when lock screen content is hidden.
                        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    },
                )
            }
        }
    }
}

/** "On · Netflix" to "on · Netflix", for a status after a name. */
private fun lowerFirst(t: String) = t.replaceFirstChar { it.lowercase() }
