package app.tvremote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.togetherWith
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.search.Show
import app.tvremote.core.search.WatchOption
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.MOVIE_KEY
import app.tvremote.devices.EpisodeItem
import app.tvremote.devices.Release
import app.tvremote.devices.SavedTitle
import app.tvremote.devices.SeriesData
import app.tvremote.devices.SeriesStatus
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** What the detail page is about; built from a search result or a saved title. */
data class TitleRef(
    val id: String,
    val title: String,
    val imdbId: String?,
    val poster: String?,
    val isSeries: Boolean,
    val year: Int?,
    val overview: String = "",
    val options: List<WatchOption> = emptyList(),
)

fun Show.toRef(options: List<WatchOption>) = TitleRef(id, title, imdbId, poster, isSeries, year, overview, options)

private val dayFormat = DateTimeFormatter.ofPattern("EEE, MMM d")
private val yearFormat = DateTimeFormatter.ofPattern("MMM d, yyyy")

/** "Today", "Yesterday", "Fri, Dec 5", or "Dec 5, 2023" for older dates. */
fun friendlyDate(d: LocalDate): String {
    val today = LocalDate.now()
    val days = ChronoUnit.DAYS.between(d, today)
    return when {
        days == 0L -> "Today"
        days == 1L -> "Yesterday"
        days == -1L -> "Tomorrow"
        d.year == today.year || days in -200..200 -> d.format(dayFormat)
        else -> d.format(yearFormat)
    }
}

private val clockFormat = DateTimeFormatter.ofPattern("h:mm a")

/** "8:29 PM", "9 PM": a moment as local clock time. */
fun clockTime(at: java.time.Instant): String {
    val t = at.atZone(java.time.ZoneId.systemDefault()).toLocalTime()
    return if (t.minute == 0) "${if (t.hour % 12 == 0) 12 else t.hour % 12} ${if (t.hour < 12) "AM" else "PM"}" else t.format(clockFormat)
}

/**
 * [friendlyDate] plus the time when it's this week: "Tonight 8:29 PM", "Tomorrow 9 PM", "Thu 6 PM".
 * [at] is the moment it's out; its local day wins over [d] (a listed day) when they differ.
 */
fun friendlyWhen(d: LocalDate, at: java.time.Instant?): String {
    at ?: return friendlyDate(d)
    val local = at.atZone(java.time.ZoneId.systemDefault())
    val day = local.toLocalDate()
    val days = ChronoUnit.DAYS.between(LocalDate.now(), day)
    if (days !in 0..6) return friendlyDate(day)
    val name = when {
        days == 0L && local.hour >= 17 -> "Tonight"
        days == 0L -> "Today"
        days == 1L -> "Tomorrow"
        else -> day.format(DateTimeFormatter.ofPattern("EEE"))
    }
    return "$name ${clockTime(at)}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShowDetail(hub: DeviceHub, ref: TitleRef, onPerson: (app.tvremote.core.search.Person) -> Unit = {}, onTitle: ((TitleRef) -> Unit)? = null, onClose: () -> Unit) {
    val saved by hub.library.items.collectAsState()
    // A title opened from search may be saved under another catalog's id: use the saved entry's
    // id so the page shows it as saved, with the same watched episodes as My List.
    val match = remember(saved, ref) { hub.library.find(ref.id, ref.imdbId, ref.title, ref.isSeries, ref.year) }
    val page = if (match != null && match.id != ref.id) ref.copy(id = match.id, imdbId = match.imdbId ?: ref.imdbId, poster = ref.poster ?: match.poster) else ref
    ShowDetailPage(hub, page, match, onPerson, onTitle, onClose)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShowDetailPage(hub: DeviceHub, ref: TitleRef, savedTitle: SavedTitle?, onPerson: (app.tvremote.core.search.Person) -> Unit, onTitle: ((TitleRef) -> Unit)?, onClose: () -> Unit) {
    val all by hub.library.items.collectAsState()
    BackHandler(onBack = onClose)
    // What My List already has for this show (loaded this session, or saved from last time), so the
    // page draws at once; a fresher answer replaces it when there is one.
    val known = remember(ref.id) { if (ref.isSeries) hub.library.cached(ref.id) else null }
    var data by remember(ref.id) { mutableStateOf(known) }
    var show by remember(ref.id) { mutableStateOf(known?.show) }
    var error by remember(ref.id) { mutableStateOf<String?>(null) }
    var season by remember(ref.id) {
        mutableIntStateOf(known?.let { d -> hub.library.status(savedTitle, d).let { st -> (st.start ?: st.nextUp ?: st.latest ?: st.upcoming)?.season } ?: d.episodes.lastOrNull()?.season } ?: -1)
    }
    var askCaughtUp by remember { mutableStateOf(false) }
    val wasBehind = remember(ref.id) { mutableStateOf(false) }
    // After ticking an episode with earlier ones unticked: (that episode, the earlier ones) to offer.
    var markEarlier by remember(ref.id) { mutableStateOf<Pair<String, List<EpisodeItem>>?>(null) }
    LaunchedEffect(markEarlier) { if (markEarlier != null) { kotlinx.coroutines.delay(10_000); markEarlier = null } }
    val scope = rememberCoroutineScope()

    // A movie's last known answer (My List keeps one for saved movies), so its card draws at once.
    val knownMovie = remember(ref.id) { if (ref.isSeries) null else hub.knownAvailability(ref.id) ?: hub.library.cachedMovie(ref.id) }
    var movieOptions by remember(ref.id) {
        mutableStateOf(when {
            knownMovie is DeviceHub.Availability.Coming -> knownMovie.paidNow
            knownMovie is DeviceHub.Availability.Streaming && ref.options.isEmpty() -> knownMovie.options
            else -> ref.options
        })
    }
    var upcoming by remember(ref.id) {
        mutableStateOf((knownMovie as? DeviceHub.Availability.Coming)?.let { it.copy(option = it.option ?: ref.options.firstOrNull { o -> o.included }) })
    }
    // The shared title record: poster and description for shows and movies alike. Null until
    // answered; done once answered (a title TMDB doesn't own answers at once with nothing).
    val knownInfo = remember(ref.id) { hub.knownTitleInfo(ref.id) }
    var info by remember(ref.id) { mutableStateOf(knownInfo) }
    var infoDone by remember(ref.id) { mutableStateOf(knownInfo != null || ref.overview.isNotBlank()) }
    LaunchedEffect(ref.id) { if (info == null) { info = runCatching { hub.titleInfo(ref.id) }.getOrNull(); infoDone = true } }
    // The main cast (TMDB titles only), from the last day's answer when there is one. Null until answered.
    var castAnswer by remember(ref.id) { mutableStateOf(hub.knownCast(ref.id)) }
    LaunchedEffect(ref.id) { if (castAnswer == null) castAnswer = runCatching { hub.cast(ref.id) }.getOrDefault(emptyList()) }
    val cast = castAnswer.orEmpty()
    // A movie's where-to-watch answer is in (or was known): until then its Play spot is a skeleton,
    // never "Not available to stream right now".
    var movieDone by remember(ref.id) { mutableStateOf(ref.isSeries || knownMovie != null) }
    // Swipe down: check again now rather than use the answer from the last few hours.
    var refreshTick by remember(ref.id) { mutableIntStateOf(0) }
    var refreshing by remember(ref.id) { mutableStateOf(false) }
    LaunchedEffect(ref.id, savedTitle?.recordsOnYttv, refreshTick) {
      val fresh = refreshTick > 0
      try {
        if (!ref.isSeries) {
            if (fresh) hub.forgetAvailability(ref.id)
            // Same answer as Soon, search and My List (free): watchable now, or when and where.
            val a = runCatching { hub.availability(ref.id, ref.imdbId) }.getOrNull()
            if (a is DeviceHub.Availability.Streaming) movieOptions = if (ref.options.isEmpty()) a.options else ref.options
            if (a !is DeviceHub.Availability.Coming) upcoming = null
            // Not out yet: no Play buttons, just when and where (the app it's coming to, if known).
            if (a is DeviceHub.Availability.Coming) {
                upcoming = a.copy(option = a.option ?: ref.options.firstOrNull { it.included })
                // Out to rent or buy until it reaches your app: those still show under the card.
                movieOptions = a.paidNow
            }
            // Only if TMDB couldn't answer: the paid catalog (saved for a month).
            if (ref.options.isEmpty() && a == null) runCatching { hub.seriesDetails(ref.id) }
                .onSuccess { show = it; movieOptions = hub.watchOptions(it.streamingOptions) }
                .onFailure { error = it.message }
            return@LaunchedEffect
        }
        try {
            val d = hub.library.episodes(ref.id, ref.imdbId, ref.title, refresh = fresh)
            // Stay on the season you're looking at when a fresher list arrives.
            if (season < 0 || d.episodes.none { it.season == season }) {
                val st = hub.library.status(savedTitle, d)
                season = (st.start ?: st.nextUp ?: st.latest ?: st.upcoming)?.season ?: d.episodes.lastOrNull()?.season ?: 1
            }
            show = d.show
            data = d
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Already showing what was known: keep it rather than swap it for an error.
            if (data == null) error = e.message ?: "Couldn't load episodes"
        }
      } finally {
        refreshing = false
        movieDone = true
      }
    }
    // Rebuilt elsewhere (My List's check, recording on or off): show the newer list here too.
    if (ref.isSeries) LaunchedEffect(ref.id) {
        hub.library.rebuilt.collect { id -> if (id == ref.id) hub.library.cached(id)?.let { if (it != data) { data = it; show = it.show } } }
    }
    // Read state once per composition. The lazy list below runs its builder later and must
    // only use these locals; mixing live state reads with captured values crashed it.
    val loaded = data
    val eps = loaded?.episodes
    val err = error
    val shownSeason = season
    // The season whose rows are drawn: the old one a moment longer, while it slides away.
    val slide = remember(ref.id) { SeasonSlide(scope) }
    val rowsSeason = slide.leaving ?: shownSeason
    val comingNow = upcoming
    // A movie only on TV that you don't record: not "coming", but the card still offers to record it.
    val tvOnly = if (ref.isSeries || comingNow != null) null else hub.tvPremiere(ref.id)
    val status = loaded?.let { hub.library.status(savedTitle, it) }
    // Episode pictures ready before a row is opened: this season's decoded in memory, the seasons
    // either side saved on the phone so switching to them is quick too (not every season: a long
    // show has a thousand episodes).
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(eps, shownSeason) {
        val list = eps ?: return@LaunchedEffect
        Prefetch.images(context, list.filter { it.season == shownSeason }.map { it.still }, toMemory = true)
        Prefetch.images(context, list.filter { it.season == shownSeason - 1 || it.season == shownSeason + 1 }.map { it.still })
    }

    // The poster it opened with stays: a second copy of the same art arriving later used to
    // replace it with a flash.
    val savedAtOpen = remember(ref.id) { savedTitle != null }
    val posterLatch = remember(ref.id) { mutableStateOf<String?>(null) }
    val posterCandidate = ref.poster ?: info?.poster ?: loaded?.poster
    val posterUrl = posterLatch.value ?: posterCandidate
    androidx.compose.runtime.SideEffect { if (posterLatch.value == null && posterCandidate != null) posterLatch.value = posterCandidate }
    // The episode the page opens on (its row starts expanded, with its still). Not started yet
    // (in My List or not): episode 1, not the newest one.
    val hero = status?.let { st -> st.start ?: if (savedTitle != null) st.nextUp ?: st.latest else st.latest }

    // Loading: one skeleton shaped like the page, held until the episodes (or where to watch),
    // description, cast and their pictures are in, at most about 0.6s; then one reveal, top to
    // bottom. Opened before (all cached): shown at once.
    val dataDone = if (ref.isSeries) loaded != null || err != null else movieDone
    val coreDone = dataDone && infoDone && castAnswer != null
    var imagesDone by remember(ref.id) { mutableStateOf(false) }
    var badStills by remember(ref.id) { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(ref.id, coreDone) {
        if (!coreDone || imagesDone) return@LaunchedEffect
        val failed = Prefetch.warm(context, listOf(posterUrl) + cast.take(6).map { it.photo } + listOf(hero?.still))
        badStills = failed
        imagesDone = true
    }
    val reveal = rememberReveal(ref.id, ready = coreDone && imagesDone, instant = dataDone, stage = Triple(dataDone, infoDone, castAnswer != null))
    val open = reveal.open

    // The picture across the season spines, on its way before you scroll down to them.
    val seasonCount = remember(eps) { eps?.distinctBy { it.season }?.size ?: 0 }
    val spineArt = rememberSpineArt(ref.id, seasonCount) { hub.widePictures(ref.id) }

    // Pull down, or Try again on an error: check again now.
    fun retry() { if (!refreshing) { refreshing = true; error = null; refreshTick++ } }
    // The page takes its poster's color (glow, progress, counts, the light across Play).
    val accent by androidx.compose.animation.animateColorAsState(rememberShowAccent(posterUrl), androidx.compose.animation.core.tween(500), label = "showAccent")
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // The top bar that frosts in once the header has scrolled away (see CollapsedTitleBar).
    val topFrost = rememberFrost()
    val motionOn = rememberMotionOn()
    androidx.compose.runtime.CompositionLocalProvider(LocalAccent provides accent) {
    Box(Modifier.fillMaxSize()) {
    PullRefresh(refreshing, { retry() }, Modifier.fillMaxSize().frostSource(topFrost).background(Palette.Background)) {
    LazyColumn(Modifier.fillMaxSize().testTag(if (open) "reveal:open" else "reveal:hold"), state = listState, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item(key = "top") {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 20.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(overArt = true, onClick = onClose)
                Spacer(Modifier.weight(1f))
                // Where Play goes, and the switch to send it to another room.
                PlayTargetButton(hub)
            }
        }
        item(key = "header") {
            Row(
                Modifier.padding(horizontal = 20.dp).testTag("section:header")
                    // The poster's color glows softly behind the header.
                    .drawBehind {
                        val r = size.width * 0.75f
                        drawCircle(
                            androidx.compose.ui.graphics.Brush.radialGradient(
                                listOf(accent.copy(alpha = 0.30f), accent.copy(alpha = 0.10f), androidx.compose.ui.graphics.Color.Transparent),
                                center = androidx.compose.ui.geometry.Offset(size.width * 0.2f, size.height * 0.35f), radius = r,
                            ),
                            radius = r, center = androidx.compose.ui.geometry.Offset(size.width * 0.2f, size.height * 0.35f),
                        )
                    }
                    // Scrolling: the header drifts up at half speed and fades, as the title moves to the top bar.
                    .graphicsLayer {
                        if (motionOn && listState.firstVisibleItemIndex == 1) {
                            val o = listState.firstVisibleItemScrollOffset.toFloat()
                            translationY = o * 0.45f
                            alpha = (1f - o / (size.height.coerceAtLeast(1f) * 0.9f)).coerceIn(0f, 1f)
                        }
                    },
            ) {
                val posterSpot = remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
                // Scrolled away or closed: no poster spot for a flight to come from.
                androidx.compose.runtime.DisposableEffect(Unit) { onDispose { TitleFlight.target.value = null } }
                FlyToMyListOnSave(savedTitle != null, posterSpot, posterUrl)
                Box(
                    Modifier.width(110.dp).aspectRatio(2f / 3f).flightSource(posterSpot)
                        .onGloballyPositioned { TitleFlight.target.value = it.boundsInWindow() }
                        .clip(Corners.Control).background(Palette.SurfaceHigh),
                ) {
                    PosterArt(posterUrl, ref.title, Modifier.fillMaxSize(), track = false)
                    // Paying is a way to watch it: the same $ as My List, Discover and search.
                    if (open) {
                        val paidHere = if (!ref.isSeries) upcoming?.let(DeviceHub::isPaid) ?: (movieOptions.isNotEmpty() && movieOptions.none { it.included })
                            else loaded?.let { it.paidOnly }
                        PaidStampFor(hub, ref.id, ref.imdbId, known = paidHere, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
                    }
                }
                Spacer(Modifier.width(16.dp))
                // At least as tall as the poster, with the buttons at its foot: tags that come in
                // with the reveal (or don't) never move My List.
                Column(Modifier.weight(1f).heightIn(min = 165.dp)) {
                    // A long title ("The Lord of the Rings: The Fellowship of the Ring") is set smaller and wraps; it's never cut.
                    WordText(ref.title, style = if (ref.title.length > 32) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium)
                    // Year and kind at once; where it airs joins them with the reveal, in a soft cross-fade.
                    val meta = listOfNotNull(ref.year?.toString(), if (ref.isSeries) "Show" else "Movie", loaded?.outlet?.takeIf { open }).joinToString(" · ")
                    androidx.compose.animation.Crossfade(meta, animationSpec = androidx.compose.animation.core.tween(220), label = "meta") { m ->
                        Text(m, color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
                    }
                    Spacer(Modifier.height(12.dp))
                    val note = when {
                            status == null -> ""
                            !status.released -> status.nextDate?.let { "Premieres ${friendlyDate(it)}" } ?: "Premiere date TBA"
                            // The next episode's day and time are on its card below, once.
                            else -> ""
                        }
                    // Shows: the release tags' place is kept while loading, so the button below doesn't move.
                    if (ref.isSeries) Revealed(reveal, order = 0, ready = status != null || err != null, skeleton = {
                        Column {
                            Box(Modifier.width(64.dp).height(lineHeightOf(TagText) + 6.dp).skeleton(RoundedCornerShape(50)))
                            Spacer(Modifier.height(4.dp))
                        }
                    }) {
                        Column {
                            if (status != null && (status.release != null || status.schedule != null)) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (!status.released) ReleaseTag(Release.NOT_OUT)
                                    if (status.schedule != null) ScheduleTag(status.schedule) else if (status.released) ReleaseTag(status.release)
                                }
                                Spacer(Modifier.height(4.dp))
                            }
                            if (note.isNotEmpty()) Text(note, color = LocalAccent.current, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.testTag("section:mylist")) { SaveButton(saved = savedTitle != null) {
                        if (savedTitle != null) hub.library.removeWithUndo(ref.id)
                        // Only ask "caught up?" when there's something out to be caught up on, and
                        // not for a show removed lately: it comes back with its watched episodes.
                        else if (ref.isSeries && (status?.airedCount ?: 0) > 0 &&
                            !hub.library.wasRemoved(ref.id, ref.imdbId, ref.title, ref.isSeries, ref.year)) askCaughtUp = true
                        else hub.library.add(asShow(ref, show))
                    } }
                }
            }
        }
        val overview = ref.overview.ifBlank { info?.overview?.takeIf { it.isNotBlank() } ?: show?.overview.orEmpty() }
        // Its three lines are kept while the description loads; gone only if there's none.
        if (overview.isNotBlank() || !open || !infoDone) item(key = "overview") {
            Revealed(
                reveal, order = 1, ready = overview.isNotBlank(), modifier = Modifier.testTag("section:overview"),
                skeleton = { SkeletonLines(MaterialTheme.typography.bodyMedium, Modifier.padding(horizontal = 20.dp), lines = 3, lastWidth = 0.7f) },
            ) {
                // Three lines, so Play shows without scrolling; tap for the rest.
                var all by remember(ref.id) { mutableStateOf(false) }
                var cut by remember(ref.id) { mutableStateOf(false) }
                Column(Modifier.padding(horizontal = 20.dp).clip(Corners.Small).clickable(enabled = cut || all) { all = !all }) {
                    Text(
                        overview, color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium,
                        maxLines = if (all) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!all) cut = it.hasVisualOverflow },
                        // More unrolls it line by line, pushing the page down with it.
                        modifier = Modifier.mayShorten().animateContentSize(androidx.compose.animation.core.tween(320, easing = Motion.Glide)),
                    )
                    if (cut || all) Text(if (all) "Less" else "More", color = LocalAccent.current, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }

        // Airs on one of your YouTube TV channels: record it there, and say so. Below the Play card,
        // so Play is the first thing on the page.
        val yttvChannel = if (!hub.prefs.hasYttv) null else if (ref.isSeries) loaded?.recordChannel
            else comingNow?.tvChannel ?: tvOnly?.first ?: "YouTube TV".takeIf { savedTitle?.recordsOnYttv == true }
        fun androidx.compose.foundation.lazy.LazyListScope.youTubeTvItem() {
            // Series: the next episode (its premiere has its own card while the show isn't out yet).
            val next = status?.takeIf { ref.isSeries && it.released }?.upcoming
            if (open && dataDone && (yttvChannel != null || next != null)) item(key = "next") {
                Revealed(reveal, order = 3, modifier = Modifier.testTag("section:next")) {
                    Box(Modifier.padding(horizontal = 20.dp)) {
                        NextEpisodeCard(
                            hub, ref, yttvChannel, savedTitle, status, next, loaded?.streamApp, loaded?.outlet,
                            movieTvDate = comingNow?.tvDate ?: tvOnly?.second,
                        )
                    }
                }
            }
        }
        // The cast card's place is kept until the cast is in; a title with no cast has none.
        fun androidx.compose.foundation.lazy.LazyListScope.castItem() {
            if (castAnswer == null || cast.isNotEmpty()) item(key = "cast") {
                Revealed(reveal, order = 4, ready = cast.isNotEmpty(), modifier = Modifier.testTag("section:cast"), skeleton = { CastRowSkeleton() }) {
                    CastRow(cast, onPerson)
                }
            }
        }

        if (!ref.isSeries) {
            if (open && err != null) item(key = "error") {
                Revealed(reveal, order = 2) { ErrorCard("Couldn't check where to watch", err, Modifier.padding(horizontal = 20.dp)) { retry() } }
            }
            val coming = upcoming
            item(key = "play") {
                Revealed(
                    reveal, order = 2, ready = movieDone, modifier = Modifier.testTag("section:play"),
                    skeleton = { MovieWatchCardSkeleton() },
                ) {
                    Box(Modifier.padding(horizontal = 20.dp)) {
                        if (coming == null) MovieWatchCard(hub, movieOptions, ref.title)
                        else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ComingCard(coming)
                            if (movieOptions.isNotEmpty()) {
                                Text("Until then, to rent or buy", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
                                WatchOptions(hub, movieOptions, ref.title)
                            }
                        }
                    }
                }
            }
            // Movies track "watched" like episodes do: a ticket you tear (Ticket.kt). It unfolds when
            // the movie is saved while you're here.
            if (savedTitle != null) item(key = "ticket") {
                val shown = remember { androidx.compose.animation.core.MutableTransitionState(savedAtOpen) }.apply { targetState = true }
                AnimatedVisibility(shown, enter = UnfoldIn, exit = FoldOut) {
                    val t: SavedTitle = savedTitle
                    Revealed(reveal, order = 3, modifier = Modifier.testTag("section:ticket"), skeleton = {
                        Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(132.dp).skeleton(Corners.Card))
                    }) {
                        MovieTicket(
                            ref.title, posterUrl, seen = MOVIE_KEY in t.watched, day = seenDay(t), stubs = remember(all, ref.id) { stubsOf(all, ref.id) },
                            modifier = Modifier.padding(horizontal = 20.dp), onOpen = onTitle?.let { open -> { open(it.toRef()) } },
                        ) { on -> hub.library.setWatched(ref.id, listOf(MOVIE_KEY), on) }
                    }
                }
            }
            youTubeTvItem()
            castItem()
        } else if (open && err != null) {
            item(key = "error") {
                Revealed(reveal, order = 2) { ErrorCard("Couldn't load the episodes", err, Modifier.padding(horizontal = 20.dp)) { retry() } }
            }
            castItem()
        } else if (eps == null || status == null || !open) {
            // Skeletons shaped like what's coming: the episode card, cast, seasons and rows.
            item(key = "play") {
                Box(Modifier.testTag("section:play")) { HeroEpisodeSkeleton(withProgress = savedTitle?.watched?.isNotEmpty() == true) }
            }
            castItem()
            item(key = "seasons") {
                BoxSetSkeleton(Modifier.testTag("section:seasons"))
            }
            items(4, key = { "row-$it" }) { i -> EpisodeRowSkeleton(if (i == 0) Modifier.testTag("section:episodes") else Modifier) }
        } else {
            run {
                val st = status
                // Top card: where you stand. Nothing watched yet (in My List or not): "Start watching"
                // with episode 1, and a line naming the newest. Behind: "Continue watching" with the
                // next one for you. Caught up: one "You're caught up" line.
                // The card below is always "Coming up". A show not out yet has its premiere card first.
                val notStarted = st.start != null
                val behind = savedTitle != null && st.nextUp != null && !notStarted
                val caughtUp = savedTitle != null && !behind && !notStarted && st.latest != null
                // Seen behind on this visit: becoming caught up now earns the drawn seal.
                if (behind) wasBehind.value = true
                if (!st.released || caughtUp || hero != null) item(key = "play") {
                    Revealed(reveal, order = 2, modifier = Modifier.testTag("section:play")) {
                        val shuffle = shuffleButton(hub, ref.id, ref.imdbId, ref.title, ref.poster, eps)
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (!st.released) NotOutCard(st, ref.options.firstOrNull { it.included } ?: st.comingOn.firstOrNull())
                            if (caughtUp) CaughtUpCard(st.latest!!, watched = st.latest.key in savedTitle!!.watched, celebrate = wasBehind.value, shuffle = shuffle)
                            else if (hero != null) HeroEpisode(
                                label = if (notStarted) "START WATCHING" else if (behind) "CONTINUE WATCHING" else "LATEST EPISODE",
                                ep = hero,
                                left = if (behind) st.unwatched.size else 0,
                                progress = if (behind) st else null,
                                note = if (notStarted) startNote(hero, st.latest) else null,
                                shuffle = shuffle,
                            ) { opt -> Guard.play(hub, "Play ${ref.title}", posterUrl) { hub.library.play(ref.id, ref.title, hero, opt) } }
                        }
                    }
                }
                youTubeTvItem()
                castItem()
                // The seasons stand on a shelf, their spines lit as far as you've watched.
                val seenKeys = savedTitle?.watched
                val boxes = eps.groupBy { it.season }.map { (s, list) ->
                    val out = list.filter { it.aired }.map { it.key }.distinct()
                    SeasonBox(s, loaded.seasonPosters[s], out.size, seenKeys?.let { w -> out.count { it in w } })
                }
                item(key = "seasons") {
                    Revealed(reveal, order = 5, modifier = Modifier.testTag("section:seasons")) {
                        BoxSet(boxes, shownSeason, posterUrl, ref.title, spineArt) { s -> if (s != season) { slide.go(from = season, to = s); season = s } }
                    }
                }
                val inSeason = eps.filter { it.season == rowsSeason && it.aired }.map { it.key }
                if (savedTitle != null && inSeason.isNotEmpty()) item(key = "mark") {
                    Revealed(reveal, order = 6) {
                        AppButton("Mark season $rowsSeason watched", Modifier.then(slide.row(0)).padding(horizontal = 20.dp), style = ButtonStyle.Secondary, small = true, pill = true, icon = AppIcons.Check) { hub.library.setWatched(ref.id, inSeason, true) }
                    }
                }
                val rows = eps.filter { it.season == rowsSeason }.distinctBy { it.key }
                itemsIndexed(rows, key = { _, it -> it.key }) { i, ep ->
                    Revealed(reveal, order = 7 + i, modifier = if (i == 0) Modifier.testTag("section:episodes") else Modifier) {
                      Column(slide.row(i + 1)) {
                        EpisodeRow(
                            ep = ep,
                            // The next episode to watch opens already expanded.
                            startExpanded = ep.key == hero?.key,
                            // Nothing to mark for an episode that isn't out yet.
                            watched = if (ep.aired) savedTitle?.watched?.contains(ep.key) else null,
                            onToggleWatched = { on ->
                                hub.library.setWatched(ref.id, listOf(ep.key), on)
                                // Ticked with earlier episodes still unticked: offer (never do) those too.
                                val seen = savedTitle?.watched.orEmpty()
                                val before = eps.filter {
                                    it.aired && it.season > 0 && it.key !in seen &&
                                        (it.season < ep.season || (it.season == ep.season && it.number < ep.number))
                                }.distinctBy { it.key }
                                markEarlier = if (on && before.isNotEmpty()) ep.key to before else null
                            },
                            onPlay = { opt -> Guard.play(hub, "Play ${ref.title}", posterUrl) { hub.library.play(ref.id, ref.title, ep, opt) } },
                            hub = hub,
                            title = ref.title,
                            // A still that failed to load isn't offered (no empty box, no row that shrinks).
                            still = ep.still?.takeIf { it !in badStills },
                            upNext = behind && ep.key == hero?.key,
                        )
                        // Slides out from under its row, and folds back up once it's answered.
                        val offer = markEarlier?.takeIf { it.first == ep.key }
                        val last = remember { arrayOf(offer) }
                        if (offer != null) last[0] = offer
                        AnimatedVisibility(offer != null, enter = UnfoldIn, exit = FoldOut) {
                            last[0]?.let { o ->
                                MarkEarlierBar(o.second, onDismiss = { markEarlier = null }) {
                                    hub.library.setWatched(ref.id, o.second.map { it.key }, true)
                                    markEarlier = null
                                }
                            }
                        }
                      }
                    }
                }
            }
        }
        item(key = "end") { Spacer(Modifier.height(32.dp + LocalUnderBar.current)) }
    }
    }
    CollapsedTitleBar(ref.title, listState, topFrost, onClose)
    }
    }

    Leaving(askCaughtUp) {
        AppDialog(
            onDismissRequest = { askCaughtUp = false },
            title = { Text("Add ${ref.title}") },
            text = { Text("Are you caught up? The app will then only flag episodes that come out from now on.") },
            confirmButton = {
                AppButton(style = ButtonStyle.Quiet, onClick = {
                    val airedKeys = data?.episodes.orEmpty().filter { it.aired }.map { it.key }.toSet()
                    hub.library.add(asShow(ref, show), airedKeys)
                    askCaughtUp = false
                }) { Text("I'm caught up") }
            },
            dismissButton = {
                AppButton(style = ButtonStyle.Quiet, onClick = { hub.library.add(asShow(ref, show)); askCaughtUp = false }) { Text("Not yet") }
            },
        )
    }
}

private fun asShow(ref: TitleRef, show: Show?): Show =
    show?.copy(imdbId = show.imdbId ?: ref.imdbId)
        ?: Show(id = ref.id, title = ref.title, imdbId = ref.imdbId, showType = if (ref.isSeries) "series" else "movie", releaseYear = ref.year)
            .let { it }

@Composable
fun SaveButton(saved: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.tactile(RoundedCornerShape(50), onClick = onClick).background(if (saved) Palette.SurfaceHigh else Palette.Text).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SaveIcon(saved, tint = if (saved) Palette.Text else Palette.Background, size = 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(if (saved) "In My List" else "My List", color = if (saved) Palette.Text else Palette.Background, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * A movie's ways to watch, in the same card as a show's Start watching / Continue watching card:
 * a small header, then the Play buttons (and rent or buy below them).
 */
@Composable
private fun MovieWatchCard(hub: DeviceHub, options: List<WatchOption>, title: String) {
    hub.prefs.changes.collectAsState().value
    val shown = shownOptions(options, hub.prefs.hidePaidWhenMine)
    val label = when {
        shown.any { it.included } -> "READY TO WATCH"
        shown.isNotEmpty() -> "RENT OR BUY"
        else -> "WHERE TO WATCH"
    }
    Column(
        Modifier.fillMaxWidth().clip(Corners.Large).background(Palette.Surface)
            .border(1.dp, Palette.Outline, Corners.Large).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(label, style = SectionLabel)
        WatchOptions(hub, options, title, inCard = true)
    }
}

/** [MovieWatchCard]'s skeleton: the same card with its header and one Play button. */
@Composable
private fun MovieWatchCardSkeleton() {
    Column(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(Corners.Large).background(Palette.Surface)
            .border(1.dp, Palette.Outline, Corners.Large).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SkeletonLines(SectionLabel, Modifier.width(120.dp), lines = 1)
        Box(Modifier.fillMaxWidth().height(52.dp).skeleton(Corners.Card))
    }
}

@Composable
fun HeroEpisode(label: String, ep: EpisodeItem, left: Int, progress: SeriesStatus? = null, note: String? = null, shuffle: (@Composable () -> Unit)? = null, onPlay: (WatchOption) -> Unit) {
    val best = ep.options.firstOrNull() ?: return
    Column(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(Corners.Large).background(Palette.Surface)
            .border(1.dp, Palette.Outline, Corners.Large).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LabelAndPill(
            label = { Text(label, style = SectionLabel) },
            pill = if (left > 0) ({ RollingCount(left) { Badge("$it TO WATCH") } }) else if (ep.isNew && note == null) ({ Badge("NEW") }) else null,
            modifier = Modifier.fillMaxWidth(),
        )
        // In full: a long title wraps ("S1 E1 · Chapter One: The Vanishing of Will Byers").
        // Marking it watched brings the next one: its title rises into place.
        androidx.compose.animation.AnimatedContent(
            "${ep.code} · ${ep.title}",
            transitionSpec = {
                (androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(340, easing = Motion.Glide)) { it / 2 } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240, delayMillis = 60))) togetherWith
                    (androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(200)) { -it / 3 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140))) using androidx.compose.animation.SizeTransform(clip = false)
            },
            label = "heroTitle",
        ) { WordText(it, style = MaterialTheme.typography.titleMedium) }
        // Disney+ numbers it another way: what to look for there.
        ep.appNote?.let { Text(it, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall) }
        if (progress != null && progress.airedCount > 0) {
            // How far behind: a bar and "3 of 15 watched · newest out is S2 E5". The bar glides when it changes.
            val done by androidx.compose.animation.core.animateFloatAsState(
                (progress.watchedCount.toFloat() / progress.airedCount).coerceIn(0f, 1f), androidx.compose.animation.core.tween(700, easing = Motion.Glide), label = "heroDone",
            )
            Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)).background(Palette.SurfaceHighest)) {
                Box(Modifier.fillMaxWidth(done).fillMaxHeight().clip(RoundedCornerShape(50)).background(LocalAccent.current))
            }
            val newest = progress.latest?.takeIf { it.key != ep.key }?.let { " · newest out is ${it.code}" } ?: " · this is the newest"
            Text(
                "${progress.watchedCount.coerceAtMost(progress.airedCount)} of ${progress.airedCount} watched$newest",
                color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
            )
        } else if (note != null) {
            Text(note, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
        } else {
            // Only a recent date says something; "Released Mar 9" on a backlog episode doesn't.
            ep.airDate?.takeIf { !it.isBefore(LocalDate.now().minusDays(7)) }?.let { Text(friendlyDate(it), color = Palette.TextDim, style = MaterialTheme.typography.bodySmall) }
        }
        Spacer(Modifier.height(6.dp))
        var choosing by remember(ep.key) { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { PlayPill(best) { if (playChoices(ep).size == 2) choosing = true else onPlay(best) } }
            shuffle?.invoke()
        }
        Leaving(choosing) { PlayChoiceDialog(ep, onDismiss = { choosing = false }) { choosing = false; onPlay(it) } }
    }
}

/**
 * The line under "Start watching · S1 E1": the newest episode out and its day ("Latest: S2 E8 ·
 * Dec 10"), so you can see the show is current. Only one episode out: its day, or "Out now".
 */
internal fun startNote(start: EpisodeItem, latest: EpisodeItem?): String {
    val newest = latest?.takeIf { it.key != start.key }
    val day = (newest ?: start).airDate?.let(::friendlyDate)
    return if (newest != null) "Latest: ${newest.code}" + (day?.let { " · $it" } ?: "") else day ?: "Out now"
}

/** [HeroEpisode]'s skeleton: the same card, line for line, so the real one lands in its place. */
@Composable
private fun HeroEpisodeSkeleton(withProgress: Boolean) {
    Column(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(Corners.Large).background(Palette.Surface)
            .border(1.dp, Palette.Outline, Corners.Large).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SkeletonLines(SectionLabel, Modifier.width(120.dp))
        // Not started: room for episode 1's title on two lines, as first episodes' often take
        // ("S1 E1 · Chapter One: The Vanishing of Will Byers"); a one-line title lands a line higher.
        SkeletonLines(MaterialTheme.typography.titleMedium, lines = if (withProgress) 1 else 2, width = 0.75f, lastWidth = 0.4f)
        // Progress bar when you've started it; the line under the title either way
        // ("3 of 15 watched" or "Latest: S2 E8 · Dec 10").
        if (withProgress) Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(5.dp).skeleton(RoundedCornerShape(50)))
        SkeletonLines(MaterialTheme.typography.bodySmall, width = 0.6f)
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(52.dp).skeleton(Corners.Card))
    }
}

/** A collapsed [EpisodeRow]'s skeleton: circle, title and date lines, play button. */
@Composable
private fun EpisodeRowSkeleton(modifier: Modifier = Modifier) {
    Row(
        modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(Corners.Card).background(Palette.Surface).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 38.dp, height = 44.dp), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.size(22.dp).skeleton(CircleShape))
        }
        Column(Modifier.weight(1f)) {
            SkeletonLines(MaterialTheme.typography.bodyLarge, width = 0.7f)
            SkeletonLines(MaterialTheme.typography.bodySmall, width = 0.45f)
        }
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(42.dp).skeleton(CircleShape))
    }
}

/** Saved and nothing left to watch: one line saying so, with the newest episode and its day. */
@Composable
private fun CaughtUpCard(latest: EpisodeItem, watched: Boolean, celebrate: Boolean = false, shuffle: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(Corners.Large).background(Palette.Surface)
            .border(1.dp, Palette.Outline, Corners.Large).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CaughtUpSeal(celebrate)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("You're caught up", style = MaterialTheme.typography.titleMedium)
            val day = latest.airDate?.let { " · ${friendlyDate(it)}" }.orEmpty()
            Text(
                "${if (watched) "Watched" else "Latest"} ${latest.code} · ${latest.title}$day",
                color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
            )
        }
        shuffle?.let { Spacer(Modifier.width(12.dp)); it() }
    }
}

/**
 * "Tonight 9 PM" with the AM/PM a little smaller and bolder, so the hour reads first. Any text
 * works; only a time's " AM" / " PM" is touched.
 */
internal fun smallMeridiem(text: String): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
    var at = 0
    Regex("(?<=\\d ?)[AP]M\\b").findAll(text).forEach { m ->
        append(text.substring(at, m.range.first))
        withStyle(androidx.compose.ui.text.SpanStyle(fontSize = androidx.compose.ui.unit.TextUnit(0.78f, androidx.compose.ui.unit.TextUnitType.Em), fontWeight = FontWeight.SemiBold, letterSpacing = 0.3.sp)) {
            append(m.value)
        }
        at = m.range.last + 1
    }
    append(text.substring(at))
}

/** "Tonight", "Tomorrow", "in 4 days", "in 3 weeks" until [at] (or [day] when there's no time); null once it's here. */
internal fun countdown(day: LocalDate?, at: java.time.Instant?): String? {
    val zone = java.time.ZoneId.systemDefault()
    if (at != null && !java.time.Instant.now().isBefore(at)) return null
    val d = at?.atZone(zone)?.toLocalDate() ?: day ?: return null
    val days = ChronoUnit.DAYS.between(LocalDate.now(), d)
    return when {
        days < 0 -> null
        days == 0L -> if ((at?.atZone(zone)?.hour ?: 0) >= 17) "Tonight" else "Today"
        days == 1L -> "Tomorrow"
        days < 14 -> "in $days days"
        days < 60 -> "in ${days / 7} weeks"
        else -> null
    }
}

/**
 * A recording you have and a streaming app that has it too: Play asks which, the preferred one
 * first. Empty when there's only one way.
 */
fun playChoices(ep: EpisodeItem): List<WatchOption> {
    if (!ep.aired || ep.options.isEmpty()) return emptyList()
    val yt = ep.options.firstOrNull { it.serviceId == "youtubetv" } ?: return emptyList()
    val stream = ep.options.firstOrNull { it.serviceId != "youtubetv" && it.included } ?: return emptyList()
    val first = ep.options.first()
    return listOf(first, if (first.serviceId == "youtubetv") stream else yt)
}

@Composable
internal fun PlayChoiceDialog(ep: EpisodeItem, onDismiss: () -> Unit, onPick: (WatchOption) -> Unit) {
    val (a, b) = playChoices(ep).takeIf { it.size == 2 } ?: return
    fun name(o: WatchOption) = if (o.viaHulu) "Disney+" else o.serviceName
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("Watch ${ep.code} on") },
        text = { Text("Your YouTube TV recording, or ${name(if (a.serviceId == "youtubetv") b else a)}.", color = Palette.TextDim) },
        confirmButton = { AppButton(name(a)) { onPick(a) } },
        dismissButton = { AppButton(name(b), style = ButtonStyle.Secondary) { onPick(b) } },
    )
}

/** Shown for a series with nothing out yet: when it premieres, if anyone knows. */
@Composable
private fun NotOutCard(st: SeriesStatus, app: WatchOption?) {
    Column(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(Corners.Large).background(Palette.Surface)
            .border(1.dp, Palette.Outline, Corners.Large).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("NEW SHOW", style = SectionLabel)
        Row(verticalAlignment = Alignment.CenterVertically) {
            app?.let { ServiceBadge(it, 26); Spacer(Modifier.width(10.dp)) }
            Text(
                (st.nextDate?.let { "Premieres ${friendlyDate(it)}" } ?: "Premiere date not announced") + (app?.let { " on ${it.serviceName}" } ?: ""),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        st.scheduleDetail?.let { Text(it, color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
fun Badge(text: String) {
    // In the page's accent (a title page's own color), with text that reads on it.
    val accent = LocalAccent.current
    Text(
        text, style = TagText, color = onAccent(accent),
        modifier = Modifier.clip(RoundedCornerShape(50)).background(accent).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** Wide white play button with the service icon: the obvious thing to tap. */
@Composable
fun PlayPill(opt: WatchOption, onClick: () -> Unit) {
    val p = rememberPress()
    // Pressing Play sends a band of light across the button as it hands off to the TV.
    val sweep = remember { androidx.compose.animation.core.Animatable(1f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val motionOn = rememberMotionOn()
    val accent = LocalAccent.current
    Row(
        // At least 52dp, taller when large text wraps "Play on Paramount+" to a second line.
        Modifier.playDim().press(p).fillMaxWidth().heightIn(min = 52.dp).clip(Corners.Card)
            .background(if (opt.included) Palette.Text else Palette.SurfaceHighest)
            .drawWithContent {
                drawContent()
                val v = sweep.value
                if (v < 1f) {
                    val band = size.width * 0.45f
                    val x = -band + (size.width + band * 2f) * v
                    drawRect(
                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                            listOf(androidx.compose.ui.graphics.Color.Transparent, accent.copy(alpha = 0.35f), androidx.compose.ui.graphics.Color.Transparent),
                            startX = x - band, endX = x + band,
                        ),
                    )
                }
            }
            .pressClick(p) {
                if (motionOn) scope.launch { sweep.snapTo(0f); sweep.animateTo(1f, androidx.compose.animation.core.tween(520, easing = Motion.Glide)) }
                onClick()
            }.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ServiceBadge(opt, 32)
        Spacer(Modifier.width(10.dp))
        val fg = if (opt.included) Palette.Background else Palette.Text
        Column(Modifier.weight(1f)) {
            // Paying says so on the button: "Buy on Prime Video" with its price, never "Play on".
            val verb = when (opt.kind) { "buy" -> "Buy"; "rent" -> "Rent"; else -> "Play" }
            Text("$verb on ${opt.serviceName}", color = fg, fontWeight = FontWeight.SemiBold)
            // None of your apps has it (SpongeBob's newest season, only to buy): the button says so,
            // in its second line, kept tight (14sp) so the pill stays 52dp like a one-line one.
            val sub = if (opt.kind == "buy" || opt.kind == "rent") listOfNotNull("Not on your apps", opt.price?.let(::priceText)).joinToString(" · ") else opt.label
            if ((!opt.included || opt.viaHulu || opt.channel != null) && sub != null) Text(sub, color = fg.copy(alpha = 0.65f), fontSize = 12.sp, lineHeight = 14.sp)
        }
        Icon(AppIcons.PlayArrow, null, tint = fg)
    }
}

/**
 * The options a title page lists. With "Only my apps when I have it" on (the default), paid ways
 * (rent, buy, add-ons, apps you don't have) are left out once one of your apps has it; they still
 * show when none does. Works the same for movies, shows and each episode.
 */
fun shownOptions(options: List<WatchOption>, hidePaid: Boolean): List<WatchOption> =
    if (hidePaid && options.any { it.included }) options.filter { it.included } else options

/** Why only paid ways show: "Not on any of your apps right now. Only to buy." (rent, buy, or other apps). */
fun notOnYourAppsNote(options: List<WatchOption>): String {
    val kinds = options.filterNot { it.included }.map { it.kind }.toSet()
    val how = when {
        kinds.isNotEmpty() && kinds.all { it == "buy" } -> "Only to buy."
        kinds.isNotEmpty() && kinds.all { it == "rent" || it == "buy" } -> "Only to rent or buy."
        else -> "Only as an add-on or on apps you don't have."
    }
    return "Not on any of your apps right now. $how"
}

/** A price as people read it: "2.99 USD" becomes "$2.99"; anything else stays as it is. */
fun priceText(price: String): String =
    Regex("""^\s*([0-9]+(?:[.,][0-9]{1,2})?)\s*USD\s*$""", RegexOption.IGNORE_CASE).find(price)?.let { "$" + it.groupValues[1] } ?: price

/** Included options as play buttons; paid options in a tidy price list. */
@Composable
fun WatchOptions(
    hub: DeviceHub, options: List<WatchOption>, title: String, onPlayed: (WatchOption) -> Unit = {},
    /** Plays a pick instead of opening it directly (an episode: its own link, marked watched). */
    onPick: ((WatchOption) -> Unit)? = null,
    /** Inside a card: the rent/buy list is one step lighter so it doesn't vanish into the card. */
    inCard: Boolean = false,
) {
    hub.prefs.changes.collectAsState().value
    // TMDB's where-to-watch has no prices: look them up once the paid list is showing.
    var priced by remember(options) { mutableStateOf(options) }
    val shown = shownOptions(priced, hub.prefs.hidePaidWhenMine)
    val needPrices = shown.any { !it.included && it.price == null && it.url.isBlank() && it.showId != null }
    LaunchedEffect(options, needPrices) { if (needPrices) priced = runCatching { hub.withPrices(options) }.getOrDefault(options) }
    val included = shown.filter { it.included }
    val paid = shown.filterNot { it.included }
    fun pick(opt: WatchOption) {
        if (onPick != null) onPick(opt) else Guard.play(hub, "Play $title", hub.launchPoster(title)) { hub.watch(opt, title); onPlayed(opt) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (options.isEmpty()) Text("Not available to stream right now", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
        // Only paid ways: say none of your apps has it, so a price list doesn't read as the norm.
        else if (included.isEmpty() && paid.isNotEmpty()) Text(notOnYourAppsNote(paid), color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
        included.forEach { opt -> PlayPill(opt) { pick(opt) } }
        if (paid.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().clip(Corners.Card).background(if (inCard) Palette.SurfaceHigh else Palette.Surface)) {
                paid.forEachIndexed { i, opt ->
                    Row(
                        Modifier.fillMaxWidth().playDim().clickable { pick(opt) }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ServiceBadge(opt, 26)
                        Spacer(Modifier.width(10.dp))
                        // Wraps rather than cuts ("The Roku Channel" was once clipped to "The Roku").
                        Text(opt.channel?.let { "${opt.serviceName} · $it" } ?: opt.serviceName, Modifier.weight(1f))
                        Text(
                            when (opt.kind) {
                                "rent" -> "Rent"
                                "buy" -> "Buy"
                                "addon" -> "Add-on"
                                else -> "Subscription"
                            },
                            color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.width(10.dp))
                        // The price comes a moment later: it fades in over the dash.
                        androidx.compose.animation.Crossfade(opt.price?.let(::priceText) ?: "—", Modifier.widthIn(min = 64.dp), androidx.compose.animation.core.tween(220), label = "price") { price ->
                            Text(price, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                        }
                    }
                    if (i < paid.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).padding(horizontal = 12.dp).background(Palette.Outline))
                }
            }
        }
    }
}

@Composable
fun ServiceBadge(opt: WatchOption, sizeDp: Int) {
    val svc = opt.service
    if (svc != null) {
        AppIconImage(svc, RoundedCornerShape((sizeDp / 4).dp), Modifier.testTag("app").size(sizeDp.dp), fallbackText = (sizeDp / 4).sp)
    } else {
        Box(Modifier.testTag("app").size(sizeDp.dp).clip(RoundedCornerShape((sizeDp / 4).dp)).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
            Text(opt.serviceName.take(1), color = Palette.Text, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
/**
 * Another season picked: the old rows slide off to one side, and the new ones come in from the
 * other, one just after another. A later season comes from the right, an earlier one from the left.
 */
private class SeasonSlide(private val scope: kotlinx.coroutines.CoroutineScope) {
    /** The season still on its way out, or null. */
    var leaving by mutableStateOf<Int?>(null)
        private set
    private var dir = 1
    private val out = androidx.compose.animation.core.Animatable(0f)
    private val enter = androidx.compose.animation.core.Animatable(1f)
    private var job: kotlinx.coroutines.Job? = null

    fun go(from: Int, to: Int) {
        job?.cancel()
        if (leaving == null) leaving = from
        dir = if (to > from) 1 else -1
        job = scope.launch {
            out.animateTo(1f, androidx.compose.animation.core.tween(130))
            enter.snapTo(0f)
            leaving = null
            out.snapTo(0f)
            enter.animateTo(1f, androidx.compose.animation.core.tween(InMs, easing = androidx.compose.animation.core.LinearEasing))
        }
    }

    fun row(order: Int): Modifier = Modifier.graphicsLayer {
        val o = out.value
        val e = enter.value
        if (o == 0f && e == 1f) return@graphicsLayer
        val mine = Motion.Glide.transform(((e * InMs - order.coerceAtMost(7) * 40f) / 340f).coerceIn(0f, 1f))
        alpha = (1f - o) * mine
        translationX = dir * size.width * (0.32f * (1f - mine) - 0.18f * o)
    }

    private companion object { const val InMs = 620 }
}

@Composable
private fun EpisodeRow(
    ep: EpisodeItem,
    startExpanded: Boolean = false,
    watched: Boolean?,
    onToggleWatched: (Boolean) -> Unit,
    onPlay: (WatchOption) -> Unit,
    hub: DeviceHub,
    title: String,
    still: String? = ep.still,
    upNext: Boolean = false,
) {
    var expanded by remember(ep.key, startExpanded) { mutableStateOf(startExpanded) }
    // The next one to watch wears a soft blue outline, which moves on when you mark it watched.
    val lit by androidx.compose.animation.core.animateFloatAsState(if (upNext) 1f else 0f, androidx.compose.animation.core.tween(420, easing = Motion.Glide), label = "upNext")
    val accent = LocalAccent.current
    var choosing by remember(ep.key) { mutableStateOf(false) }
    val best = if (ep.aired) ep.options.firstOrNull() else null
    hub.prefs.changes.collectAsState().value
    // More than one way to watch after paid ones are hidden: worth listing under the row.
    // Where it plays, listed when expanded even with one app (From's season 4, only on MGM+ in
    // Prime Video, showed nothing there in build 297).
    val listable = ep.aired && shownOptions(ep.options, hub.prefs.hidePaidWhenMine).isNotEmpty()
    Column(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(Corners.Card).background(Palette.Surface)
            .background(accent.copy(alpha = 0.08f * lit))
            .border(1.dp, accent.copy(alpha = 0.45f * lit), Corners.Card).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (watched != null) {
                // A 44 dp-tall target that runs from the circle to the title, so it's easy to hit.
                Box(
                    Modifier.size(width = 38.dp, height = 44.dp).clip(Corners.Control).clickable { Haptics.tick(); onToggleWatched(!watched) },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    WatchedMark(watched)
                }
            }
            val canExpand = ep.summary != null || still != null || listable
            Column(Modifier.weight(1f).clip(Corners.Small).clickable(enabled = canExpand) { expanded = !expanded }) {
                // Long titles wrap onto more lines instead of ending in "…"; the number and badge stay on the first line.
                Row(verticalAlignment = Alignment.Top) {
                    Text("E${ep.number}", color = Palette.TextDim, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 2.dp))
                    Spacer(Modifier.width(8.dp))
                    WordText(ep.title, modifier = Modifier.weight(1f, fill = false))
                    if (ep.isNew && watched != true) { Spacer(Modifier.width(8.dp)); Badge("NEW") }
                }
                Text(
                    smallMeridiem(buildString {
                        append(ep.airDate?.let { if (ep.aired) friendlyDate(it) else "Airs ${friendlyWhen(it, ep.outAt)}" } ?: "")
                        // A channel says so: "Prime Video · MGM+", not just "Prime Video".
                        if (best != null) { if (isNotEmpty()) append(" · "); append(ep.appNote ?: best.serviceName); if (!best.included) append(" · ${best.label}") else best.channel?.let { append(" · $it") } }
                    }),
                    color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
                )
            }
            // No separate arrow: tapping the title opens and closes the row, so the title gets the room.
            if (canExpand) Spacer(Modifier.width(10.dp))
            if (best != null) {
                val p = rememberPress()
                Box(
                    Modifier.playDim().press(p).size(42.dp).clip(CircleShape).background(if (best.included) Palette.Text else Palette.SurfaceHighest)
                        .pressClick(p) { if (playChoices(ep).size == 2) choosing = true else onPlay(best) },
                    contentAlignment = Alignment.Center,
                ) { Icon(AppIcons.PlayArrow, "Play", tint = if (best.included) Palette.Background else Palette.Text) }
                Leaving(choosing) { PlayChoiceDialog(ep, onDismiss = { choosing = false }) { choosing = false; onPlay(it) } }
            }
        }
        AnimatedVisibility(expanded, enter = UnfoldIn, exit = FoldOut) {
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                still?.let { EpisodeStill(it, ep.title) }
                ep.summary?.let { Text(it, color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium) }
                // Every way to watch, the play button's app first: with it left out, an episode on
                // Netflix and MGM+ showed only "Play on Prime Video" here and looked like it had no Netflix.
                if (listable) WatchOptions(hub, ep.options, title, onPick = onPlay)
            }
        }
    }
}

/** The episode's still, wide like the TV: shimmer, then a fade. Nothing at all if it fails to load (no broken box). */
@Composable
private fun EpisodeStill(url: String, title: String) {
    var failed by remember(url) { mutableStateOf(false) }
    if (failed) return
    FadeImage(url, title, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(Corners.Control).background(Palette.SurfaceHigh)) {
        androidx.compose.runtime.SideEffect { failed = true }
    }
}

/** "Coming to Netflix · Fri, Dec 18" for a title that isn't out yet. */
@Composable
fun ComingCard(up: DeviceHub.Availability.Coming) {
    Row(
        Modifier.fillMaxWidth().clip(Corners.Card).background(Palette.Surface).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        up.option?.let { ServiceBadge(it, 30); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) {
            val opt = up.option
            Text(
                when {
                    opt != null -> "Coming to ${opt.serviceName}"
                    up.paidOnly -> "Coming to rent or buy"
                    else -> "Coming soon"
                },
                fontWeight = FontWeight.SemiBold,
            )
            Text(friendlyDate(up.date), color = LocalAccent.current, style = MaterialTheme.typography.bodySmall)
            // Coming, but not somewhere you can watch it without paying.
            when {
                opt != null && !opt.included -> "Not one of your apps"
                opt == null && up.paidOnly -> "Not coming to your apps yet"
                else -> null
            }?.let { Text(it, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall) }
            if (up.tvChannel != null && up.tvDate != null && up.tvDate != up.date) {
                Text("Airs ${friendlyDate(up.tvDate)} on ${up.tvChannel} · YouTube TV", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** "Tue, Dec 15 · 6 AM": a day, and the clock time when it's known. */
private fun dayAndTime(d: LocalDate, at: java.time.Instant?): String =
    if (at == null) friendlyDate(d)
    else friendlyDate(at.atZone(java.time.ZoneId.systemDefault()).toLocalDate()) + " · " + clockTime(at)

/**
 * Everything about when the next episode (or a movie's TV premiere) is on, said once: a row for
 * each way to watch it with its own day and time. Tap the streaming row to set the show's time;
 * Record and "I record this" belong to the YouTube TV row. Replaces the old YouTube TV card, the
 * "Next episode … airs" line and the "New episodes stream … · Change" line.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NextEpisodeCard(
    hub: DeviceHub, ref: TitleRef, channel: String?, saved: SavedTitle?, st: SeriesStatus?, next: EpisodeItem?,
    streamApp: String?, outlet: String?, movieTvDate: LocalDate? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var picking by remember { mutableStateOf(false) }
    var recordSheet by remember { mutableStateOf(false) }
    val streams = next?.streamDate != null && streamApp != null
    val onTv = channel != null
    Column(
        Modifier.fillMaxWidth().clip(Corners.Large).background(Palette.Surface).padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        // The earliest way to watch it sets the countdown.
        val soonest = when {
            next != null -> listOfNotNull(next.streamAt?.takeIf { streams }, next.tvAt?.takeIf { onTv }, next.outAt).minOrNull()
                .let { at -> countdown(if (at == null) listOfNotNull(next.streamDate?.takeIf { streams }, next.tvDate?.takeIf { onTv }, next.airDate).minOrNull() else null, at) }
            else -> countdown(movieTvDate, null)
        }
        LabelAndPill(
            label = { Text(if (next != null) "COMING UP" else if (movieTvDate != null) "ON TV" else "ON YOUTUBE TV", style = SectionLabel) },
            pill = soonest?.let { t ->
                {
                    Text(
                        t, style = MaterialTheme.typography.labelMedium, color = Palette.Text, maxLines = 1, softWrap = false,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(Palette.SurfaceHighest).padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (next != null) Text(
            "${next.code} · ${next.title}", style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
        )
        var first = true
        @Composable
        fun Way(service: app.tvremote.core.search.StreamingService?, name: String, whenText: String?, onClick: (() -> Unit)?, trailing: @Composable () -> Unit) {
            if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Outline))
            first = false
            Row(
                Modifier.fillMaxWidth().clip(Corners.Control)
                    .then(if (onClick != null) Modifier.tactile(Corners.Control, onClick = onClick) else Modifier)
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (service != null) AppIconImage(service, Corners.Small, Modifier.size(32.dp), fallbackText = 9.sp)
                else Box(Modifier.size(32.dp).clip(Corners.Small).background(Palette.SurfaceHigh), contentAlignment = Alignment.Center) {
                    Icon(AppIcons.Tv, null, tint = Palette.TextDim, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    // Both wrap: the time must never be cut off ("Sun, Dec 20 ·" lost "4:29 AM").
                    WordText(name, style = MaterialTheme.typography.bodyLarge)
                    if (whenText != null) Text(smallMeridiem(whenText), color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
                }
                trailing()
            }
        }
        if (next != null && streams) {
            Way(
                app.tvremote.core.search.Services.all.firstOrNull { it.displayName.equals(streamApp, ignoreCase = true) }, streamApp!!,
                dayAndTime(next.streamDate!!, next.streamAt),
                onClick = if (saved != null && st != null && next.streamAt != null) ({ picking = true }) else null,
            ) {
                // Same kind of button as Record on the YouTube TV row below.
                if (saved != null && next.streamAt != null) AppButton("Times", small = true, style = ButtonStyle.Secondary, icon = AppIcons.Schedule) { picking = true }
            }
        }
        if (onTv) {
            val tvDay = next?.tvDate ?: movieTvDate
            Way(
                app.tvremote.core.search.Services.byApiId("youtubetv"), "YouTube TV · $channel",
                tvDay?.let { dayAndTime(it, next?.tvAt) }, onClick = if (saved != null) ({ recordSheet = true }) else null,
            ) {
                // You record it: nothing to set up. "Recording" until it airs, then Play opens your
                // recording in YouTube TV on the TV. Not recorded: Record opens YouTube TV on the phone.
                val recorded = saved?.recordsOnYttv == true
                // Play as soon as the airing starts (not when it ends): flips on its own at the start time.
                val startsAt = next?.tvAt
                var started by remember(startsAt, tvDay) {
                    mutableStateOf(startsAt?.let { !java.time.Instant.now().isBefore(it) } ?: tvDay?.let { !it.isAfter(LocalDate.now()) } ?: false)
                }
                if (startsAt != null && !started) LaunchedEffect(startsAt) {
                    kotlinx.coroutines.delay(maxOf(0L, startsAt.toEpochMilli() - System.currentTimeMillis()))
                    started = true
                }
                val aired = started
                when {
                    recorded && aired -> AppButton("Play", Modifier.playDim(), small = true, icon = AppIcons.PlayArrow) {
                        val yttv = hub.library.yttvOption()
                        Guard.play(hub, "Play ${ref.title}", ref.poster) {
                            if (next != null) hub.library.play(ref.id, ref.title, next, yttv) else hub.watch(yttv, ref.title, series = ref.isSeries)
                        }
                    }
                    recorded -> Row(
                        Modifier.tactile(RoundedCornerShape(50)) { recordSheet = true }.background(Palette.SurfaceHigh).padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Palette.Red))
                        Spacer(Modifier.width(7.dp))
                        Text("Recording", style = MaterialTheme.typography.labelLarge, color = Palette.Text)
                    }
                    else -> AppButton("Record", small = true, style = ButtonStyle.Secondary) {
                        if (saved != null) recordSheet = true else openYouTubeTvOnPhone(context)
                    }
                }
            }
        }
        // Neither: just when it's on (a show only on TV, or one that streams the moment it airs).
        if (next != null && !streams && !onTv) {
            next.airDate?.let { d -> Way(null, outlet ?: "On TV", dayAndTime(d, next.outAt), onClick = null) {} }
        }
    }
    // Record (or the Recording pill) opens this: tell the app you record it, or go set it up in
    // YouTube TV. Replaces the old "I record this" switch under the card.
    Leaving(saved.takeIf { recordSheet }) { shown ->
    AppSheet("Record on YouTube TV", onDismiss = { recordSheet = false }) {
        // The newest answer, so the check moves to the row you picked.
        val saved = saved ?: shown
        Text(
            "YouTube TV doesn't share your recordings with other apps, so tell the app here.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim, modifier = Modifier.padding(bottom = 4.dp),
        )
        SheetRow(
            "I record this", "Episodes count as out the day they air on TV, and Play opens your recording",
            selected = saved.recordsOnYttv, icon = AppIcons.Check,
        ) { hub.library.setRecorded(saved.id, true); recordSheet = false }
        SheetRow(
            "I don't record it", "Wait for the streaming day, and play there",
            selected = !saved.recordsOnYttv, icon = AppIcons.Close,
        ) { hub.library.setRecorded(saved.id, false); recordSheet = false }
        AppButton("Set up recording in YouTube TV", Modifier.fillMaxWidth().padding(top = 4.dp), style = ButtonStyle.Secondary) {
            recordSheet = false; openYouTubeTvOnPhone(context)
        }
    }
    }
    Leaving(picking) { if (saved != null && st != null && streamApp != null) StreamTimeDialog(hub, saved, st, streamApp) { picking = false } }
}

/**
 * YouTube TV on this phone, where Add records every airing. Opens the app itself; the web page
 * only when the app isn't installed. (Build 170 sent a tv.youtube.com link at the app; without a
 * <queries> entry Android 11+ can't see the app, so that fell through to the browser.)
 */
private fun openYouTubeTvOnPhone(context: android.content.Context) {
    val pkg = "com.google.android.apps.youtube.unplugged"
    val launch = context.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    if (launch != null && runCatching { context.startActivity(launch) }.isSuccess) return
    val web = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://tv.youtube.com"))
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(web) }
}


/** Choices for when a show streams: minutes from midnight of the day its episodes are listed. */
private val streamTimeChoices = listOf(-360, -180, 0, 180, 360, 540, 720, 1080, 1260)

/**
 * When new episodes are out on the streaming app, set for the show: no service publishes it.
 * Choices are shown as the day and clock time of the next (or latest) episode, so "9 PM the night
 * before" reads as "Thu 9 PM" for a Friday listing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StreamTimeDialog(hub: DeviceHub, saved: SavedTitle, st: SeriesStatus, appName: String, onDismiss: () -> Unit) {
    val sample = st.episodes.firstOrNull { !it.aired && it.streamAt != null && it.streamDate != null }
        ?: st.episodes.lastOrNull { it.streamAt != null && it.streamDate != null }
    val listed = sample?.streamDate ?: return
    val zone = java.time.ZoneId.systemDefault()
    fun at(minutes: Int) = listed.atStartOfDay(zone).plusMinutes(minutes.toLong()).toInstant()
    fun dayTime(i: java.time.Instant) = i.atZone(zone).format(DateTimeFormatter.ofPattern("EEE")) + " " + clockTime(i)
    var pick by remember { mutableStateOf(saved.streamMinutes) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("New episodes on $appName") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Automatic is $appName's usual time.", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf<Int?>(null) + streamTimeChoices).forEach { m ->
                        val chosen = pick == m
                        Text(
                            if (m == null) "Automatic" else dayTime(at(m)),
                            color = if (chosen) Palette.Background else Palette.Text,
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.clip(Corners.Control)
                                .background(if (chosen) Palette.Text else Palette.SurfaceHighest)
                                .tactile(Corners.Control) { pick = m }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        },
        dismissButton = { AppButton("Cancel") { onDismiss() } },
        confirmButton = { AppButton("Save") { hub.library.setStreamMinutes(saved.id, pick); onDismiss() } },
    )
}

/** "Mark E1–E3 watched too?" under an episode you just ticked, with Mark and a close button. */
@Composable
private fun MarkEarlierBar(earlier: List<EpisodeItem>, onDismiss: () -> Unit, onMark: () -> Unit) {
    val seasons = earlier.map { it.season }.distinct()
    val what = when {
        earlier.size == 1 -> "Mark ${if (seasons.size == 1) "E${earlier[0].number}" else earlier[0].code} watched too?"
        seasons.size == 1 -> "Mark E${earlier.minOf { it.number }}–E${earlier.maxOf { it.number }} watched too?"
        else -> "Mark the ${earlier.size} earlier episodes watched too?"
    }
    Row(
        Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp).fillMaxWidth().clip(Corners.Card)
            .background(LocalAccent.current.copy(alpha = 0.16f)).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(what, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        AppButton(
            onClick = { Haptics.click(); onMark() }, small = true,
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = LocalAccent.current, contentColor = onAccent(LocalAccent.current)),
        ) { Text("Mark") }
        Spacer(Modifier.width(8.dp))
        AppIconButton(AppIcons.Close, "Not now", size = 36.dp, iconSize = 18.dp, tint = Palette.TextDim, onClick = onDismiss)
    }
}

/**
 * The watched circle: ticking it fills green with a little pop and draws the check in; unticking
 * empties it again. Shown already watched, it starts full (no animation on opening a page).
 */
@Composable
private fun WatchedMark(watched: Boolean) {
    val fill by androidx.compose.animation.core.animateFloatAsState(if (watched) 1f else 0f, Motion.pop(), label = "markFill")
    val draw by androidx.compose.animation.core.animateFloatAsState(
        if (watched) 1f else 0f,
        androidx.compose.animation.core.tween(if (watched) 260 else 120, delayMillis = if (watched) 90 else 0, easing = Motion.Glide),
        label = "markCheck",
    )
    val label = if (watched) "Watched" else "Not watched"
    androidx.compose.foundation.Canvas(
        Modifier.size(22.dp).semantics { contentDescription = label },
    ) {
        val r = size.minDimension / 2f
        val stroke = 1.6.dp.toPx()
        drawCircle(Palette.TextDim.copy(alpha = (1f - fill).coerceIn(0f, 1f)), radius = r - stroke / 2f, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
        if (fill > 0f) drawCircle(Palette.Green, radius = r * fill.coerceIn(0f, 1.12f))
        if (draw > 0f) {
            val check = androidx.compose.ui.graphics.Path().apply {
                moveTo(size.width * 0.28f, size.height * 0.52f)
                lineTo(size.width * 0.44f, size.height * 0.67f)
                lineTo(size.width * 0.73f, size.height * 0.36f)
            }
            val measure = androidx.compose.ui.graphics.PathMeasure().apply { setPath(check, false) }
            val part = androidx.compose.ui.graphics.Path()
            measure.getSegment(0f, measure.length * draw, part, true)
            drawPath(
                part, Palette.Background,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    2.2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round,
                ),
            )
        }
    }
}

/**
 * A count that rolls like an odometer when it changes: going down, the new number comes up from
 * below; going up, from above.
 */
@Composable
internal fun RollingCount(count: Int, content: @Composable (Int) -> Unit) {
    androidx.compose.animation.AnimatedContent(
        count,
        transitionSpec = {
            val down = targetState < initialState
            (androidx.compose.animation.slideInVertically(Motion.bouncy()) { h -> if (down) h else -h } +
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(160))) togetherWith
                (androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(220, easing = Motion.Glide)) { h -> if (down) -h else h } +
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)))
        },
        modifier = Modifier.clip(RoundedCornerShape(50)),
        label = "rollingCount",
    ) { content(it) }
}

/** + turning into a check (it spins in with a pop), and back. */
@Composable
internal fun SaveIcon(saved: Boolean, tint: androidx.compose.ui.graphics.Color, size: androidx.compose.ui.unit.Dp) {
    androidx.compose.animation.AnimatedContent(
        saved,
        transitionSpec = {
            (androidx.compose.animation.scaleIn(Motion.pop(), initialScale = 0.4f) +
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(120))) togetherWith
                (androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(120), targetScale = 0.4f) +
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(100)))
        },
        label = "saveIcon",
    ) { on ->
        val turn = remember { androidx.compose.animation.core.Animatable(if (on) -90f else 0f) }
        LaunchedEffect(Unit) { turn.animateTo(0f, Motion.pop()) }
        Icon(
            if (on) AppIcons.Check else AppIcons.Add, null, tint = tint,
            modifier = Modifier.size(size).graphicsLayer { rotationZ = turn.value },
        )
    }
}

/**
 * Once the header has scrolled away, the title moves up into a frosted bar at the top of the page
 * (with Back), so you always know which show you're on; the page scrolls on under it, blurred.
 * Slides and fades in and out; nothing at all while the header is still in view.
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.CollapsedTitleBar(
    title: String,
    listState: androidx.compose.foundation.lazy.LazyListState,
    frost: Frost,
    onClose: () -> Unit,
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val shown by androidx.compose.runtime.remember(listState) {
        androidx.compose.runtime.derivedStateOf {
            listState.firstVisibleItemIndex > 1 ||
                (listState.firstVisibleItemIndex == 1 && listState.firstVisibleItemScrollOffset > with(density) { 110.dp.toPx() })
        }
    }
    val t by androidx.compose.animation.core.animateFloatAsState(if (shown) 1f else 0f, androidx.compose.animation.core.tween(240, easing = Motion.Glide), label = "titleBar")
    if (t <= 0f) return
    Row(
        Modifier.align(Alignment.TopCenter).fillMaxWidth()
            .graphicsLayer { alpha = t }
            .frosted(frost)
            .drawBehind {
                val line = 1.dp.toPx()
                drawRect(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.07f), androidx.compose.ui.geometry.Offset(0f, size.height - line), androidx.compose.ui.geometry.Size(size.width, line))
            }
            // Taps on the bar never reach the list under it.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .padding(start = 16.dp, end = 20.dp, top = 8.dp, bottom = 8.dp)
            .testTag("collapsed-title"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(onClick = onClose)
        Spacer(Modifier.width(12.dp))
        Text(
            title, style = MaterialTheme.typography.titleMedium, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).graphicsLayer { translationY = (1f - t) * 10.dp.toPx() },
        )
    }
}

/**
 * The caught up seal. Arriving here by marking the last episode ([celebrate]): a green ring draws
 * itself round, the check lands with a little pop, a soft green flash spreads behind it, and the
 * phone gives the success pulse. Opened already caught up: just the finished seal.
 */
@Composable
internal fun CaughtUpSeal(celebrate: Boolean) {
    val motionOn = rememberMotionOn()
    val p = remember { androidx.compose.animation.core.Animatable(if (celebrate && motionOn) 0f else 1f) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (p.value < 1f) {
            Haptics.success()
            p.animateTo(1f, androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.LinearEasing))
        }
    }
    androidx.compose.foundation.Canvas(Modifier.size(38.dp).semantics { contentDescription = "Caught up" }) {
        val t = p.value
        fun seg(a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
        val ring = Motion.Glide.transform(seg(0f, 0.45f))
        val check = Motion.Glide.transform(seg(0.38f, 0.62f))
        val flash = seg(0.5f, 1f)
        val c = center
        val r = size.minDimension / 2f
        val stroke = 2.4.dp.toPx()
        // The flash: a green glow that spreads and fades.
        if (flash in 0.001f..0.999f) {
            val fr = r * (1f + 0.9f * flash)
            drawCircle(
                androidx.compose.ui.graphics.Brush.radialGradient(
                    listOf(Palette.Green.copy(alpha = 0.45f * (1f - flash)), androidx.compose.ui.graphics.Color.Transparent), center = c, radius = fr,
                ),
                radius = fr, center = c,
            )
        }
        drawCircle(Palette.Green.copy(alpha = 0.16f * ring), radius = r - stroke)
        drawArc(
            Palette.Green, startAngle = -90f, sweepAngle = 360f * ring, useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(stroke / 2f, stroke / 2f),
            size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round),
        )
        if (check > 0f) {
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(size.width * 0.30f, size.height * 0.52f)
                lineTo(size.width * 0.44f, size.height * 0.66f)
                lineTo(size.width * 0.71f, size.height * 0.37f)
            }
            val measure = androidx.compose.ui.graphics.PathMeasure().apply { setPath(path, false) }
            val part = androidx.compose.ui.graphics.Path()
            measure.getSegment(0f, measure.length * check, part, true)
            drawPath(
                part, Palette.Green,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    2.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round,
                ),
            )
        }
    }
}
