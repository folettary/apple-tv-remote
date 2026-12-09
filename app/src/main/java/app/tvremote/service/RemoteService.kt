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
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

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
            this, NOTIFICATION_ID, build(Status(false, "TV …", false, "Apple TV connecting", null), null),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
        )
        hub.appleTv.keepAlive = true
        hub.wake()

        // The TV's now playing as the phone's media player (artwork, seek bar), while something is on.
        val media = NowPlayingMedia(this, hub, scope).also { nowPlayingMedia = it }
        scope.launch { hub.nowPlaying.collect { media.update(it) } }

        @OptIn(kotlinx.coroutines.FlowPreview::class)
        scope.launch {
            combine(
                combine(hub.activeTvId, hub.roku.status, hub.prefs.changes) { id, rs, _ -> id to rs },
                hub.appleTv.status, hub.activeOn, hub.appleTv.awake,
                combine(hub.sonos.volume, hub.sonos.muted) { v, m -> v to m },
            ) { (activeId, rokuStatus), atv, tvOn, atvAwake, (vol, muted) ->
                if (activeId != app.tvremote.data.LIVING_ROOM) {
                    // An added TV (Roku): one device, named.
                    val name = hub.activeName
                    val part = when {
                        tvOn == true -> "$name on"
                        rokuStatus == LinkStatus.OFFLINE -> "$name off or unreachable"
                        tvOn == false -> "$name off"
                        else -> "$name …"
                    }
                    return@combine Status(tvOn == true, part, false, null, null)
                }
                val tvPart = when (tvOn) { true -> "TV on"; false -> "TV off"; null -> "TV …" }
                val atvPart = when {
                    atv == LinkStatus.NOT_SET_UP -> "Apple TV not set up"
                    atv == LinkStatus.CONNECTING -> "Apple TV connecting"
                    atv == LinkStatus.OFFLINE -> "Apple TV offline"
                    atvAwake == true -> "Apple TV on"
                    atvAwake == false -> "Apple TV asleep"
                    else -> "Apple TV connected"
                }
                val volPart = when {
                    muted -> "Muted"
                    vol != null -> "Vol $vol"
                    else -> null
                }
                Status(tvOn == true, tvPart, atvAwake == true && atv == LinkStatus.CONNECTED, atvPart, volPart)
            }.combine(hub.nowPlaying) { st, np -> st to np }
                .distinctUntilChanged().debounce(250).collect { (st, np) ->
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(st, np))
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            hub.appleTv.keepAlive = false
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY // if the system kills us, come back
    }

    private var nowPlayingMedia: NowPlayingMedia? = null

    override fun onDestroy() {
        nowPlayingMedia?.release()
        scope.cancel()
        hub.appleTv.keepAlive = false
        super.onDestroy()
    }

    /** What the notification shows about each device. */
    private data class Status(val tvOn: Boolean, val tv: String, val atvOn: Boolean, val atv: String?, val volume: String?) {
        val plain: String get() = listOfNotNull(tv, atv, volume).joinToString(" · ")

        /** "● TV on   ● Apple TV asleep   Vol 23", dots green when on and gray when off. */
        fun styled(): CharSequence {
            val sb = android.text.SpannableStringBuilder()
            fun part(on: Boolean, text: String) {
                if (sb.isNotEmpty()) sb.append("     ")
                val start = sb.length
                sb.append("● ")
                sb.setSpan(android.text.style.ForegroundColorSpan(if (on) 0xFF30D158.toInt() else 0xFF8E8E93.toInt()), start, start + 1, 0)
                sb.append(text)
            }
            part(tvOn, tv)
            atv?.let { part(atvOn, it) }
            volume?.let { sb.append("     ").append(it) }
            return sb
        }
    }

    private fun build(status: Status, np: app.tvremote.devices.DeviceHub.NowPlaying?): Notification {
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
        big.setOnClickPendingIntent(R.id.n_open, quickRemoteIntent(this))

        // Now playing: what's on and where it is, with skip buttons beside play/pause.
        val npVisible = if (np != null) android.view.View.VISIBLE else android.view.View.GONE
        big.setViewVisibility(R.id.n_np, npVisible)
        if (np != null) {
            val pos = np.positionNow()
            val dur = np.durationMs
            val line = listOfNotNull(
                if (np.paused) "❚❚ Paused" else "▶ Playing",
                np.app ?: np.device,
                if (pos != null && dur != null && dur > 0) "${clock(pos)} / ${clock(dur)}" else null,
            ).joinToString("  ·  ")
            big.setTextViewText(R.id.n_np_text, line)
            val hasBar = pos != null && dur != null && dur > 0
            big.setViewVisibility(R.id.n_np_bar, if (hasBar) android.view.View.VISIBLE else android.view.View.GONE)
            if (hasBar) big.setProgressBar(R.id.n_np_bar, 1000, ((pos!! * 1000) / dur!!).toInt().coerceIn(0, 1000), false)
            val skip = if (pos != null) android.view.View.VISIBLE else android.view.View.GONE
            big.setViewVisibility(R.id.n_back10, skip)
            big.setViewVisibility(R.id.n_fwd10, skip)
        } else {
            big.setViewVisibility(R.id.n_back10, android.view.View.GONE)
            big.setViewVisibility(R.id.n_fwd10, android.view.View.GONE)
        }
        bind(big, R.id.n_back10, ActionReceiver.SKIP_BACK)
        bind(big, R.id.n_fwd10, ActionReceiver.SKIP_FWD)
        val npText = np?.let { (if (it.paused) "Paused" else "Playing") + " · " + (it.app ?: it.device) }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (status.tvOn) R.drawable.ic_tv_on else R.drawable.ic_tv_off)
            .setContentTitle("TV Remote")
            .setContentText(npText ?: status.plain)
            .setSubText(npText ?: status.plain)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(small)
            .setCustomBigContentView(big)
            .setContentIntent(quickRemoteIntent(this))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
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
        const val CHANNEL_ID = "remote"
        const val NOTIFICATION_ID = 1
        const val ACTION_STOP = "app.tvremote.STOP"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, RemoteService::class.java))
            } catch (e: Exception) {
                // Android refuses to start foreground services from the background in some
                // cases; the app starts it again the next time it is opened.
                Log.w("RemoteService", "Could not start service", e)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RemoteService::class.java).setAction(ACTION_STOP))
        }

        fun quickRemoteIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, QuickRemoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun createChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Remote controls", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Always-available remote in the notification shade"
                        setShowBadge(false)
                    },
                )
            }
        }
    }
}
