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
            this, NOTIFICATION_ID, build("Connecting…"),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
        )
        hub.appleTv.keepAlive = true
        hub.wake()

        @OptIn(kotlinx.coroutines.FlowPreview::class)
        scope.launch {
            combine(hub.appleTv.status, hub.tv.status, hub.sonos.volume, hub.sonos.muted) { atv, _, vol, muted ->
                val atvText = when (atv) {
                    LinkStatus.CONNECTED -> "Apple TV connected"
                    LinkStatus.CONNECTING -> "Connecting to Apple TV…"
                    LinkStatus.NOT_SET_UP -> "Apple TV not set up"
                    LinkStatus.OFFLINE -> "Apple TV offline, will reconnect"
                }
                val volText = when {
                    muted -> " · Muted"
                    vol != null -> " · Volume $vol"
                    else -> ""
                }
                atvText + volText
            }.distinctUntilChanged().debounce(250).collect { text ->
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(text))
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

    private fun build(status: String): Notification {
        val small = RemoteViews(packageName, R.layout.notification_small)
        val big = RemoteViews(packageName, R.layout.notification_big)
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
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("TV Remote")
            .setContentText(status)
            .setSubText(status)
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
