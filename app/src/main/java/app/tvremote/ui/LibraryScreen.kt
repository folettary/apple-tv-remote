package app.tvremote.ui

import app.tvremote.devices.BackgroundWork
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * My List, sorted by what's soonest: new episodes ready now, then what's coming up by date,
 * then shows that aren't out yet, then everything you're caught up on, then movies.
 */
@Composable
fun LibraryScreen(hub: DeviceHub, onDiscover: (() -> Unit)? = null, onOpen: (TitleRef) -> Unit) {
    val items by hub.library.items.collectAsState()
    // Watched marks moved to TMDB's episode numbers: say what changed, once.
    val numberingReport by hub.library.numberingReport.collectAsState()
    var reportSeen by remember { mutableIntStateOf(hub.library.numberingReportSeen) }
    Leaving(numberingReport.takeIf { it.size > reportSeen }) { report ->
        val from = remember { reportSeen }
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
                    report.drop(from).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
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
    // Swiped down: true until every title has been checked again.
    var refreshing by remember { mutableStateOf(false) }
    fun refresh() {
        if (refreshing) return
        refreshing = true
        // Movies ask TMDB again too, not the answer from the last few hours.
        items.filter { !it.isSeries }.forEach { hub.forgetAvailability(it.id) }
        refreshTick++
    }
    // Movies: the same availability answer as Soon and title pages (coming with a date, or out).
    val movieState = remember { mutableStateMapOf<String, DeviceHub.Availability>() }
    // Movies asked this run (answered or not), so the first load can wait for them like shows.
    val moviesTried = remember { mutableStateMapOf<String, Boolean>() }
    // Fill in from the snapshot before the first frame when it's already read (it usually is).
    remember(snapshotReady, items.map { it.id }) {
        items.forEach { t ->
            if (t.id !in data) hub.library.cached(t.id)?.let { data[t.id] = it }
            if (t.id !in movieState) hub.library.cachedMovie(t.id)?.let { movieState[t.id] = it }
        }
        0
    }
    LaunchedEffect(items.map { it.id }, refreshTick) {
        coroutineScope {
            items.filter { !it.isSeries }.map { t ->
                // Already on the page (from last time): a background re-check, behind any page you open.
                val lane = if (t.id in movieState) BackgroundWork else kotlin.coroutines.EmptyCoroutineContext
                async(lane) {
                    val a = runCatching { hub.library.movieAvailability(t) }.getOrNull()
                    a?.let { movieState[t.id] = it }
                    moviesTried[t.id] = true
                    // Its running time (once) and, when it's on none of your apps, whether it's in
                    // theaters. Behind everything else: only a caption and a quiet row wait on it.
                    val nowhere = (a ?: movieState[t.id]) == DeviceHub.Availability.Unavailable
                    kotlinx.coroutines.withContext(BackgroundWork) { runCatching { hub.library.refreshMovieFacts(t, nowhere) } }
                }
            }.awaitAll()
            // Posters (looked at again once a day) and ids for every saved title, shows and movies alike.
            items.filter { it.poster == null || it.imdbId == null || hub.posterDue(it.id, it.poster) }.map { t ->
                async(if (t.poster == null) kotlin.coroutines.EmptyCoroutineContext else BackgroundWork) { runCatching { hub.library.refreshInfo(t) } }
            }.awaitAll()
        }
        if (items.none { it.isSeries }) refreshing = false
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
                    // Already on the page: a background re-check, which never holds up a page you open.
                    runCatching { if (t.id in shown) kotlinx.coroutines.withContext(BackgroundWork) { quiet.withPermit { load() } } else load() }
                        .onSuccess { if (t.id in shown) updates[t.id] = it else data[t.id] = it; failed.remove(t.id) }
                        // A show still showing last time's answer keeps it; only a show with nothing to show is marked.
                        .onFailure { if (t.id !in data) failed[t.id] = true }
                }
            }.awaitAll()
        }
        // The newest answer for each show (a change you made meanwhile may have rebuilt it again).
        updates.forEach { (id, d) -> val now = hub.library.cached(id) ?: d; if (data[id] != now) data[id] = now }
        refreshing = false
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
    // Movies wait too, so one doesn't land under Movies and then jump into Ready or Coming up.
    val movieIds = items.filter { !it.isSeries }
    val pendingMovies = movieIds.filter { it.id !in movieState && it.id !in moviesTried }
    // Cold loads can add an entire section above the visible rows when even one title finishes.
    // Give them one chance to finish together, without replacing an already open list with skeletons.
    val coldLoad = remember(snapshotReady) { data.isEmpty() && movieState.isEmpty() }
    val initialCap = maxOf(8_000L, LocalRevealCapMs.current)
    var gaveUpWaiting by remember { mutableStateOf(false) }
    var listOpened by remember { mutableStateOf(false) }
    LaunchedEffect(initialCap) {
        withContext(Dispatchers.Default) { delay(initialCap) }
        gaveUpWaiting = true
    }
    val waitingOnTitles = if (coldLoad || !snapshotReady) pending.isNotEmpty() || pendingMovies.isNotEmpty()
        else pending.size > series.size / 4 || pendingMovies.size > movieIds.size / 4
    val firstLoad = !listOpened && !gaveUpWaiting && waitingOnTitles
    // Came from the skeleton: the page fades and rises in once, instead of swapping in.
    val fromSkeleton = remember { booleanArrayOf(false) }
    if (firstLoad) { fromSkeleton[0] = true; LibrarySkeleton(hub); return }
    androidx.compose.runtime.SideEffect { listOpened = true }
    val entrance = remember { androidx.compose.animation.core.Animatable(if (fromSkeleton[0]) 0f else 1f) }
    LaunchedEffect(Unit) { entrance.animateTo(1f, androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
    // Worked out again only when a title or its data changes, not on every redraw (pull to refresh,
    // a poster loading), so a long My List stays quick.
    val statuses: Map<String, SeriesStatus> by remember {
        androidx.compose.runtime.derivedStateOf {
            items.filter { it.isSeries }.mapNotNull { t -> data[t.id]?.let { t.id to hub.library.status(t, it) } }.toMap()
        }
    }
    fun st(t: SavedTitle) = statuses[t.id]
    // A show on none of your apps (only to rent or buy) gets "Not on your apps", like movies do,
    // instead of sitting under Continue or Start watching with nothing to play.
    fun showNotOnApps(t: SavedTitle) = data[t.id]?.notOnYourApps == true && !t.recordsOnYttv &&
        st(t)?.nextUp?.options?.none { it.included } != false
    val showsOff = series.filter { st(it)?.phase == Phase.READY && showNotOnApps(it) }.sortedBy { it.title.lowercase() }
    // Newest out first: the latest episode that has come out (Start watching, and the fallback below).
    // Counted by when it's really out (a Tuesday-listed episode out 9 PM Monday is out Monday), never
    // by its listed day, which can still be tomorrow for an episode you can watch now.
    fun newestOut(t: SavedTitle): LocalDate = ArrivalOrder.newestOutDay(st(t)?.episodes.orEmpty())
    fun newestOutAt(t: SavedTitle): java.time.Instant? = ArrivalOrder.newestOutAt(st(t)?.episodes.orEmpty())
    val ready = series.filter { st(it)?.phase == Phase.READY && it !in showsOff }
        .sortedByDescending { newestOut(it) }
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
    // Paying is a way to watch it (now, or the only way it's coming): the $ on its poster, the
    // same rule as Discover, search and title pages.
    fun paidOnly(t: SavedTitle): Boolean = if (t.isSeries) showNotOnApps(t) && data[t.id]?.paidOnly == true
        else movieState[t.id]?.let(DeviceHub::isPaid) == true
    fun playable(t: SavedTitle) = (movieState[t.id] as? DeviceHub.Availability.Streaming)?.options?.firstOrNull { it.included }
    fun watchedMovie(t: SavedTitle) = MOVIE_KEY in t.watched
    // When a title just arrived (moved over from This week or Coming up), for putting it first: a show
    // when its newest episode came out, a movie when it showed up on your apps. Null once you've
    // watched it since, or after a week.
    fun arrivedAt(t: SavedTitle): java.time.Instant? =
        if (t.isSeries) ArrivalOrder.arrivedAt(newestOutAt(t), t.lastWatchedAt)
        else ArrivalOrder.arrivedAt(t.readyAt?.let(java.time.Instant::ofEpochMilli), t.lastWatchedAt)
    val moviesReady = ArrivalOrder.arrivalsFirst(
        allMovies.filter { playable(it) != null && !watchedMovie(it) && it !in moviesComing }, ::arrivedAt,
        compareByDescending { it.addedAt },
    )
    val moviesWatched = allMovies.filter { watchedMovie(it) && it !in moviesComing }.sortedBy { it.title.lowercase() }
    val movies = allMovies.filter { it !in moviesComing && it !in moviesReady && it !in moviesWatched }.sortedBy { it.title.lowercase() }
    // Movies on none of your apps that are only in theaters for now: their own quiet row.
    fun theatersSince(t: SavedTitle): LocalDate? = t.theatersSince?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    // One section opened as a full grid ("See all"): its page and its key, as "page:key".
    var seeAll by rememberSaveable { mutableStateOf<String?>(null) }
    fun closeAll() { seeAll = null }
    androidx.activity.compose.BackHandler(enabled = seeAll != null) { closeAll() }
    // All, Shows and Movies are pages you swipe between, under the same big titles as Discover.
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { 3 })
    val filters = listOf("all", "tv", "movie")
    // Decides up/down or sideways for every touch, then turns the page or moves the row (PageSwipes.kt).
    val swipes = rememberPageSwipes(pager)
    Column(Modifier.fillMaxSize()) {
        // An open section has its own title and Back, so the page titles step aside.
        androidx.compose.animation.AnimatedVisibility(seeAll == null, enter = UnfoldIn, exit = FoldOut) {
            Row(Modifier.pageSwipes(swipes).padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                PageTabs(listOf("All", "Shows", "Movies"), pager, Modifier.weight(1f))
                // What to watch tonight: only what plays now, from the page you're on.
                val shows = ready.mapNotNull { t ->
                    val ep = st(t)?.nextUp ?: return@mapNotNull null
                    val opt = ep.options.firstOrNull() ?: return@mapNotNull null
                    TonightPick(t.id, t.title, "${ep.code} · ${appName(opt)}", t.poster, open = { onOpen(t.toRef()) }) {
                        Guard.play(hub, "Play ${t.title}", t.poster) { hub.library.play(t.id, t.title, ep, opt) }
                    }
                }
                val films = moviesReady.mapNotNull { t ->
                    val opt = playable(t) ?: return@mapNotNull null
                    val length = t.runtime?.takeIf { it > 0 }?.let(::runLength)
                    TonightPick(t.id, t.title, listOfNotNull("Movie", length, appName(opt)).joinToString(" · "), t.poster, open = { onOpen(t.toRef()) }) {
                        Guard.play(hub, "Play ${t.title}", t.poster) { hub.watch(opt, t.title) }
                    }
                }
                TonightButton(when (filters[pager.currentPage]) { "tv" -> shows; "movie" -> films; else -> shows + films })
                // Where Play goes: a round TV button, green dot when that room's TV is on.
                PlayTargetButton(hub, Modifier.padding(end = 12.dp))
            }
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalPageSwipes provides swipes) {
        androidx.compose.foundation.pager.HorizontalPager(
            pager,
            Modifier.fillMaxSize().pageSwipes(swipes, enabled = seeAll == null).then(swipes.edge).testTag("reveal:open").graphicsLayer { alpha = entrance.value; translationY = (1f - entrance.value) * 8.dp.toPx() },
            beyondViewportPageCount = 2, key = { it }, userScrollEnabled = false,
        ) { page ->
            Box(propagateMinConstraints = true) {
            val filter = filters[page]
            val showShows = filter != "movie"
            val showMovies = filter != "tv"
            // Continue = shows you've started. Start = shows you saved but haven't begun, and movies ready to play.
            fun started(t: SavedTitle) = t.watched.any { it != MOVIE_KEY }
            // Continue watching, in three groups:
            //  1. Just arrived: a new episode came out in the last 7 days and you haven't watched
            //     since (what just moved over from This week), the one that came out last first.
            //     It stays up front until you play or mark something in it, or the week is over.
            //  2. What you watched most recently (Play here, a watched mark, or the Apple TV playing it).
            //  3. The rest, newest out first.
            val readyNow = if (showShows) ArrivalOrder.arrivalsFirst(
                ready.filter { started(it) }, ::arrivedAt,
                compareBy<SavedTitle> { if (it.lastWatchedAt != null) 0 else 1 }
                    .thenByDescending { it.lastWatchedAt ?: 0L }
                    .thenByDescending { newestOut(it) },
            )
                else emptyList()
            // Start watching: shows and movies together, the one you saved most recently first (a
            // premiere or movie that just arrived still goes ahead of everything).
            val startNow = ArrivalOrder.arrivalsFirst(
                (if (showShows) ready.filterNot { started(it) } else emptyList()) + (if (showMovies) moviesReady else emptyList()),
                ::arrivedAt, compareByDescending { it.addedAt },
            )
            // Everything with a date that you have nothing waiting on, shows and movies alike. Within a week
            // it's "This week" (soonest first); later dates wait in Coming up and slide over as they near.
            fun dateOf(t: SavedTitle) = if (t.isSeries) st(t)?.nextDate else coming(t)?.date
            val dated = ((if (showShows) (upToDate + upcoming + strayDated).distinct() else emptyList()) + (if (showMovies) moviesComing else emptyList()))
                .filter { dateOf(it) != null }.sortedBy { dateOf(it) }
            fun daysTo(t: SavedTitle) = dateOf(t)?.let { ChronoUnit.DAYS.between(LocalDate.now(), it) } ?: Long.MAX_VALUE
            val thisWeekRow = dated.filter { daysTo(it) <= 7 }
            val comingAll = dated.filter { daysTo(it) > 7 }
            val doneAll = (if (showShows) caughtUp else emptyList()) + (if (showMovies) moviesWatched else emptyList())
            val yttv = remember { hub.library.yttvOption() }
            // A movie's one caption: how long it runs ("2h 47m"); on the Movies page, where every card
            // is a movie, its year too ("1999 · 2h 16m").
            fun movieLine(t: SavedTitle): String {
                val length = t.runtime?.takeIf { it > 0 }?.let(::runLength)
                val year = t.year ?: hub.knownTitleInfo(t.id)?.year
                return if (filter == "movie") listOfNotNull(year?.toString(), length).joinToString(" · ").ifBlank { "Movie" } else length ?: "Movie"
            }

            // The sections you play from or look ahead with: a swipe row each, with a count and,
            // past three titles, See all (the whole section as a grid).
            // Each section's poster carries its own light (ListLights.kt).
            // Continue watching: how much of the show is behind you, as a glowing line under the poster.
            val readyCard: @Composable (SavedTitle, Modifier) -> Unit = readyCard@{ t, m ->
                val s = st(t) ?: return@readyCard
                val ep = s.nextUp ?: return@readyCard
                val date = s.nextDate?.takeIf { stillAiring(s) }
                LitCard(
                    t.poster, t.title, ListLight.Progress(showProgress(s)), modifier = m,
                    left = ep.code, right = "${s.unwatched.size} left", pair = true,
                    // You're behind, so the backlog wins: the caption has the count, and the next
                    // airing is a flag on the poster. The countdown is for caught-up shows.
                    flag = date?.let { newOn(it) },
                    apps = showApps(s, ep),
                    onClick = { onOpen(t.toRef()) },
                )
            }
            // This week: the day is over the poster (WeekRow.kt), so the caption says what's out.
            // In its See all grid there's no day above, so each card says its own.
            val weekLit: @Composable (SavedTitle, ListLight, Modifier) -> Unit = weekLit@{ t, light, m ->
                val day = if (LocalInGrid.current) dateOf(t)?.let { dayNameShort(it) } else null
                if (!t.isSeries) {
                    val c = coming(t)
                    LitCard(
                        t.poster, t.title, light, modifier = m,
                        // The app is a logo under the poster, so the caption says what it is.
                        left = c?.tvChannel ?: (if (c?.paidOnly == true) "Rent or buy" else "Movie"), right = day, pair = day != null,
                        paid = paidOnly(t), apps = withYttv(listOfNotNull(c?.option), c?.tvChannel, yttv),
                        onClick = { onOpen(t.toRef()) },
                    )
                    return@weekLit
                }
                val s = st(t) ?: return@weekLit
                val next = s.upcoming
                LitCard(
                    t.poster, t.title, light, modifier = m,
                    left = nextCaption(s, next), right = day, pair = day != null,
                    apps = withYttv(showApps(s, next), next?.tvChannel, yttv),
                    corner = if (!s.released) "NEW SHOW" else null,
                    onClick = { onOpen(t.toRef()) },
                )
            }
            val weekCard: @Composable (SavedTitle, Modifier) -> Unit = { t, m -> weekLit(t, ListLight.None, m) }
            // Start watching: still in the wrap. Nothing's begun, so the card says what you'd be
            // starting ("3 seasons", "2h 47m") rather than a backlog to catch up on.
            val startCard: @Composable (SavedTitle, Modifier) -> Unit = startCard@{ t, m ->
                if (!t.isSeries) {
                    val opt = playable(t) ?: return@startCard
                    LitCard(t.poster, t.title, ListLight.Wrap, modifier = m, left = movieLine(t), apps = listOf(opt), onClick = { onOpen(t.toRef()) })
                    return@startCard
                }
                val s = st(t) ?: return@startCard
                val ep = s.nextUp ?: return@startCard
                val date = s.nextDate?.takeIf { stillAiring(s) }
                LitCard(
                    t.poster, t.title, ListLight.Wrap, modifier = m,
                    left = showSize(s) ?: ep.code,
                    flag = date?.let { newOn(it) },
                    apps = showApps(s, ep),
                    onClick = { onOpen(t.toRef()) },
                )
            }
            // Coming up: show premieres and movies on their way, by date, each with a ring that
            // closes on the day. New shows with no date at all wait at the end, their ring unlit.
            val noDate = if (showShows) notOut else emptyList()
            val comingCard: @Composable (SavedTitle, Modifier) -> Unit = comingCard@{ t, m ->
                val c = coming(t)
                val s = st(t)
                val date = if (t.isSeries) s?.nextDate else c?.date
                val left = date?.let { ChronoUnit.DAYS.between(LocalDate.now(), it) }
                LitCard(
                    t.poster, t.title, ListLight.Ring(left?.let(::ringClosed) ?: 0f), modifier = m,
                    left = date?.let(::shortDate) ?: "Date TBA", right = left?.let(::daysLeft), pair = true,
                    apps = if (t.isSeries) (if (s != null) withYttv(showApps(s, s.upcoming), s.upcoming?.tvChannel, yttv) else emptyList())
                        else withYttv(listOfNotNull(c?.option), c?.tvChannel, yttv),
                    paid = !t.isSeries && paidOnly(t),
                    corner = if (t.isSeries && s?.released == false) "NEW SHOW" else null,
                    onClick = { onOpen(t.toRef()) },
                )
            }
            val offApps = (if (showShows) showsOff else emptyList()) + (if (showMovies) movies else emptyList())
            // Out now, but only to rent or buy: worth paying for sometimes, so it gets its own
            // row. Once one of your apps has a date it moves to Coming up (with its $).
            val rentBuy = offApps.filter(::paidOnly)
            val rentCard: @Composable (SavedTitle, Modifier) -> Unit = { t, m ->
                PosterCard(t.poster, t.title, modifier = m, line1 = "Rent or buy", paid = true, onClick = { onOpen(t.toRef()) })
            }
            val sections = listOf(
                PageSection("readyNow", "CONTINUE WATCHING", readyNow, readyCard),
                PageSection("thisWeekRow", "THIS WEEK", thisWeekRow, weekCard),
                PageSection("startNow", if (filter == "movie") "READY TO WATCH" else "START WATCHING", startNow, startCard),
                PageSection("comingAll", "COMING UP", comingAll + noDate, comingCard),
                PageSection("rentBuy", "RENT OR BUY", rentBuy, rentCard),
            ).filter { it.titles.isNotEmpty() }
            val openKey = seeAll?.takeIf { it.startsWith("$page:") }?.substringAfter(':')
            val open = sections.firstOrNull { it.key == openKey }
            // The open section emptied out (its last title moved on): back to the page.
            if (openKey != null && open == null) androidx.compose.runtime.SideEffect { seeAll = null }

            PullRefresh(refreshing, { refresh() }, Modifier.fillMaxSize()) {
            // See all: the row's posters spread out into their grid while the page around them fades,
            // and on Back they gather into the row again, which is where you left it.
            val spots = remember { UnfoldSpots() }
            val places = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            androidx.compose.animation.AnimatedContent(
                open?.key ?: "", Modifier.fillMaxSize(),
                transitionSpec = {
                    val opening = targetState.isNotEmpty()
                    androidx.compose.animation.ContentTransform(
                        if (opening) androidx.compose.animation.EnterTransition.None
                            else androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240, delayMillis = 120)),
                        if (opening) androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(180))
                            else androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(130, delayMillis = 270)),
                        targetContentZIndex = if (opening) 1f else 0f, sizeTransform = null,
                    )
                },
                label = "seeAll",
            ) { key ->
            places.SaveableStateProvider(key) {
            if (key.isNotEmpty()) {
                val open = sections.firstOrNull { it.key == key } ?: return@SaveableStateProvider
                val spread = transition.animateFloat(
                    { androidx.compose.animation.core.tween(if (targetState == androidx.compose.animation.EnterExitState.Visible) 460 else 380, easing = Motion.Glide) }, label = "spread",
                ) { if (it == androidx.compose.animation.EnterExitState.Visible) 1f else 0f }
                // The whole section, three across, under its own title and Back.
                androidx.compose.runtime.CompositionLocalProvider(LocalUnfolding provides remember(spread, spots.home) { Unfolding(spread, spots.home) }, LocalInGrid provides true) {
                LazyColumn(
                    Modifier.fillMaxSize().testTag("seeAll:${open.key}"),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = LocalUnderBar.current),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "seeAll-top") {
                        Column(Modifier.graphicsLayer { alpha = ((spread.value - 0.3f) / 0.7f).coerceIn(0f, 1f); translationY = (1f - spread.value) * 24.dp.toPx() }) {
                            BackButton { closeAll() }
                            Spacer(Modifier.height(14.dp))
                            Text(open.title.lowercase().replaceFirstChar { it.uppercase() }, style = PageTitle, color = Palette.Text)
                            Text(
                                if (open.titles.size == 1) "1 title" else "${open.titles.size} titles",
                                style = CaptionText, color = Palette.TextDim,
                            )
                        }
                    }
                    posterRows(open.key, open.titles, open.card)
                    item { Spacer(Modifier.height(24.dp)) }
                }
                }
            } else {
            // Side margins as content padding (not a clip), so swipe rows can run to the screen's edges.
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, end = 20.dp, bottom = LocalUnderBar.current), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (items.isNotEmpty() && ((filter == "tv" && series.isEmpty()) || (filter == "movie" && allMovies.isEmpty()))) item {
                    EmptyState(
                        if (filter == "tv") "No shows saved yet" else "No movies saved yet",
                        if (filter == "tv") "Tap + on a show in Discover. New episodes and air dates will show up here."
                            else "Tap + on a movie in Discover. Release dates and where to watch will show up here.",
                        Modifier.padding(top = 40.dp), icon = AppIcons.VideoLibrary,
                        action = if (onDiscover != null) "Open Discover" else null, onAction = onDiscover,
                    )
                }
                if (items.isEmpty()) item {
                    EmptyState(
                        "Nothing saved yet",
                        "Tap + on any show or movie in Discover. New episodes and air dates will show up here.",
                        Modifier.padding(top = 40.dp), icon = AppIcons.VideoLibrary,
                        action = if (onDiscover != null) "Open Discover" else null, onAction = onDiscover,
                    )
                }

                // Every section is a row of posters, like the Apple TV app: what it is at a glance,
                // one light for the thing that matters, one short line underneath.
                // The header says how many; past three, its chevron opens the whole section.
                // Your shuffle mixes, after everything you can watch now and before what's coming (MixMaker.kt).
                fun shuffles() {
                    if (filter == "movie" || items.isEmpty()) return
                    item { Header("SHUFFLES") }
                    item(key = "shuffles") { MixRow(hub) }
                }
                val beforeShuffles = sections.lastOrNull { it.key in NowSections }
                if (beforeShuffles == null) shuffles()
                for (sec in sections) {
                    // On the Movies page Ready to watch is its only playable section, so it stays a
                    // grid that already shows every title (no See all).
                    val grid = filter == "movie" && sec.key == "startNow"
                    // Headers stay unkeyed: a section that turns up above (Continue watching once a
                    // show is started) then pushes the page down instead of being scrolled past.
                    item {
                        Header(sec.title, count = sec.titles.size, onMore = if (!grid && sec.titles.size > 3) ({
                            spots.open()
                            // Opened fresh each time, from its top.
                            places.removeState(sec.key)
                            seeAll = "$page:${sec.key}"
                        }) else null)
                    }
                    if (grid) posterRows(sec.key, sec.titles, sec.card)
                    else if (sec.key == "thisWeekRow") item(key = "thisWeekRow-strip") {
                        WeekRow(sec.titles.groupBy { t -> maxOf(dateOf(t) ?: LocalDate.now(), LocalDate.now()) }.map { (d, l) -> WeekDay(d, l) }, ::stripCardWidth, spots) { t, lit, m -> weekLit(t, ListLight.Day(lit), m) }
                    }
                    else posterStrip(sec.key, sec.titles, spots, sec.card)
                    if (sec === beforeShuffles) shuffles()
                }
                // The quiet end of the page: smaller titles, small dim posters. A show that couldn't be
                // checked isn't a section of its own; it waits here with a small retry mark (pull down
                // to try again, or open it).
                val retry = if (showShows) unchecked else emptyList()
                if (doneAll.isNotEmpty() || retry.isNotEmpty()) {
                    item { Header(when (filter) { "movie" -> "WATCHED"; "tv" -> "CAUGHT UP"; else -> "CAUGHT UP & WATCHED" }, quiet = true) }
                    item { SmallPosterStrip(doneAll + retry, off = true, retry = { it in retry }) { onOpen(it.toRef()) } }
                }
                // Can't be watched anywhere yet (paid ones are in Rent or buy above), and not in theaters.
                val nowhere = offApps.filterNot(::paidOnly)
                val theaters = nowhere.filter { !it.isSeries && theatersSince(it) != null }.sortedByDescending { theatersSince(it) }
                val notOnApps = nowhere - theaters.toSet()
                if (notOnApps.isNotEmpty()) {
                    item { Header("NOT ON YOUR APPS", quiet = true) }
                    item { SmallPosterStrip(notOnApps) { onOpen(it.toRef()) } }
                }
                // Only in theaters for now: last, so one turning up never moves the page above it.
                // It moves to Coming up once one of your apps (or rent or buy) has a date.
                if (theaters.isNotEmpty()) {
                    item { Header("IN THEATERS", quiet = true) }
                    item {
                        TheatersRow(theaters.map { t -> TheaterMovie(t.id, t.title, t.poster, theatersSince(t)?.let { "In theaters since ${it.format(badgeMonth)}" } ?: "In theaters") { onOpen(t.toRef()) } })
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
            }
            }
            }
            }
            }
        }
        }
    }
}

/** One section of a My List page: its key, title, titles in order and card. */
private class PageSection(
    val key: String, val title: String, val titles: List<SavedTitle>,
    val card: @Composable (SavedTitle, Modifier) -> Unit,
)

/** The sections you can watch from now (or this week); Shuffles comes after them. */
private val NowSections = setOf("readyNow", "thisWeekRow", "startNow")

/** "Jan 6", with the year when that's far enough out to be ambiguous ("Jun 3 '28"). */
private fun shortDate(d: LocalDate): String =
    d.format(if (d.year != LocalDate.now().year && ChronoUnit.DAYS.between(LocalDate.now(), d) > 180) badgeYear else badgeMonth)

/** "2h 47m", "1h", "48m": how long a movie runs. */
internal fun runLength(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "${m}m"
        m == 0 -> "${h}h"
        else -> "${h}h ${m}m"
    }
}

/** A show you haven't started: how much there is ("3 seasons", "8 episodes"); null if nothing's out. */
private fun showSize(s: SeriesStatus): String? {
    val out = s.episodes.filter { it.aired }
    val seasons = out.map { it.season }.distinct().size
    return when {
        seasons > 1 -> "$seasons seasons"
        out.size > 1 -> "${out.size} episodes"
        out.size == 1 -> "1 episode"
        else -> null
    }
}

/**
 * A card's app logos plus YouTube TV when it airs on one of your channels there ([channel]), so
 * the foot says it with a logo instead of an unexplained dot.
 */
private fun withYttv(
    apps: List<app.tvremote.core.search.WatchOption>, channel: String?, yttv: app.tvremote.core.search.WatchOption,
): List<app.tvremote.core.search.WatchOption> =
    if (channel == null || apps.any { it.serviceId == "youtubetv" }) apps else apps + yttv

fun SavedTitle.toRef() = TitleRef(id, title, imdbId, poster, isSeries, year)

/** A card's one caption for what's next: short enough to never be cut off. */
/** The apps a show's card shows as logos: the episode's own, else the show's latest or next, else where it's coming. */
private fun showApps(s: SeriesStatus, ep: app.tvremote.devices.EpisodeItem?): List<app.tvremote.core.search.WatchOption> =
    listOfNotNull(ep, s.nextUp, s.latest, s.upcoming).firstNotNullOfOrNull { e -> e.options.filter { it.included }.takeIf { it.isNotEmpty() } } ?: s.comingOn

private fun nextCaption(s: SeriesStatus, next: app.tvremote.devices.EpisodeItem?): String = when {
    !s.released -> "Series premiere"
    next != null && next.number == 1 -> "S${next.season} premiere"
    next != null -> next.code
    else -> "New episodes"
}

/**
 * The flag on a show you're behind on: when its next episode comes out ("Tue", "Tomorrow"). The
 * flag's clock icon says "next episode", so the words stay short enough to always fit the poster.
 */
private fun newOn(d: LocalDate): String {
    val days = ChronoUnit.DAYS.between(LocalDate.now(), d)
    return when {
        days <= 0L -> "Today"
        days == 1L -> "Tomorrow"
        days in 2..6 -> d.format(badgeDow)
        d.year != LocalDate.now().year && days > 180 -> d.format(badgeYear)
        else -> d.format(badgeMonth)
    }
}

/**
 * How much of what's out you're done with, 0 to 1: the other side of "6 left". It counts the whole
 * show, not the season, so it doesn't start over at each new season's first episode.
 */
internal fun showProgress(s: SeriesStatus): Float = if (s.airedCount == 0) 0f else 1f - s.unwatched.size.toFloat() / s.airedCount

@Composable
private fun Header(text: String, quiet: Boolean = false, count: Int? = null, onMore: (() -> Unit)? = null) {
    // A section title: an accent bar, a bold sentence-case title and how many titles it holds (a
    // row only shows three and a bit). Past three, a round chevron (or the title) opens the whole
    // section. Quiet ones (the end of the page) are smaller and dim, with no count.
    val title = text.lowercase().replaceFirstChar { it.uppercase() }
    Row(
        Modifier.testTag("section:$text").fillMaxWidth().padding(top = if (quiet) 10.dp else HeaderTop, bottom = 2.dp)
            .heightIn(min = if (quiet) 0.dp else HeaderMin)
            .then(if (onMore != null) Modifier.clickable(onClick = onMore) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The title and its count take the row; the chevron keeps its own room at the end.
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 4.dp, height = if (quiet) 14.dp else 18.dp).clip(Corners.Pill)
                .background(if (quiet) Palette.SurfaceHighest else Palette.Accent))
            Spacer(Modifier.width(10.dp))
            if (quiet) Text(title, style = QuietSectionTitle, color = Palette.TextDim)
            else Text(title, style = HeaderTitle, color = Palette.Text, modifier = Modifier.weight(1f, fill = false))
            if (!quiet && count != null) {
                Spacer(Modifier.width(8.dp))
                Text("$count", style = CaptionStrong, color = Palette.TextDim, maxLines = 1, softWrap = false)
            }
        }
        if (onMore != null) {
            Spacer(Modifier.width(8.dp))
            AppIconButton(AppIcons.ChevronRight, "See all $title", size = HeaderMin, iconSize = 16.dp, tint = Palette.TextDim, onClick = onMore)
        }
    }
}

/** Section titles: a little smaller than the page's big titles, so rows sit closer together. */
private val HeaderTitle = SectionTitle.copy(fontSize = 18.sp, lineHeight = 24.sp)
private val HeaderTop = 10.dp
private val HeaderMin = 28.dp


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
        Text(release.label, style = TagText, color = color, maxLines = 1)
    }
}

/** Second, outlined tag: how an upcoming season or show will come out. */
@Composable
fun ScheduleTag(schedule: Schedule?) {
    schedule ?: return
    val color = if (schedule == Schedule.TBA) Palette.TextDim else Palette.Text
    Text(
        schedule.label, style = TagText, color = color, maxLines = 1, softWrap = false,
        modifier = Modifier.border(1.dp, Palette.Outline, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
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

/**
 * Active sections show every title, three across, so nothing hides off-screen. Each row of three
 * is its own list item, so only the rows on screen are drawn (a long My List stays quick).
 */
private fun androidx.compose.foundation.lazy.LazyListScope.posterRows(
    section: String, titles: List<SavedTitle>, card: @Composable (SavedTitle, Modifier) -> Unit,
) {
    val rows = titles.chunked(3)
    items(rows.size, key = { "$section-${rows[it].first().id}" }) { i ->
        Row(Modifier.padding(bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            rows[i].forEach { t -> Box(Modifier.weight(1f).unfolds("$section:${t.id}")) { WarmWhenShown(t.id, t.isSeries); card(t, Modifier.fillMaxWidth()) } }
            repeat(3 - rows[i].size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/**
 * Sections you can't play from yet (Coming up, Rent or buy): full cards in one row you swipe
 * sideways, so a long list never pushes the rest of the page down.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.posterStrip(
    section: String, titles: List<SavedTitle>, spots: UnfoldSpots, card: @Composable (SavedTitle, Modifier) -> Unit,
) {
    item(key = "$section-strip") {
        // Three posters and a quarter of a fourth fit before the screen's edge, so the row
        // clearly swipes (see [stripCardWidth]).
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cardWidth = stripCardWidth(maxWidth)
        val rowState = androidx.compose.foundation.lazy.rememberLazyListState()
        LazyRow(
            // Runs past the page's side margins to the screen's edges; the first poster still
            // lines up with the page. Keeps its swipes; only one that starts with the row
            // resting at its end turns the page (PageSwipes.kt).
            Modifier.requiredWidth(maxWidth + 40.dp).pageRow(rowState).testTag("strip:$section"),
            state = rowState, userScrollEnabled = false, // pageRow moves it
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(StripGap), verticalAlignment = Alignment.Top,
        ) {
            items(titles, key = { it.id }) { t ->
                WarmWhenShown(t.id, t.isSeries)
                // A title that moves up (or on to another row) lets the rest slide over.
                Box(Modifier.animateItem().then(spots.card("$section:${t.id}"))) { card(t, Modifier.width(cardWidth)) }
            }
        }
        }
    }
}

/**
 * A swipe-row poster's width on a page [pageWidth] wide (inside the 20dp side margins). The row runs
 * to the screen's right edge, so from the first poster to that edge there's pageWidth + 20dp: room for
 * three posters, three gaps and a quarter of a fourth poster, which shows the row swipes.
 * About 111dp on a 411dp-wide phone and still a little under a 3-across grid poster.
 */
private fun stripCardWidth(pageWidth: androidx.compose.ui.unit.Dp) =
    minOf((pageWidth - 20.dp) / 3, (pageWidth + 20.dp - StripGap * 3) / 3.25f)

/**
 * The quiet end of the page (caught up, watched, not on your apps): small dim posters
 * in one row that runs to the screen's edges like the others, with the same gaps. With [off] their
 * lights are off (you're done with them) until your finger is on one.
 */
@Composable
private fun SmallPosterStrip(
    titles: List<SavedTitle>,
    off: Boolean = false,
    retry: (SavedTitle) -> Boolean = { false },
    onOpen: (SavedTitle) -> Unit,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val rowState = androidx.compose.foundation.lazy.rememberLazyListState()
        LazyRow(
            Modifier.requiredWidth(maxWidth + 40.dp).pageRow(rowState),
            state = rowState, userScrollEnabled = false, // pageRow moves it
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(StripGap), verticalAlignment = Alignment.Top,
        ) {
            items(titles, key = { it.id }) { t ->
                PosterCard(
                    t.poster, t.title, compact = true, off = off, retry = retry(t),
                    modifier = Modifier.animateItem().width(76.dp),
                ) { onOpen(t) }
            }
        }
    }
}

/**
 * A plain poster: small and dim at the quiet end of the page ([compact]), or full size with the $
 * and one line below (Rent or buy). The sections with a light of their own use [LitCard].
 */
@Composable
private fun PosterCard(
    poster: String?,
    title: String,
    line1: String? = null,
    compact: Boolean = false,
    /** In the dark until it's touched. */
    off: Boolean = false,
    /** Only to rent or buy: a small gold $ coin in the foot. */
    paid: Boolean = false,
    /** Couldn't be checked: a small dim retry mark in the corner. */
    retry: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val corners = if (compact) Corners.Small else Corners.Control
    val touch = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val touched by touch.collectIsPressedAsState()
    val lit = androidx.compose.animation.core.animateFloatAsState(if (touched) 1f else 0f, androidx.compose.animation.core.tween(if (touched) 120 else 420), label = "lit")
    Column(
        modifier.clickable(touch, androidx.compose.foundation.LocalIndication.current, onClick = onClick)
            .then(if (compact) Modifier.semantics { contentDescription = title } else Modifier),
    ) {
        // Press and hold: the poster leans toward your finger and catches the light (pressTilt).
        Column(Modifier.fillMaxWidth().pressTilt(corners).clip(corners)) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Palette.SurfaceHigh)) {
                PosterArt(poster, title, Modifier.fillMaxSize().then(if (off) Modifier.lightsOff { lit.value } else Modifier), alpha = if (compact && !off) 0.75f else 1f)
                if (retry) Box(
                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp).clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(AppIcons.Refresh, "Couldn't check", Modifier.size(11.dp), tint = Palette.TextDim) }
            }
            // The foot, as on Discover: the poster's own colors, with the $ on the right.
            if (!compact) PosterFoot(poster, paid = if (paid) ({ PaidStamp(inFoot = true) }) else null)
        }
        // The poster already shows the title, so small posters carry no name under them (cut short,
        // it only added noise).
        if (line1 != null) {
            Spacer(Modifier.height(6.dp))
            Text(line1, color = Palette.TextDim, style = CaptionStrong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten())
        }
    }
}

/** When a show's next episode is out: a clock and the day, in a small glass pill that fits its text. */
@Composable
internal fun PosterFlag(text: String, modifier: Modifier) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val density = androidx.compose.ui.platform.LocalDensity.current
        val clock = with(density) {
            val textW = measurer.measure(text, TagText.copy(fontSize = 10.sp), softWrap = false, maxLines = 1).size.width.toDp()
            textW + 5.dp + 7.dp + 11.dp + 4.dp <= maxWidth
        }
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.72f))
                .border(1.dp, Palette.Accent.copy(alpha = 0.7f), RoundedCornerShape(50))
                .padding(start = if (clock) 5.dp else 7.dp, end = 7.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (clock) {
                Icon(AppIcons.Schedule, "Next episode", Modifier.size(11.dp), tint = Palette.Accent)
                Spacer(Modifier.width(4.dp))
            }
            FitText(text, Modifier.weight(1f, fill = false), style = TagText, fontSize = 10.sp, color = Palette.Text)
        }
    }
}


/** First-load placeholder: the page's own shape (rows, grid, captions) on the shared shimmer. */
@Composable
private fun LibrarySkeleton(hub: DeviceHub) {
    // The same top bar as the loaded page (titles and the TV button), so nothing shifts when it
    // loads, and below it the page's own shape: three swipe rows (Continue watching, This week, Start watching).
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { 3 })
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            PageTabs(listOf("All", "Shows", "Movies"), pager, Modifier.weight(1f))
            PlayTargetButton(hub, Modifier.padding(end = 12.dp))
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            // Card sizes as in [posterStrip] and the grid.
            val w = maxWidth
            val stripCard = stripCardWidth(w)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HeaderSkeleton(130.dp)
                StripSkeleton(w, stripCard) { TubeSkeleton() }
                HeaderSkeleton(90.dp)
                Box(Modifier.height(weekHeadHeight() - 12.dp), contentAlignment = Alignment.CenterStart) { SkeletonLines(HeaderTitle, Modifier.width(64.dp)) }
                StripSkeleton(w, stripCard) {}
                HeaderSkeleton(120.dp)
                StripSkeleton(w, stripCard) {}
            }
        }
    }
}

@Composable
private fun StripSkeleton(pageWidth: androidx.compose.ui.unit.Dp, card: androidx.compose.ui.unit.Dp, under: @Composable () -> Unit) {
    Row(Modifier.requiredWidth(pageWidth + 40.dp).padding(start = 20.dp), horizontalArrangement = Arrangement.spacedBy(StripGap)) {
        repeat(4) { CardSkeleton(Modifier.width(card), under) }
    }
}

/** The line under a Continue watching poster, before it's lit. */
@Composable
private fun TubeSkeleton() {
    Spacer(Modifier.height(TubeGap))
    Box(Modifier.fillMaxWidth().height(LineHeight).skeleton(Corners.Pill))
}

/** A section [Header]'s skeleton: its accent bar and a title line, with the same room around it. */
@Composable
private fun HeaderSkeleton(width: androidx.compose.ui.unit.Dp) {
    Row(Modifier.padding(top = HeaderTop, bottom = 2.dp).heightIn(min = HeaderMin), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 4.dp, height = 18.dp).skeleton(Corners.Pill))
        Spacer(Modifier.width(10.dp))
        SkeletonLines(HeaderTitle, Modifier.width(width))
    }
}

/** A [LitCard]'s skeleton: poster, whatever is [under] it, and the one caption line. */
@Composable
private fun CardSkeleton(modifier: Modifier, under: @Composable () -> Unit) {
    Column(modifier) {
        // The poster with its foot, in one piece like the real card.
        Column(Modifier.fillMaxWidth().skeleton(Corners.Control)) {
            Spacer(Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            Spacer(Modifier.height(PosterFootHeight))
        }
        under()
        Spacer(Modifier.height(7.dp))
        SkeletonLines(CaptionStrong, width = 0.6f)
    }
}
