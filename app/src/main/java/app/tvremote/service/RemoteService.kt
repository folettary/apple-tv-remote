package app.tvremote.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.tvremote.R
import app.tvremote.TvRemoteApp
import app.tvremote.ui.QuickRemoteActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
            this, NOTIFICATION_ID, build(ShadeRemote.State(emptyList(), "Connecting…", connecting = true)),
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
            // Anything a device says about itself: the words are read fresh from the hub each time.
            val devices = hub.activeLinks.flatMapLatest { links ->
                combine(
                    hub.activeTvId, hub.activeOn, hub.poweringOn, hub.prefs.changes, hub.roomInput, hub.roomVolume,
                    links.appleTv.status, links.appleTv.awake,
                    hub.roku.status, hub.googleTv.status, hub.fireTv.status,
                    hub.roku.frontApp, hub.googleTv.frontApp, hub.fireTv.frontApp, hub.fireTv.screensaver,
                    hub.vizio.isOn, hub.lg.isOn,
                ) { }
            }
            // Music on the Sonos with the TV off counts as what's on.
            val playing = combine(hub.nowPlaying, hub.frontMusic) { np, m -> m?.asPlaying() ?: np }
            combine(
                devices, playing,
                combine(hub.hereHouse, hub.playReady, hub.prefs.changes) { h, r, _ -> Place(hub.houseName(h), r, hub.activeName, StatusIcon.badge(hub.activeName, h?.let { hub.roomsIn(it) }?.map { it.second }?.takeIf { it.isNotEmpty() } ?: hub.allTvs().map { it.second })) },
            ) { _, np, place -> ShadeRemote.state(hub, np) to place }
                .distinctUntilChanged().debounce(250).collectLatest { (st, place) -> post(st, place) }
        }
    }

    private var artKey: Any? = null
    private var art: Bitmap? = null
    private var pictureKey: Any? = null
    private var picture: Bitmap? = null

    /** Shows [st]. A new picture of what's on is fetched after, with the app's color in its place until it's here. */
    private suspend fun post(st: ShadeRemote.State, place: Place) {
        val nm = getSystemService(NotificationManager::class.java)
        val key = st.np?.let { ShadeRemote.artKey(it) }
        if (key != artKey) { art = null; artKey = null }
        nm.notify(NOTIFICATION_ID, build(st, place, draw(st)))
        if (key == null || artKey == key) return
        val np = st.np
        val loaded = withContext(Dispatchers.IO) { runCatching { CardArt.build(this@RemoteService, np, ShadeRemote.ASPECT) }.getOrNull() } ?: return
        art = loaded
        artKey = key
        nm.notify(NOTIFICATION_ID, build(st, place, draw(st)))
    }

    /** The touchpad's picture, drawn again only when what it shows changed (not for a volume press). */
    private suspend fun draw(st: ShadeRemote.State): Bitmap? {
        val key = ShadeRemote.pictureKey(st)?.let { it to art }
        if (key != pictureKey) {
            val a = art
            picture = if (key == null) null else withContext(Dispatchers.Default) { runCatching { ShadeRemote.picture(this@RemoteService, st, a) }.getOrNull() }
            pictureKey = key
        }
        return picture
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

    /** Which house the phone is at (null: none or not known yet), whether it was checked, and the room. */
    private data class Place(val house: String?, val ready: Boolean?, val room: String, val badge: String? = null) {
        /**
         * The notification header, collapsed and expanded: "Dad's House · Living Room", "No house",
         * or nothing before the first check. Android cuts the header line off cleanly if it's long.
         */
        val header: String? get() = if (house != null) "$house · $room" else "No house".takeIf { ready == false }
    }

    private fun build(st: ShadeRemote.State, place: Place? = null, picture: Bitmap? = null): Notification {
        val small = ShadeRemote.small(this, st)
        val big = ShadeRemote.big(this, st, picture)
        for (views in listOf(small, big)) {
            bind(views, R.id.n_vol_down, ActionReceiver.VOL_DOWN)
            bind(views, R.id.n_vol_up, ActionReceiver.VOL_UP)
            bind(views, R.id.n_mute, ActionReceiver.MUTE)
            bind(views, R.id.n_play, ActionReceiver.PLAY_PAUSE)
            bind(views, R.id.n_power, ActionReceiver.POWER_TOGGLE)
        }
        bind(big, R.id.n_mute_wide, ActionReceiver.MUTE)
        bind(big, R.id.n_up, ActionReceiver.UP)
        bind(big, R.id.n_down, ActionReceiver.DOWN)
        bind(big, R.id.n_left, ActionReceiver.LEFT)
        bind(big, R.id.n_right, ActionReceiver.RIGHT)
        bind(big, R.id.n_select, ActionReceiver.SELECT)
        bind(big, R.id.n_back, ActionReceiver.BACK)
        bind(big, R.id.n_home, ActionReceiver.HOME)
        // The full app, and (while something plays and there's another room here) moving it there.
        big.setOnClickPendingIntent(R.id.n_open, fullRemoteIntent(this))
        big.setOnClickPendingIntent(R.id.n_move, moveIntent(this))

        return NotificationCompat.Builder(this, CHANNEL_ID)
            // Status bar icon, at a glance: a house while nothing's on (x: no device answers, dots:
            // connecting, check: ready), a TV while one is on (empty, play or pause). While a TV is
            // on, the room's letter sits in a corner badge when the house has more than one room.
            .setSmallIcon(StatusIcon.icon(this, iconState(st, place), place?.badge))
            .setContentTitle("TV Remote")
            .setContentText(st.plain)
            // The header line, shown collapsed and expanded: which house you're connected to.
            .setSubText(place?.header ?: st.plain)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(small)
            .setCustomBigContentView(big)
            .setContentIntent(fullRemoteIntent(this))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            // Show the whole remote on the lock screen, even with "hide content" on. The buttons are
            // broadcasts, so they work without unlocking; only opening the app asks to unlock.
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun iconState(st: ShadeRemote.State, place: Place?): StatusIcon.State = when {
        st.np != null && !st.np.paused -> StatusIcon.State.PLAYING
        st.np != null -> StatusIcon.State.PAUSED
        st.on -> StatusIcon.State.TV_ON
        place?.ready == false -> StatusIcon.State.CANT_REACH
        st.connecting || place?.ready == null -> StatusIcon.State.CONNECTING
        else -> StatusIcon.State.READY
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
