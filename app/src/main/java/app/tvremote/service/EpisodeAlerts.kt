package app.tvremote.service

import app.tvremote.devices.BackgroundWork
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.MOVIE_KEY
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.toBitmap
import app.tvremote.R
import app.tvremote.TvRemoteApp
import app.tvremote.core.search.SeasonAnnouncements
import app.tvremote.devices.EpisodeItem
import app.tvremote.devices.SavedTitle
import app.tvremote.ui.MainActivity
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Checks My List for new episodes, movies, and upcoming season dates.
 */
class EpisodeAlerts(private val app: TvRemoteApp) {
    private val prefs get() = app.prefs
    private val library get() = app.hub.library

    fun start(scope: CoroutineScope) {
        scope.launch {
            delay(30_000) // let the app settle first
            while (true) {
                val next = runCatching { check() }.getOrNull()
                // Every few hours, or a couple of minutes after the next episode is out (tonight's
                // 8:29 PM airing), whichever is sooner.
                val untilNext = next?.let { java.time.Duration.between(java.time.Instant.now(), it).toMillis() + 2 * 60_000L }
                delay((untilNext ?: Long.MAX_VALUE).coerceIn(60_000L, 3 * 3600_000L))
            }
        }
    }

    /** Posts alerts for what's out now; returns when the next known episode is out (to check again then). */
    suspend fun check(): java.time.Instant? {
        if (!prefs.episodeAlerts) return null
        val now = java.time.Instant.now()
        var next: java.time.Instant? = null
        val seen = prefs.alertedEpisodes
        val seeded = prefs.alertsSeeded
        val nowSeen = seen.toMutableSet()
        val knownSeasonDates = prefs.knownDateSeasons
        val updatedSeasonDates = knownSeasonDates.toMutableMap()
        val today = LocalDate.now()
        for (t in library.items.value.filter { it.isSeries }) {
            val data = runCatching { kotlinx.coroutines.withContext(BackgroundWork) { library.episodes(t.id, t.imdbId, t.title, refresh = true, allowPaid = false) } }.getOrNull() ?: continue
            val ids = listOf(t.id) + t.aliases
            val previous = ids.mapNotNull(knownSeasonDates::get).takeIf { it.isNotEmpty() }?.flatten()?.toSet()
            val seasons = data.episodes.map { SeasonAnnouncements.Episode(it.season, it.number, it.outDay, it.aired) }
            SeasonAnnouncements.check(seasons, previous, today)?.let { result ->
                updatedSeasonDates[t.id] = result.knownSeasons
                t.aliases.forEach { updatedSeasonDates.remove(it) }
                if (data.tvStatus != "Ended") result.announcement?.let { postSeasonDate(t, it) }
            }
            data.episodes.mapNotNull { it.outAt }.filter { it.isAfter(now) }.minOrNull()?.let { at ->
                if (next?.isBefore(at) != true) next = at
            }
            // Out (at its air or streaming time, not from midnight) in the last few days, not watched, not announced yet.
            val fresh = data.episodes.filter { ep ->
                val d = ep.airDate
                ep.aired && d != null && !d.isBefore(today.minusDays(3)) &&
                    ep.key !in t.watched && "${t.id}|${ep.key}" !in seen
            }
            fresh.forEach { nowSeen += "${t.id}|${it.key}" }
            // The first check only learns what's already out, so turning this on doesn't set off a pile of alerts.
            if (seeded && fresh.isNotEmpty()) post(t, fresh)
        }
        // Movies get the same alert when they arrive on one of your apps.
        for (t in library.items.value.filter { !it.isSeries && MOVIE_KEY !in it.watched }) {
            val key = "${t.id}|${MOVIE_KEY}"
            if (key in seen) continue
            val a = runCatching { app.hub.availability(t.id, t.imdbId) }.getOrNull() as? DeviceHub.Availability.Streaming ?: continue
            val opt = a.options.firstOrNull { it.included } ?: continue
            nowSeen += key
            if (seeded) postMovie(t, opt.serviceName)
        }
        val savedIds = library.items.value.filter { it.isSeries }.flatMap { listOf(it.id) + it.aliases }.toSet()
        updatedSeasonDates.keys.retainAll(savedIds)
        if (updatedSeasonDates != knownSeasonDates) prefs.knownDateSeasons = updatedSeasonDates
        prefs.alertedEpisodes = if (nowSeen.size > 600) nowSeen.toList().takeLast(400).toSet() else nowSeen
        prefs.alertsSeeded = true
        return next
    }

    private fun openTitle(t: SavedTitle, requestCode: Int): PendingIntent = PendingIntent.getActivity(
        app, requestCode,
        Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_MY_SHOWS).putExtra(MainActivity.EXTRA_TITLE, t.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private suspend fun postSeasonDate(t: SavedTitle, episode: SeasonAnnouncements.Episode) {
        val date = episode.date?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) ?: return
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(SEASON_DATES_CHANNEL, "Season dates", NotificationManager.IMPORTANCE_DEFAULT))
        val text = if (episode.number == 1) "Season ${episode.season} premieres $date" else "Season ${episode.season}, episode ${episode.number} airs $date"
        val n = NotificationCompat.Builder(app, SEASON_DATES_CHANNEL)
            .setSmallIcon(R.drawable.ic_tv_on)
            .setContentTitle("${t.title} has a new season date")
            .setContentText(text)
            .setLargeIcon(poster(t.poster))
            .setContentIntent(openTitle(t, t.id.hashCode()))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .build()
        runCatching { manager.notify(t.id, episode.season, n) }
    }

    private suspend fun postMovie(t: SavedTitle, service: String) {
        createChannel(app)
        val id = t.id.hashCode()
        val open = openTitle(t, id)
        val play = PendingIntent.getBroadcast(
            app, id,
            Intent(app, ActionReceiver::class.java).setAction(ActionReceiver.PLAY_EPISODE)
                .putExtra(ActionReceiver.EXTRA_SHOW, t.id).putExtra(ActionReceiver.EXTRA_EPISODE, MOVIE_KEY),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tv_on)
            .setContentTitle("${t.title} is out")
            .setContentText("Now on $service")
            .setLargeIcon(poster(t.poster))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .addAction(0, "Play on TV", play)
            .build()
        runCatching { app.getSystemService(NotificationManager::class.java).notify(id, n) }
    }

    private suspend fun post(t: SavedTitle, fresh: List<EpisodeItem>) {
        createChannel(app)
        val ep = fresh.first()
        val title = if (fresh.size == 1) "New episode of ${t.title}" else "${fresh.size} new episodes of ${t.title}"
        val text = buildString {
            append(ep.code)
            if (!ep.title.startsWith("Episode ")) append(" · ").append(ep.title)
            if (fresh.size > 1) append(" and more")
            // A recording you have, out on TV before it streams.
            if (ep.options.firstOrNull()?.serviceId == "youtubetv" && ep.tvChannel != null) append(" · ${ep.tvChannel} on YouTube TV")
        }
        val id = t.id.hashCode()
        val open = openTitle(t, id)
        val play = PendingIntent.getBroadcast(
            app, id,
            Intent(app, ActionReceiver::class.java).setAction(ActionReceiver.PLAY_EPISODE)
                .putExtra(ActionReceiver.EXTRA_SHOW, t.id).putExtra(ActionReceiver.EXTRA_EPISODE, ep.key),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tv_on)
            .setContentTitle(title)
            .setContentText(text)
            .setLargeIcon(poster(t.poster))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .addAction(0, "Play on TV", play)
            .build()
        runCatching { app.getSystemService(NotificationManager::class.java).notify(id, n) }
    }

    private suspend fun poster(url: String?): Bitmap? = url?.let {
        runCatching {
            val r = ImageLoader(app).execute(ImageRequest.Builder(app).data(it).size(256).allowHardware(false).build())
            (r as? SuccessResult)?.drawable?.toBitmap()
        }.getOrNull()
    }

    companion object {
        const val CHANNEL_ID = "episodes"
        private const val SEASON_DATES_CHANNEL = "season_dates"

        fun createChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "New episodes", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "When a show in My List has a new episode"
                    },
                )
            }
        }
    }
}
