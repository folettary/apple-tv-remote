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
            this, NOTIFICATION_ID, build(Status(false, "TV …", false, "Apple TV connecting", null)),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
        )
        hub.appleTv.keepAlive = true
        hub.wake()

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
            }.distinctUntilChanged().debounce(250).collect { st ->
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(st))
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

    override fun onDestroy() {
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

    private fun build(status: Status): Notification {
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

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (status.tvOn) R.drawable.ic_tv_on else R.drawable.ic_tv_off)
            .setContentTitle("TV Remote")
            .setContentText(status.plain)
            .setSubText(status.plain)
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
