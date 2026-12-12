package app.tvremote.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.delay
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.MOVIE_KEY
import app.tvremote.devices.Phase
import app.tvremote.devices.Release
import app.tvremote.devices.Schedule
import app.tvremote.devices.SavedTitle
import app.tvremote.devices.SeriesData
import app.tvremote.devices.SeriesStatus
import coil.compose.AsyncImage
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * My List, sorted by what's soonest: new episodes ready now, then what's coming up by date,
 * then shows that aren't out yet, then everything you're caught up on, then movies.
 */
@Composable
fun LibraryScreen(hub: DeviceHub, onOpen: (TitleRef) -> Unit) {
    val items by hub.library.items.collectAsState()
    // Watched marks moved to TMDB's episode numbers: say what changed, once.
    val numberingReport by hub.library.numberingReport.collectAsState()
    var reportSeen by remember { mutableIntStateOf(hub.library.numberingReportSeen) }
    if (numberingReport.size > reportSeen) {
        val close = { hub.library.markNumberingReportSeen(); reportSeen = numberingReport.size }
        AppDialog(
            onDismissRequest = close,
            title = { Text("Episode numbers updated") },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("My List now uses one episode list for every show. Where a show's seasons were numbered differently, your watched episodes moved with them:")
                    numberingReport.drop(reportSeen).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            },
            confirmButton = { AppButton(style = ButtonStyle.Quiet, onClick = close) { Text("Got it") } },
        )
    }
    val snapshotReady by hub.library.snapshotReady.collectAsState()
    // Start from what My List showed last time (kept on the phone), so the page draws at once,
    // then check every title in the background and update the page in one go.
    val data = remember { mutableStateMapOf<String, SeriesData>() }
    val failed = remember { mutableStateMapOf<String, Boolean>() }
    var refreshTick by remember { mutableIntStateOf(0) }
    // Movies: the same availability answer as Soon and title pages (coming with a date, or out).
    val movieState = remember { mutableStateMapOf<String, DeviceHub.Availability>() }
    // Fill in from the snapshot before the first frame when it's already read (it usually is).
    remember(snapshotReady, items.map { it.id }) {
        items.forEach { t ->
            if (t.id !in data) hub.library.cached(t.id)?.let { data[t.id] = it }
            if (t.id !in movieState) hub.library.cachedMovie(t.id)?.let { movieState[t.id] = it }
        }
        0
    }
    // With nothing saved from before, show placeholders until every show is in, instead of drawing
    // a half-sorted page that reshuffles. A slow show doesn't hold it up for more than a few seconds.
    var gaveUpWaiting by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(8000); gaveUpWaiting = true }

    LaunchedEffect(items.map { it.id }, refreshTick) {
        coroutineScope {
            items.filter { !it.isSeries }.map { t ->
                async { runCatching { hub.library.movieAvailability(t) }.getOrNull()?.let { movieState[t.id] = it } }
            }.awaitAll()
            // Posters and ids for every saved title, shows and movies alike, from the shared record.
            items.filter { it.poster == null || it.imdbId == null }.map { t -> async { runCatching { hub.library.refreshInfo(t) } } }.awaitAll()
        }
    }
    LaunchedEffect(items.map { it.id }, refreshTick, snapshotReady) {
        if (!snapshotReady) return@LaunchedEffect
        val refresh = refreshTick > 0
        // Shows already on the page (from last time) are updated together at the end, so the page
        // doesn't reshuffle under your finger while each one comes in. New ones appear as they load.
        val shown = data.keys.toSet()
        val updates = java.util.concurrent.ConcurrentHashMap<String, SeriesData>()
        // Shows already on the page are re-checked a few at a time, so a title page you open
        // meanwhile isn't stuck behind thirty background checks. New ones load all at once.
        val quiet = kotlinx.coroutines.sync.Semaphore(3)
        coroutineScope {
            items.filter { it.isSeries && (refresh || it.id !in data || !hub.library.isFresh(it.id)) }.map { t ->
                async {
                    suspend fun load() = hub.library.episodes(t.id, t.imdbId, t.title, refresh = refresh, allowPaid = false, announce = false)
                    runCatching { if (t.id in shown) quiet.withPermit { load() } else load() }
                        .onSuccess { if (t.id in shown) updates[t.id] = it else data[t.id] = it; failed.remove(t.id) }
                        // A show still showing last time's answer keeps it; only a show with nothing to show is marked.
                        .onFailure { if (t.id !in data) failed[t.id] = true }
                }
            }.awaitAll()
        }
        // The newest answer for each show (a change you made meanwhile may have rebuilt it again).
        updates.forEach { (id, d) -> val now = hub.library.cached(id) ?: d; if (data[id] != now) data[id] = now }
    }
    // A show rebuilt by something you did (recording on or off, its page loading newer data) shows
    // here at once, so My List and the title page never disagree.
    LaunchedEffect(Unit) {
        hub.library.rebuilt.collect { id ->
            hub.library.cached(id)?.let { if (data[id] != it) data[id] = it }
            hub.library.cachedMovie(id)?.let { if (movieState[id] != it) movieState[id] = it }
        }
    }
    LaunchedEffect(Unit) { hub.library.reloaded.collect { refreshTick++ } }

    // Everything below is plain values computed once per composition.
    val series = items.filter { it.isSeries }
    val pending = series.filter { it.id !in data && it.id !in failed }
    val firstLoad = pending.isNotEmpty() && !gaveUpWaiting && (!snapshotReady || pending.size > series.size / 4)
    if (firstLoad) { LibrarySkeleton(); return }
    val statuses: Map<String, SeriesStatus> = series.mapNotNull { t -> data[t.id]?.let { t.id to hub.library.status(t, it) } }.toMap()
    fun st(t: SavedTitle) = statuses[t.id]
    val ready = series.filter { st(it)?.phase == Phase.READY }
        .sortedByDescending { st(it)?.unwatched?.lastOrNull()?.airDate ?: LocalDate.MIN }
    // Grouped by what you can do, never by how a season is released (that's a line on the card):
    //  Continue watching = episodes waiting for you (newest first), whatever the release style.
    //  Up to date        = caught up on a show that's still airing, by when the next episode comes.
    fun stillAiring(x: SeriesStatus?) = x != null && x.released && x.upcoming != null && x.upcoming.number != 1
    val upToDate = series.filter { t -> val x = st(t); x?.phase == Phase.UPCOMING && stillAiring(x) }
        .sortedBy { st(it)?.nextDate }
    val airing = upToDate
    fun coming(t: SavedTitle) = movieState[t.id] as? DeviceHub.Availability.Coming
    // Coming up: premieres only (new seasons and new shows), by date.
    val upcoming = series.filter { t ->
        val x = st(t)
        t !in airing && (x?.phase == Phase.UPCOMING || (x?.phase == Phase.NOT_RELEASED && x.nextDate != null))
    }.sortedBy { st(it)?.nextDate }
    // Only shows with no date at all are left here.
    val notOut = series.filter { st(it)?.phase == Phase.NOT_RELEASED && st(it)?.nextDate == null }
        .sortedBy { it.title.lowercase() }
    // Caught up only when confirmed: everything watched and nothing scheduled. A show that couldn't
    // be checked is never assumed caught up; it waits in its own small row until it can be.
    val caughtUp = series.filter { val p = st(it)?.phase; p == Phase.CAUGHT_UP || p == Phase.ENDED }
        .filter { it !in ready && it !in airing && it !in upcoming && it !in notOut }
        .sortedWith(compareBy({ st(it)?.phase == Phase.ENDED }, { it.title.lowercase() }))
    val unchecked = series.filter { it !in pending && st(it) == null }
    // Anything with a date that didn't fit a row above still belongs with what's coming.
    val strayDated = series.filter { t -> val x = st(t); x != null && x.nextDate != null && x.phase == Phase.UPCOMING && t !in airing && t !in upcoming }
    // Movies have their own sections: coming (by date), ready on your apps, and the rest.
    val allMovies = items.filter { !it.isSeries }
    val moviesComing = allMovies.filter { coming(it) != null }.sortedBy { coming(it)?.date }
    fun playable(t: SavedTitle) = (movieState[t.id] as? DeviceHub.Availability.Streaming)?.options?.firstOrNull { it.included }
    fun watchedMovie(t: SavedTitle) = MOVIE_KEY in t.watched
    val moviesReady = allMovies.filter { playable(it) != null && !watchedMovie(it) && it !in moviesComing }.sortedByDescending { it.addedAt }
    val moviesWatched = allMovies.filter { watchedMovie(it) && it !in moviesComing }.sortedBy { it.title.lowercase() }
    val movies = allMovies.filter { it !in moviesComing && it !in moviesReady && it !in moviesWatched }.sortedBy { it.title.lowercase() }
    // All, Shows and Movies are pages you swipe between, under the same big titles as Discover.
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { 3 })
    val filters = listOf("all", "tv", "movie")
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            PageTabs(listOf("All", "Shows", "Movies"), pager, Modifier.weight(1f))
            if (series.isNotEmpty()) IconButton(onClick = { refreshTick++ }) {
                Icon(Icons.Rounded.Refresh, "Check for new episodes", tint = Palette.TextDim)
            }
            // Where Play goes: a round TV button, green dot when that room's TV is on.
            PlayTargetButton(hub, Modifier.padding(end = 12.dp))
        }
        androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 2, key = { it }) { page ->
            val filter = filters[page]
            val showShows = filter != "movie"
            val showMovies = filter != "tv"
            // On All, shows and movies share sections; a small tag on the poster says which is which.
            fun tagFor(t: SavedTitle) = if (filter != "all") null else if (t.isSeries) "SHOW" else "MOVIE"
            // Continue = shows you've started. Start = shows you saved but haven't begun, and movies ready to play.
            fun started(t: SavedTitle) = t.watched.any { it != MOVIE_KEY }
            val readyNow = if (showShows) ready.filter { started(it) } else emptyList()
            val startNow = (if (showShows) ready.filterNot { started(it) } else emptyList()) + (if (showMovies) moviesReady else emptyList())
            // Everything with a date that you have nothing waiting on, shows and movies alike. Within a week
            // it's "This week" (soonest first); later dates wait in Coming up and slide over as they near.
            fun dateOf(t: SavedTitle) = if (t.isSeries) st(t)?.nextDate else coming(t)?.date
            val dated = ((if (showShows) (upToDate + upcoming + strayDated).distinct() else emptyList()) + (if (showMovies) moviesComing else emptyList()))
                .filter { dateOf(it) != null }.sortedBy { dateOf(it) }
            fun daysTo(t: SavedTitle) = dateOf(t)?.let { ChronoUnit.DAYS.between(LocalDate.now(), it) } ?: Long.MAX_VALUE
            val thisWeekRow = dated.filter { daysTo(it) <= 7 }
            val comingAll = dated.filter { daysTo(it) > 7 }
            val doneAll = (if (showShows) caughtUp else emptyList()) + (if (showMovies) moviesWatched else emptyList())

            val newCount = if (!showShows) 0 else ready.sumOf { st(it)?.unwatched?.size ?: 0 }
            val thisWeek = thisWeekRow.size


            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (items.isNotEmpty()) item {
                    Text(
                        listOfNotNull(
                            if (!showShows) "${allMovies.size} movie${if (allMovies.size == 1) "" else "s"}"
                            else if (newCount > 0) "$newCount new episode${if (newCount == 1) "" else "s"}" else "You're all caught up",
                            if (thisWeek > 0) "$thisWeek coming this week" else null,
                        ).joinToString(" · "),
                        color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (items.isNotEmpty() && ((filter == "tv" && series.isEmpty()) || (filter == "movie" && allMovies.isEmpty()))) item {
                    Text(
                        if (filter == "tv") "No shows saved yet. Tap the bookmark on a show in Discover." else "No movies saved yet. Tap the bookmark on a movie in Discover.",
                        color = Palette.TextDim, modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
                if (items.isEmpty()) item {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 24.dp).clip(RoundedCornerShape(22.dp)).background(Palette.Surface).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("Nothing saved yet", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Search in Discover and tap the bookmark on a show or movie. New episodes and air dates will show up here.",
                            color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                // Every section is a row of posters, like the Apple TV app: what it is at a glance,
                // one badge on the poster for the thing that matters, two short lines underneath.
                // Ready to watch: shows with a batch waiting and movies on your apps, side by side.
                if (readyNow.isNotEmpty()) {
                    item { Header(if (filter == "movie") "READY TO WATCH" else "CONTINUE WATCHING", readyNow.size) }
                    item {
                        PosterRow(readyNow) { t, m ->
                            if (!t.isSeries) {
                                val opt = playable(t) ?: return@PosterRow
                                PosterCard(
                                    t.poster, t.title, modifier = m, tag = tagFor(t),
                                    line1 = "On ${opt.serviceName}", line2 = listOfNotNull("Movie", t.year?.toString()).joinToString(" · "),
                                    onClick = { onOpen(t.toRef()) },
                                )
                                return@PosterRow
                            }
                            val s = st(t) ?: return@PosterRow
                            val ep = s.nextUp ?: return@PosterRow
                            val date = s.nextDate?.takeIf { stillAiring(s) }
                            val n = s.unwatched.size
                            PosterCard(
                                t.poster, t.title, modifier = m, tag = tagFor(t),
                                line1 = if (n > 1) "$n to watch" else "1 to watch", line1Color = Palette.Accent,
                                // How it's released is a detail, not a section.
                                line2 = "Next: ${ep.code} · " + releaseLabel(s),
                                // The strip keeps the next episode's date while the season is still airing.
                                badge = date?.let { dateBadge(it) } ?: "$n NEW",
                                badgeColor = if (date == null || ChronoUnit.DAYS.between(LocalDate.now(), date) <= 7) Palette.Accent else Palette.SurfaceHighest,
                                onClick = { onOpen(t.toRef()) },
                            )
                        }
                    }
                }
                // This week: everything arriving in the next 7 days, soonest first.
                if (thisWeekRow.isNotEmpty()) {
                    item { Header("THIS WEEK", thisWeekRow.size) }
                    item {
                        PosterRow(thisWeekRow) { t, m ->
                            val date = dateOf(t) ?: return@PosterRow
                            if (!t.isSeries) {
                                val c = coming(t)
                                PosterCard(
                                    t.poster, t.title, modifier = m, tag = tagFor(t),
                                    line1 = c?.tvChannel?.let { "YouTube TV · $it" } ?: c?.option?.let { "On ${it.serviceName}" } ?: "Movie", line2 = if (c?.option != null || c?.tvChannel != null) "Movie" else null,
                                    badge = dateBadge(date), badgeColor = Palette.Accent,
                                    onClick = { onOpen(t.toRef()) },
                                )
                                return@PosterRow
                            }
                            val s = st(t) ?: return@PosterRow
                            val next = s.upcoming
                            PosterCard(
                                t.poster, t.title, modifier = m, tag = tagFor(t),
                                line1 = when {
                                    !s.released -> "Series premiere"
                                    next != null && next.number == 1 -> "Season ${next.season} premiere"
                                    next != null -> "Next: ${next.code}"
                                    else -> "New episodes"
                                },
                                line2 = yttvLine(next) ?: if (stillAiring(s)) "✓ Up to date" else null,
                                line2Color = if (yttvLine(next) != null) Palette.TextDim else Palette.Green,
                                badge = dateBadge(date), badgeColor = Palette.Accent,
                                corner = if (!s.released) "NEW SHOW" else null,
                                onClick = { onOpen(t.toRef()) },
                            )
                        }
                    }
                }
                if (startNow.isNotEmpty()) {
                    item { Header(if (filter == "movie") "READY TO WATCH" else "START WATCHING", startNow.size) }
                    item {
                        PosterRow(startNow) { t, m ->
                            if (!t.isSeries) {
                                val opt = playable(t) ?: return@PosterRow
                                PosterCard(
                                    t.poster, t.title, modifier = m, tag = tagFor(t),
                                    line1 = "On ${opt.serviceName}", line2 = listOfNotNull("Movie", t.year?.toString()).joinToString(" · "),
                                    onClick = { onOpen(t.toRef()) },
                                )
                                return@PosterRow
                            }
                            val s = st(t) ?: return@PosterRow
                            val ep = s.nextUp ?: return@PosterRow
                            val date = s.nextDate?.takeIf { stillAiring(s) }
                            val n = s.unwatched.size
                            PosterCard(
                                t.poster, t.title, modifier = m, tag = tagFor(t),
                                line1 = if (n > 1) "$n episodes" else "1 episode", line1Color = Palette.Accent,
                                // How it's released is a detail, not a section.
                                line2 = "Starts at ${ep.code} · " + releaseLabel(s),
                                // The strip keeps the next episode's date while the season is still airing.
                                badge = date?.let { dateBadge(it) } ?: "$n NEW",
                                badgeColor = if (date == null || ChronoUnit.DAYS.between(LocalDate.now(), date) <= 7) Palette.Accent else Palette.SurfaceHighest,
                                onClick = { onOpen(t.toRef()) },
                            )
                        }
                    }
                }
                // Coming up: show premieres and movies on their way, in one row by date.
                if (comingAll.isNotEmpty()) {
                    item { Header(if (filter == "movie") "COMING SOON" else "COMING UP", comingAll.size) }
                    item {
                        PosterRow(comingAll) { t, m ->
                            if (!t.isSeries) {
                                val c = coming(t) ?: return@PosterRow
                                PosterCard(
                                    t.poster, t.title, modifier = m, tag = tagFor(t),
                                    line1 = c.tvChannel?.let { "YouTube TV · $it" } ?: c.option?.let { "On ${it.serviceName}" } ?: "Movie",
                                    line2 = if (c.option != null || c.tvChannel != null) "Movie" else "Streaming date",
                                    badge = dateBadge(c.date),
                                    badgeColor = if (ChronoUnit.DAYS.between(LocalDate.now(), c.date) <= 7) Palette.Accent else Palette.SurfaceHighest,
                                    onClick = { onOpen(t.toRef()) },
                                )
                                return@PosterRow
                            }
                            val s = st(t) ?: return@PosterRow
                            val date = s.nextDate
                            val next = s.upcoming
                            val soon = date != null && ChronoUnit.DAYS.between(LocalDate.now(), date) <= 7
                            PosterCard(
                                t.poster, t.title, modifier = m, tag = tagFor(t),
                                line1 = when {
                                    !s.released -> "Series premiere"
                                    next != null && next.number == 1 -> "S${next.season} premiere"
                                    next != null -> "Next: ${next.code}"
                                    else -> "New episodes"
                                },
                                line2 = yttvLine(next) ?: s.schedule?.label ?: "Schedule TBA",
                                badge = date?.let { dateBadge(it) }, badgeColor = if (soon) Palette.Accent else Palette.SurfaceHighest,
                                corner = if (!s.released) "NEW SHOW" else null,
                                onClick = { onOpen(t.toRef()) },
                            )
                        }
                    }
                }
                if (showShows && notOut.isNotEmpty()) {
                    item { Header("NO DATE YET", notOut.size) }
                    item {
                        PosterRow(notOut) { t, m ->
                            PosterCard(t.poster, t.title, modifier = m, tag = tagFor(t), line1 = "New show", line2 = "Date TBA", corner = "NEW SHOW", onClick = { onOpen(t.toRef()) })
                        }
                    }
                }
                if (doneAll.isNotEmpty()) {
                    item { Header(when (filter) { "movie" -> "WATCHED"; "tv" -> "CAUGHT UP"; else -> "CAUGHT UP & WATCHED" }, doneAll.size) }
                    item { SmallPosterStrip(doneAll) { onOpen(it.toRef()) } }
                }
                if (showShows && unchecked.isNotEmpty()) {
                    item { Header("COULDN'T CHECK", unchecked.size) }
                    item { SmallPosterStrip(unchecked) { onOpen(it.toRef()) } }
                }
                if (showMovies && movies.isNotEmpty()) {
                    item { Header("NOT ON YOUR APPS", movies.size) }
                    item { SmallPosterStrip(movies) { onOpen(it.toRef()) } }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

fun SavedTitle.toRef() = TitleRef(id, title, imdbId, poster, isSeries, year)

/**
 * The card's YouTube TV line for an episode that airs on one of your channels before it streams:
 * "YouTube TV · NBC" when you record it (the badge has its day), else "NBC Sat · YouTube TV"
 * (the badge has the streaming day).
 */
private fun yttvLine(ep: app.tvremote.devices.EpisodeItem?): String? {
    val ch = ep?.tvChannel ?: return null
    val tv = ep.tvDate ?: return null
    return if (ep.airDate == tv) "YouTube TV · $ch" else "$ch ${tv.format(DateTimeFormatter.ofPattern("EEE"))} · YouTube TV"
}

private val monthFormat = DateTimeFormatter.ofPattern("MMM")
private val dowFormat = DateTimeFormatter.ofPattern("EEE")

/** "Today", "Tomorrow", "In 4 days", "In 3 weeks", "In 5 months". */
fun relativeDays(d: LocalDate): String {
    val days = ChronoUnit.DAYS.between(LocalDate.now(), d)
    return when {
        days < 0 -> friendlyDate(d)
        days == 0L -> "Today"
        days == 1L -> "Tomorrow"
        days < 14 -> "In $days days"
        days < 60 -> "In ${days / 7} weeks"
        else -> "In ${days / 30} months"
    }
}

@Composable
private fun Header(text: String, count: Int) {
    // A section title you can't scroll past: an accent bar, a bold sentence-case title and the
    // count in a small pill, with room above so each section reads as its own block.
    val title = text.lowercase().replaceFirstChar { it.uppercase() }
    Row(Modifier.padding(top = 18.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 4.dp, height = 20.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Accent))
        Spacer(Modifier.width(10.dp))
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Palette.Text, letterSpacing = (-0.2).sp)
        Spacer(Modifier.width(10.dp))
        Text(
            "$count", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextDim,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Palette.SurfaceHighest).padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun ReadyCard(hub: DeviceHub, t: SavedTitle, st: SeriesStatus, onOpen: () -> Unit) {
    val ep = st.nextUp ?: return
    val best = ep.options.firstOrNull()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Palette.Surface)
            .border(1.dp, Palette.Outline.copy(alpha = 0.6f), RoundedCornerShape(22.dp))
            .clickable(onClick = onOpen).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row {
            Poster(t.poster, t.title, 64)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(8.dp))
                    val weekly = st.release == Release.WEEKLY || st.release == Release.IN_PARTS
                    if (st.unwatched.size > 1) Badge("${st.unwatched.size} ${if (weekly) "NEW" else "LEFT"}") else if (ep.isNew) Badge("NEW")
                }
                Text("${ep.code} · ${ep.title}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                Text(
                    listOfNotNull(ep.airDate?.let { "Out ${friendlyDate(it)}" }, best?.serviceName).joinToString(" · "),
                    color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Progress(st.watchedCount, st.airedCount)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (best != null) Box(Modifier.weight(1f)) { PlayPill(best) { Guard.play(hub, "Play ${t.title}") { hub.library.play(t.id, t.title, ep, best) } } }
            Box(
                Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(Palette.SurfaceHigh)
                    .clickable { hub.library.setWatched(t.id, listOf(ep.key), true) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Check, "Mark ${ep.code} watched", tint = Palette.Text) }
        }
    }
}

/** Watched-so-far bar with "5 of 8". */
@Composable
private fun Progress(watched: Int, total: Int) {
    if (total <= 0) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.SurfaceHighest)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(watched.toFloat() / total).clip(RoundedCornerShape(2.dp)).background(Palette.Accent))
        }
        Spacer(Modifier.width(8.dp))
        Text("$watched of $total", color = Palette.TextDim, fontSize = 11.sp)
    }
}

/** A coming-up or not-out-yet show, with a calendar tile for its date. */
/**
 * One quiet row: poster, title, one line of what/how, and the when on the right.
 * Status that used to be pills is plain text, with a colored dot only where it matters.
 */
@Composable
private fun DatedRow(t: SavedTitle, st: SeriesStatus, onOpen: () -> Unit) {
    val next = st.upcoming
    val date = st.nextDate
    val what = when {
        !st.released && (next == null || next.season <= 1) -> null // "New show" says it
        next != null && next.number == 1 -> "Season ${next.season} premiere"
        next != null -> next.code + (next.title.takeUnless { it.startsWith("Episode ") }?.let { " · $it" } ?: "")
        else -> "New episodes"
    }
    val how = when {
        st.schedule != null -> st.schedule.label
        st.release == Release.WEEKLY || st.release == Release.IN_PARTS -> st.release?.label
        else -> null
    }
    val soon = date != null && ChronoUnit.DAYS.between(LocalDate.now(), date) <= 7
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Poster(t.poster, t.title, 44)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!st.released) {
                    Box(Modifier.size(6.dp).clip(RoundedCornerShape(50)).background(Palette.Amber))
                    Spacer(Modifier.width(5.dp))
                    Text("New show", color = Palette.Amber, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    if (how != null) Text(" · ", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    listOfNotNull(what, how).joinToString(" · "),
                    color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                date?.let { relativeDays(it) } ?: "TBA",
                color = if (soon) Palette.Accent else Palette.Text,
                style = MaterialTheme.typography.labelLarge, maxLines = 1,
            )
            Text(
                // This week: the time it's out ("8:29 PM"), not just the day.
                next?.outAt?.takeIf { soon && next.outDay == date && !next.aired }?.let { clockTime(it) }
                    ?: date?.let { shortDate(it) } ?: (t.year?.takeIf { it > LocalDate.now().year }?.let { "$it" } ?: ""),
                color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1,
            )
        }
    }
}

private val shortDateFormat = DateTimeFormatter.ofPattern("EEE, MMM d")
private val farDateFormat = DateTimeFormatter.ofPattern("MMM d, yyyy")
private fun shortDate(d: LocalDate): String =
    if (ChronoUnit.DAYS.between(LocalDate.now(), d) > 300) d.format(farDateFormat) else d.format(shortDateFormat)

@Composable
private fun DateTile(date: LocalDate?) {
    Column(
        Modifier.width(52.dp).clip(RoundedCornerShape(12.dp)).background(Palette.SurfaceHigh).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (date == null) {
            Text("TBA", fontWeight = FontWeight.Bold, color = Palette.TextDim, modifier = Modifier.padding(vertical = 8.dp))
        } else {
            val farOff = ChronoUnit.DAYS.between(LocalDate.now(), date) > 180
            Text(
                (if (farOff) monthFormat else dowFormat).format(date).uppercase(),
                fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Palette.Red, letterSpacing = 0.5.sp,
            )
            Text(if (farOff) "${date.year}" else "${date.dayOfMonth}", fontSize = if (farOff) 15.sp else 20.sp, fontWeight = FontWeight.Bold)
            if (!farOff) Text(monthFormat.format(date).uppercase(), fontSize = 10.sp, color = Palette.TextDim)
        }
    }
}

/** Several short rows in one rounded panel, separated by hairlines. */
@Composable
private fun Group(titles: List<SavedTitle>, row: @Composable (SavedTitle) -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Palette.Surface)) {
        titles.forEachIndexed { i, t ->
            row(t)
            if (i < titles.lastIndex) Box(Modifier.padding(start = 66.dp).fillMaxWidth().height(1.dp).background(Palette.Outline.copy(alpha = 0.6f)))
        }
    }
}

@Composable
private fun CompactRow(t: SavedTitle, subtitle: String, release: Release? = null, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Poster(t.poster, t.title, 44)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
        if (release != null && release != Release.ENDED) { Spacer(Modifier.width(8.dp)); ReleaseTag(release) }
    }
}

@Composable
private fun Poster(url: String?, title: String, widthDp: Int) {
    PosterArt(url, title, Modifier.width(widthDp.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(Palette.SurfaceHigh))
}

/** Tiny "Airing weekly" / "All episodes out" tag with a colored dot. */
@Composable
fun ReleaseTag(release: Release?) {
    // "All episodes out" says nothing the sections don't already say, so it isn't shown.
    if (release == null || release == Release.ALL_OUT) return
    val color = when (release) {
        Release.WEEKLY, Release.IN_PARTS -> Palette.Green
        Release.ALL_OUT -> Palette.Accent
        Release.NOT_OUT -> Palette.Amber
        Release.ENDED -> Palette.TextDim
    }
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.13f)).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(RoundedCornerShape(50)).background(color))
        Spacer(Modifier.width(5.dp))
        Text(release.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
    }
}

/** Second, outlined tag: how an upcoming season or show will come out. */
@Composable
fun ScheduleTag(schedule: Schedule?) {
    schedule ?: return
    val color = if (schedule == Schedule.TBA) Palette.TextDim else Palette.Text
    Text(
        schedule.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1, softWrap = false,
        modifier = Modifier.border(1.dp, Palette.Outline, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** Poster card for a show with a whole season or batch to binge. */
@Composable
private fun BingeCard(hub: DeviceHub, t: SavedTitle, st: SeriesStatus, onOpen: () -> Unit) {
    val ep = st.nextUp ?: return
    val best = ep.options.firstOrNull()
    val dropped = st.unwatched.lastOrNull()?.airDate
    Column(Modifier.width(150.dp).clip(RoundedCornerShape(18.dp)).background(Palette.Surface).clickable(onClick = onOpen)) {
        Box {
            PosterArt(t.poster, t.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Palette.SurfaceHigh))
            Box(Modifier.align(Alignment.TopStart).padding(8.dp)) { Badge("${st.unwatched.size} LEFT") }
        }
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(t.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                (if (st.release == Release.IN_PARTS) "New batch" else "Full season") + (dropped?.let { " · ${friendlyDate(it)}" } ?: ""),
                color = Palette.TextDim, fontSize = 12.sp, maxLines = 1,
            )
            Text("Up next ${ep.code}", color = Palette.TextDim, fontSize = 12.sp, maxLines = 1)
        }
    }
}

private val badgeDow = DateTimeFormatter.ofPattern("EEE")
private val badgeMonth = DateTimeFormatter.ofPattern("MMM d")
private val badgeYear = DateTimeFormatter.ofPattern("MMM d ''yy")

/**
 * "TODAY", "TOMORROW", the weekday alone within the next 6 days ("FRI"), otherwise month and day
 * ("JAN 10"). The year shows only when the date is far enough out (or back) to be ambiguous.
 */
internal fun dateBadge(d: LocalDate): String {
    val now = LocalDate.now()
    val days = ChronoUnit.DAYS.between(now, d)
    return when {
        days == 0L -> "TODAY"
        days == 1L -> "TOMORROW"
        // This week: the weekday, with how far off it is as a clarifier ("FRI · 3 DAYS").
        days in 2..6 -> "${d.format(badgeDow)} · $days days"
        d.year != now.year && (days > 180 || days < -180) -> d.format(badgeYear)
        else -> d.format(badgeMonth)
    }.uppercase()
}

/** Active sections show every title, three across, so nothing hides off-screen. */
@Composable
private fun PosterRow(titles: List<SavedTitle>, card: @Composable (SavedTitle, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        titles.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { t -> Box(Modifier.weight(1f)) { card(t, Modifier.fillMaxWidth()) } }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Caught up and movies: small posters in one swipeable strip, out of the way. */
@Composable
private fun SmallPosterStrip(titles: List<SavedTitle>, onOpen: (SavedTitle) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(titles, key = { it.id }) { t ->
            PosterCard(t.poster, t.title, compact = true, dim = true, modifier = Modifier.width(76.dp)) { onOpen(t) }
        }
    }
}

/**
 * A poster with at most one badge on top (date, "3 NEW"), an optional corner ribbon, quick
 * actions on the poster itself, and two short lines below. Nothing else.
 */
@Composable
private fun PosterCard(
    poster: String?,
    title: String,
    line1: String? = null,
    line2: String? = null,
    line1Color: Color = Palette.Text,
    line2Color: Color = Palette.TextDim,
    badge: String? = null,
    badgeColor: Color = Palette.Accent,
    corner: String? = null,
    tag: String? = null,
    progress: Float? = null,
    dim: Boolean = false,
    compact: Boolean = false,
    modifier: Modifier = Modifier.width(124.dp),
    onClick: () -> Unit,
) {
    val corners = RoundedCornerShape(if (compact) 10.dp else 14.dp)
    Column(modifier.clip(corners).clickable(onClick = onClick)) {
        // Badges sit in a solid strip attached under the art, so they never cover the poster's title.
        Column(Modifier.fillMaxWidth().clip(corners)) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Palette.SurfaceHigh)) {
                PosterArt(poster, title, Modifier.fillMaxSize(), alpha = if (dim) 0.75f else 1f)
                if (tag != null) Text(
                    tag, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.9f), letterSpacing = 0.6.sp,
                    maxLines = 1, softWrap = false,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                        .clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
                if (corner != null) Text(
                    corner, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Color.Black, letterSpacing = 0.4.sp,
                    maxLines = 1, softWrap = false,
                    modifier = Modifier.align(Alignment.TopEnd)
                        .clip(RoundedCornerShape(bottomStart = 8.dp)).background(Palette.Amber)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                if (progress != null) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(Color.Black.copy(alpha = 0.5f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(Palette.Accent))
                }
            }
            // The date strip is always the same height and the text never shares its width,
            // so every card in a row lines up and a date is never cut short.
            if (badge != null) Box(
                Modifier.fillMaxWidth().height(if (compact) 18.dp else 22.dp).background(badgeColor)
                    .padding(horizontal = if (compact) 5.dp else 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    badge, fontSize = if (compact) 9.sp else 11.sp, fontWeight = FontWeight.ExtraBold, color = Color.White,
                    letterSpacing = 0.4.sp, maxLines = 1, softWrap = false,
                )
            }
        }
        Spacer(Modifier.height(if (compact) 4.dp else 6.dp))
        // The poster already shows the title; only the small strips repeat it as text.
        if (compact) {
            Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            return@Column
        }
        if (line1 != null) Text(line1, color = line1Color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (line2 != null) Text(line2, color = line2Color, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}


/** First-load placeholder: the page's shape with softly pulsing posters. */
@Composable
private fun LibrarySkeleton() {
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "skeleton")
    val alpha by pulse.animateFloat(
        0.35f, 0.7f,
        androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(800),
            androidx.compose.animation.core.RepeatMode.Reverse,
        ),
        label = "alpha",
    )
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(top = 8.dp)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Text("All", style = MaterialTheme.typography.headlineMedium, fontSize = 28.sp)
                Text("Shows", style = MaterialTheme.typography.headlineMedium, fontSize = 21.sp, color = Palette.TextDim)
                Text("Movies", style = MaterialTheme.typography.headlineMedium, fontSize = 21.sp, color = Palette.TextDim)
            }
            Text("Checking for new episodes…", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
        }
        repeat(2) { section ->
            Box(Modifier.padding(top = 12.dp).width(if (section == 0) 110.dp else 90.dp).height(12.dp)
                .clip(RoundedCornerShape(6.dp)).background(Palette.Surface.copy(alpha = alpha * 1.4f)))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(3) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(14.dp))
                            .background(Palette.SurfaceHigh.copy(alpha = alpha)))
                        Box(Modifier.fillMaxWidth(0.8f).height(11.dp).clip(RoundedCornerShape(6.dp)).background(Palette.Surface.copy(alpha = alpha * 1.4f)))
                        Box(Modifier.fillMaxWidth(0.5f).height(10.dp).clip(RoundedCornerShape(6.dp)).background(Palette.Surface.copy(alpha = alpha)))
                    }
                }
            }
        }
    }
}

/** "Weekly", "In parts" or "Full season": how the current season comes out, shown on the card. */
private fun releaseLabel(s: SeriesStatus): String = when (s.release) {
    Release.WEEKLY -> "Weekly"
    Release.IN_PARTS -> "In parts"
    else -> "Full season"
}
