package app.tvremote.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.drawable.toBitmap
import app.tvremote.R
import app.tvremote.TvRemoteApp
import app.tvremote.devices.EpisodeItem
import app.tvremote.devices.SavedTitle
import app.tvremote.ui.MainActivity
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The app on the phone's home screen: long-press shortcuts (each room's remote, and your next
 * episode) and the Up next widget. Both come from what the app already knows (rooms, My List and
 * its saved episode lists); nothing here talks to a device until you tap Play.
 */
object HomeScreen {
    /** The show you watched most recently that has an episode out and waiting, with that episode. */
    fun upNext(): Pair<SavedTitle, EpisodeItem>? {
        val library = TvRemoteApp.instance.hub.library
        return library.items.value.asSequence()
            .filter { it.isSeries }
            .sortedByDescending { it.lastWatchedAt ?: it.addedAt }
            .mapNotNull { t -> library.cached(t.id)?.let { d -> library.status(t, d).nextUp?.let { t to it } } }
            .firstOrNull()
    }

    /** "S2 E5 · Undertow", or just "S2 E5" for a placeholder title. */
    fun episodeLine(ep: EpisodeItem): String =
        if (ep.title.isBlank() || ep.title.startsWith("Episode ")) ep.code else "${ep.code} · ${ep.title}"

    /** Plays [ep] of [t] on the current room (the same path as a new-episode notification's Play). */
    fun playIntent(context: Context, t: SavedTitle, ep: EpisodeItem): Intent =
        Intent(context, ActionReceiver::class.java).setAction(ActionReceiver.PLAY_EPISODE)
            .putExtra(ActionReceiver.EXTRA_SHOW, t.id).putExtra(ActionReceiver.EXTRA_EPISODE, ep.key)

    /** Brings the shortcuts and the widget up to date (opening or leaving the app). Never throws. */
    fun refresh(context: Context) {
        runCatching { updateShortcuts(context) }
        runCatching { UpNextWidget.update(context) }
    }

    private fun updateShortcuts(context: Context) {
        val hub = TvRemoteApp.instance.hub
        val max = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context).coerceAtMost(4)
        val list = mutableListOf<ShortcutInfoCompat>()
        upNext()?.let { (t, ep) ->
            list += ShortcutInfoCompat.Builder(context, "next")
                .setShortLabel("Play ${t.title}".take(24))
                .setLongLabel("Play ${t.title} ${ep.code}".take(40))
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_tv_play))
                .setIntent(
                    Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
                        .putExtra(MainActivity.EXTRA_PLAY_SHOW, t.id).putExtra(MainActivity.EXTRA_PLAY_EPISODE, ep.key),
                )
                .setRank(0)
                .build()
        }
        hub.allTvs().take((max - list.size).coerceAtLeast(0)).forEachIndexed { i, (id, name) ->
            list += ShortcutInfoCompat.Builder(context, "room-$id")
                .setShortLabel("$name remote".take(24))
                .setLongLabel("$name remote".take(40))
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_tile))
                .setIntent(
                    Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
                        .putExtra(MainActivity.EXTRA_ROOM, id).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_REMOTE),
                )
                .setRank(i + 1)
                .build()
        }
        ShortcutManagerCompat.setDynamicShortcuts(context, list)
    }
}

/**
 * The Up next widget: your next episode's poster, the show, the episode and where it plays, and
 * a Play button that starts it on the room's TV. Tapping anywhere else opens the show's page.
 * Nothing waiting: it says so and opens My List.
 */
class UpNextWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                render(context, manager, ids)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** Redraws every Up next widget on the home screen. */
        fun update(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, UpNextWidget::class.java))
            if (ids.isEmpty()) return
            context.sendBroadcast(
                Intent(context, UpNextWidget::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids),
            )
        }

        private suspend fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val next = runCatching { HomeScreen.upNext() }.getOrNull()
            val views = RemoteViews(context.packageName, R.layout.widget_up_next)
            if (next == null) {
                views.setTextViewText(R.id.widget_kicker, "UP NEXT")
                views.setTextViewText(R.id.widget_title, "All caught up")
                views.setTextViewText(R.id.widget_episode, "New episodes from My List show up here.")
                views.setViewVisibility(R.id.widget_play, View.GONE)
                views.setImageViewResource(R.id.widget_poster, R.drawable.widget_poster_empty)
                views.setOnClickPendingIntent(R.id.widget_root, openApp(context, null))
            } else {
                val (t, ep) = next
                views.setTextViewText(R.id.widget_kicker, "UP NEXT")
                views.setTextViewText(R.id.widget_title, t.title)
                val app = ep.options.firstOrNull()?.takeUnless { it.unlisted }?.serviceName
                views.setTextViewText(R.id.widget_episode, listOfNotNull(HomeScreen.episodeLine(ep), app).joinToString(" · "))
                views.setViewVisibility(R.id.widget_play, View.VISIBLE)
                views.setTextViewText(R.id.widget_room, TvRemoteApp.instance.hub.activeName)
                val play = PendingIntent.getBroadcast(
                    context, t.id.hashCode() xor 0x5150, HomeScreen.playIntent(context, t, ep),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                views.setOnClickPendingIntent(R.id.widget_play, play)
                views.setOnClickPendingIntent(R.id.widget_root, openApp(context, t.id))
                val art = poster(context, t.poster)
                if (art != null) views.setImageViewBitmap(R.id.widget_poster, art)
                else views.setImageViewResource(R.id.widget_poster, R.drawable.widget_poster_empty)
            }
            manager.updateAppWidget(ids, views)
        }

        private fun openApp(context: Context, titleId: String?): PendingIntent {
            val i = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_MY_SHOWS)
            if (titleId != null) i.putExtra(MainActivity.EXTRA_TITLE, titleId)
            return PendingIntent.getActivity(
                context, (titleId ?: "mylist").hashCode(), i,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        private suspend fun poster(context: Context, url: String?): Bitmap? = url?.let {
            runCatching {
                val r = context.imageLoader.execute(ImageRequest.Builder(context).data(it).size(240, 360).allowHardware(false).build())
                (r as? SuccessResult)?.drawable?.toBitmap()
            }.getOrNull()
        }
    }
}
