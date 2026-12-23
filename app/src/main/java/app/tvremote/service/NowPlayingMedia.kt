package app.tvremote.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import app.tvremote.R
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What's playing on the TV as the phone's own media player in the notification shade:
 * artwork, title, play/pause, ±10 s, progress, and (on the Apple TV) a seek bar you can drag.
 * Shown only while something is playing or paused; the remote notification stays as it is.
 */
class NowPlayingMedia(private val service: Service, private val hub: DeviceHub, private val scope: CoroutineScope) {
    private val session = MediaSessionCompat(service, "tvremote-now-playing").apply {
        setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() = hub.playPause()
            override fun onPause() = hub.playPause()
            override fun onSeekTo(pos: Long) = hub.seekTo(pos)
            override fun onFastForward() = hub.skip(10)
            override fun onRewind() = hub.skip(-10)
            override fun onSkipToNext() = hub.skip(10)
            override fun onSkipToPrevious() = hub.skip(-10)
            override fun onCustomAction(action: String?, extras: android.os.Bundle?) {
                when (action) { BACK -> hub.skip(-10); FWD -> hub.skip(10); RANDOM -> hub.shuffle.next() }
            }
        })
    }
    private var artKey: Any? = null
    private var art: Bitmap? = null
    private var last: DeviceHub.NowPlaying? = null

    init {
        val nm = service.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Now playing", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "What's playing on the TV, with a seek bar"
                    setShowBadge(false)
                },
            )
        }
    }

    fun update(np: DeviceHub.NowPlaying?) {
        last = np
        val nm = service.getSystemService(NotificationManager::class.java)
        if (np == null) {
            session.isActive = false
            nm.cancel(NOTIFICATION_ID)
            return
        }
        // The card's picture, made at the card's size in the background (keeps the last one meanwhile).
        val key: Any = listOf(np.wideArtUrl, np.artworkUrl, np.artwork?.size, np.app)
        if (key != artKey) {
            artKey = key
            scope.launch {
                val bmp = withContext(Dispatchers.IO) { runCatching { CardArt.build(service, np) }.getOrNull() }
                if (artKey == key && bmp != null) { art = bmp; last?.let { post(it) } }
            }
        }
        post(np)
    }

    private fun post(np: DeviceHub.NowPlaying) {
        // Never blank: a blank title makes Android write "TV Remote is running" there.
        val title = np.title?.ifBlank { null } ?: np.app?.ifBlank { null } ?: if (np.paused) "Paused" else "Playing"
        // Samsung puts both on one line ("Andor • S1 E1 · Kassa"), so keep the second part short:
        // the episode for a show, else the app. The room is on the remote card right below.
        val sub = np.subtitle?.ifBlank { null } ?: np.app?.takeIf { it.isNotBlank() && it != title } ?: np.device
        session.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, sub)
                // Any known length draws the bar; only a device that can jump to a time (Apple TV) can drag it.
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, if (!np.live) np.durationMs?.takeIf { it > 0 } ?: -1 else -1)
                .apply { art?.let { putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it) } }
                .build(),
        )
        var actions = PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY_PAUSE
        // ±10 s only where they work (an Apple TV needs its position to jump to).
        if (np.canSkip) actions = actions or PlaybackStateCompat.ACTION_FAST_FORWARD or PlaybackStateCompat.ACTION_REWIND
        if (np.canSeek && !np.live) actions = actions or PlaybackStateCompat.ACTION_SEEK_TO
        // A live channel's clock isn't a place in a show: no position, so no bar.
        val pos = np.positionMs?.takeUnless { np.live } ?: PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN
        val updated = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - np.positionAtMs).coerceAtLeast(0)
        val shuffling = hub.shuffle.here != null
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(if (np.paused) PlaybackStateCompat.STATE_PAUSED else PlaybackStateCompat.STATE_PLAYING, pos, if (np.paused) 0f else 1f, updated)
                .apply {
                    if (np.canSkip) {
                        addCustomAction(PlaybackStateCompat.CustomAction.Builder(BACK, "Back 10 seconds", R.drawable.ic_replay10).build())
                        addCustomAction(PlaybackStateCompat.CustomAction.Builder(FWD, "Forward 10 seconds", R.drawable.ic_forward10).build())
                    }
                    if (shuffling) addCustomAction(PlaybackStateCompat.CustomAction.Builder(RANDOM, "Next random episode", R.drawable.ic_shuffle).build())
                }
                .build(),
        )
        session.isActive = true

        val n = NotificationCompat.Builder(service, CHANNEL)
            .setSmallIcon(R.drawable.ic_tv_on)
            .setContentTitle(title)
            .setContentText(sub)
            .setLargeIcon(art)
            .apply {
                if (np.canSkip) addAction(R.drawable.ic_replay10, "Back 10 seconds", action(ActionReceiver.SKIP_BACK))
                addAction(R.drawable.ic_play_pause, if (np.paused) "Play" else "Pause", action(ActionReceiver.PLAY_PAUSE))
                if (np.canSkip) addAction(R.drawable.ic_forward10, "Forward 10 seconds", action(ActionReceiver.SKIP_FWD))
                if (shuffling) addAction(R.drawable.ic_shuffle, "Next random episode", action(ActionReceiver.NEXT_RANDOM))
            }
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle().setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(*(when { np.canSkip && shuffling -> intArrayOf(0, 1, 3); np.canSkip -> intArrayOf(0, 1, 2); shuffling -> intArrayOf(0, 1); else -> intArrayOf(0) })),
            )
            .setContentIntent(RemoteService.fullRemoteIntent(service))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        runCatching { service.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, n) }
    }

    private fun action(name: String): PendingIntent = PendingIntent.getBroadcast(
        service, name.hashCode() + 7, Intent(service, ActionReceiver::class.java).setAction(name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun release() {
        service.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        session.isActive = false
        session.release()
    }

    companion object {
        const val CHANNEL = "now_playing"
        const val NOTIFICATION_ID = 2
        private const val BACK = "back10"
        private const val RANDOM = "nextRandom"
        private const val FWD = "fwd10"
    }
}
