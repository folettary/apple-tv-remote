package app.tvremote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.search.SearchHit
import app.tvremote.core.search.Season
import app.tvremote.core.search.Services
import app.tvremote.core.search.TvMazeIds
import app.tvremote.core.search.WatchOption
import app.tvremote.devices.DeviceHub
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Search everything, see where it streams (your services first), tap to play on the TV. */
@Composable
fun WatchScreen(hub: DeviceHub, onPerson: (app.tvremote.core.search.Person) -> Unit = {}, onOpen: (TitleRef) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    // Voice search: whatever you say becomes the search, and live search takes it from there.
    val voice = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { r ->
        r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { query = it; submitted = it }
    }
    var results by remember { mutableStateOf<List<SearchHit>?>(null) }
    // Actors whose name matches, shown above the shows and movies.
    var people by remember { mutableStateOf<List<app.tvremote.core.search.Person>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showAllApps by remember { mutableStateOf(false) }
    var allApps by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    // Live search only with the free catalog; otherwise search when you press Search, to spare the paid quota.
    val live = hub.hasFreeSearch
    // Sort order (Trending, Popular, Newest) and the "Coming soon" filter; together they pick the list.
    var sort by rememberSaveable { mutableStateOf("trending") }
    // Two pages you swipe between: Discover (what's out) and Coming soon.
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { 2 })
    val soonOnly = pager.currentPage == 1
    var showFilters by remember { mutableStateOf(false) }
    var trendType by rememberSaveable { mutableStateOf("all") }
    var genreLabel by rememberSaveable { mutableStateOf<String?>(null) }
    val genre = app.tvremote.core.search.Tmdb.genres.firstOrNull { it.label == genreLabel }
    LaunchedEffect(trendType) {
        val g = genre ?: return@LaunchedEffect
        if (trendType != "all" && (if (trendType == "tv") g.tv else g.movie).isEmpty()) genreLabel = null
    }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // Scrolling the results puts the keyboard away.
    LaunchedEffect(listState) {
        androidx.compose.runtime.snapshotFlow { listState.isScrollInProgress }.collect { if (it) { focus.clearFocus(); keyboard?.hide() } }
    }

    fun runSearch() {
        if (query.isBlank()) return
        submitted = query
        focus.clearFocus()
    }

    // Live search: results follow the text as you type. Waits for a short pause so each
    // keystroke doesn't spend a search from the free daily quota; repeats come from a cache.
    var retryTick by remember { mutableStateOf(0) }
    LaunchedEffect(if (live) query else submitted, query.isBlank(), retryTick) {
        val q = (if (live) query else submitted).trim()
        if (query.isBlank()) { results = null; people = emptyList(); error = null; loading = false; return@LaunchedEffect }
        if (q.length < 2) {
            results = null; people = emptyList(); error = null; loading = false
            return@LaunchedEffect
        }
        hub.cachedSearch(q)?.let { results = it; people = hub.searchPeople(q); error = null; loading = false; return@LaunchedEffect }
        if (live) delay(350)
        loading = true
        try {
            results = hub.search(q)
            people = hub.searchPeople(q)
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Search failed"
        } finally {
            loading = false
        }
    }

    // Back steps out of whatever you're in on this tab before leaving it:
    // search results go back to your apps, and the full app list folds away.
    BackHandler(enabled = query.isNotEmpty() || showAllApps) {
        when {
            query.isNotEmpty() -> { query = ""; results = null; error = null; focus.clearFocus() }
            else -> showAllApps = false
        }
    }

    if (showFilters) FiltersSheet(
        trendType = trendType, soonOnly = soonOnly, genreLabel = genreLabel,
        onSoon = { on -> scope.launch { pager.animateScrollToPage(if (on) 1 else 0) } }, onGenre = { genreLabel = it },
        onClear = { genreLabel = null; scope.launch { pager.animateScrollToPage(0) } }, onClose = { showFilters = false },
    )
    // The search bar and filter row scroll away with the posters, pixel for pixel under your finger
    // (fading as they go), and slide back the moment you scroll up. The posters move up by exactly
    // what the bar gives up, so nothing jumps. A half-hidden bar settles to the nearer side when
    // you let go. While you're searching it stays put.
    val pinBar = query.isNotEmpty() || results != null
    val barHide = remember { mutableFloatStateOf(0f) } // pixels of the bar scrolled away
    val barFull = remember { mutableFloatStateOf(0f) } // the bar's full height in pixels
    val pinned = androidx.compose.runtime.rememberUpdatedState(pinBar)
    LaunchedEffect(pinBar) {
        if (pinBar && barHide.floatValue > 0f) androidx.compose.animation.core.animate(barHide.floatValue, 0f) { v, _ -> barHide.floatValue = v }
    }
    val tuck = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (pinned.value || available.y == 0f) return androidx.compose.ui.geometry.Offset.Zero
                val before = barHide.floatValue
                val after = (before - available.y).coerceIn(0f, barFull.floatValue)
                barHide.floatValue = after
                // The part the bar took is used up; the rest scrolls the posters.
                return androidx.compose.ui.geometry.Offset(0f, before - after)
            }
            override suspend fun onPostFling(consumed: androidx.compose.ui.unit.Velocity, available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                val h = barHide.floatValue
                val full = barFull.floatValue
                if (!pinned.value && h > 0f && h < full) {
                    androidx.compose.animation.core.animate(h, if (h > full / 2) full else 0f, animationSpec = androidx.compose.animation.core.tween(180)) { v, _ -> barHide.floatValue = v }
                }
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
    val hideKeyboard = { focus.clearFocus(); keyboard?.hide(); Unit }
    Column(Modifier.fillMaxSize().nestedScroll(tuck)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            // The page titles double as the switch, and follow your finger as you swipe.
            Row(verticalAlignment = Alignment.CenterVertically) {
                PageTabs(listOf("Discover", "Coming soon"), pager, Modifier.weight(1f).padding(top = 8.dp, bottom = 4.dp))
                // Where Play goes: a round TV button, green dot when that room's TV is on.
                PlayTargetButton(hub)
            }
            Column(
                Modifier
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        // Measured whole, laid out shorter by what's scrolled away, and drawn shifted up.
                        val p = measurable.measure(constraints)
                        barFull.floatValue = p.height.toFloat()
                        val hide = barHide.floatValue.coerceIn(0f, p.height.toFloat()).roundToInt()
                        layout(p.width, p.height - hide) { p.place(0, -hide) }
                    }
                    .graphicsLayer { alpha = if (barFull.floatValue > 0f) (1f - 1.6f * barHide.floatValue / barFull.floatValue).coerceIn(0f, 1f) else 1f }
                    .testTag("search-bar"),
            ) {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SearchField(query, loading, onChange = { query = it }, onSearch = { runSearch() }, onClear = { query = ""; results = null; error = null }, onVoice = {
                        try {
                            voice.launch(
                                android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Say a show or movie"),
                            )
                        } catch (e: android.content.ActivityNotFoundException) {
                            error = "Voice search isn't available on this phone."
                        }
                    })
                    // One compact row so the posters get the screen: type, sort, and Filters for the rest.
                    // Sort and Filters always stay whole at the right: on a narrow phone or with large
                    // text the sort shows just its icon, and if the chips still don't fit they scroll.
                    if (results == null && hub.hasFreeSearch) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val types = listOf("all" to "All", "tv" to "Shows", "movie" to "Movies")
                        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                        val chipStyle = MaterialTheme.typography.labelLarge
                        val sortLabel = if (soonOnly) "Soonest" else sortLabels.first { it.first == sort }.second
                        val wide = with(LocalDensity.current) {
                            fun w(t: String) = measurer.measure(t, chipStyle, softWrap = false, maxLines = 1).size.width.toDp()
                            val chips = types.sumOf { (w(it.second) + 24.dp).value.toDouble() }.dp + 6.dp * types.size
                            chips + 16.dp + 4.dp + w(sortLabel) + 16.dp + 6.dp + 36.dp <= maxWidth
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                types.forEach { (k, label) -> Chip(label, trendType == k, compact = true) { trendType = k } }
                            }
                            SortMenu(sort, soonOnly, iconOnly = !wide) { sort = it }
                            FilterButton(if (genreLabel != null) 1 else 0) { showFilters = true }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        val hits = results
        // Results fade in one after another, each new answer too (a card already showing stays put).
        val reveal = rememberReveal("search", ready = hits != null, stage = hits)
        if (hits != null || loading || error != null) {
            // Searching: results take over the page, across both Discover and Coming soon.
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // Searching: placeholder cards shaped like results, not a spinner.
                if (loading && hits == null) items(3, key = { "skeleton-$it" }) { ResultCardSkeleton() }
                error?.let { msg -> item { ErrorCard("Search didn't work", msg) { retryTick++ } } }
                if (hits != null) {
                    if (people.isNotEmpty()) {
                        item(key = "people-label") { Text("PEOPLE", style = SectionLabel) }
                        itemsIndexed(people, key = { _, it -> "person-${it.id}" }) { i, p -> Revealed(reveal, order = i) { PersonResult(p) { onPerson(p) } } }
                        if (hits.isNotEmpty()) item(key = "titles-label") { Text("SHOWS AND MOVIES", style = SectionLabel, modifier = Modifier.padding(top = 4.dp)) }
                    }
                    if (hits.isEmpty() && people.isEmpty() && !loading) item { Text("Nothing found.", color = Palette.TextDim) }
                    itemsIndexed(hits.distinctBy { it.show.id }, key = { _, it -> it.show.id }) { i, hit -> Revealed(reveal, order = people.size + i) { ResultCard(hub, hit, onOpen) } }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        } else if (hub.hasFreeSearch) {
            // Swiping literally slides the next page in; each page keeps its own place and posters.
            androidx.compose.foundation.pager.HorizontalPager(
                pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { it },
            ) { page ->
                // A mostly up/down drag never turns the page (SwipeRows.kt).
                DirectionLockedPage { BrowsePage(hub, if (page == 1) "soon" else sort, trendType, genreLabel, onOpen, onScroll = hideKeyboard) }
            }
        }
    }
}

/** One page of posters (Discover or Coming soon), with its own scroll position and endless loading. */
@Composable
private fun BrowsePage(hub: DeviceHub, mode: String, trendType: String, genreLabel: String?, onOpen: (TitleRef) -> Unit, onScroll: () -> Unit) {
    val genre = app.tvremote.core.search.Tmdb.genres.firstOrNull { it.label == genreLabel }
    val scope = rememberCoroutineScope()
    // Starts from the list as it last looked (kept on the phone), so the page draws at once; the
    // fresh list replaces it when it's in.
    var browse by remember { mutableStateOf(hub.knownBrowse(mode, trendType, genre)) }
    var loadingMore by remember { mutableStateOf(false) }
    // True once [browse] is this run's own list for the current filters (more can load after it).
    var live by remember { mutableStateOf(false) }
    // Switching filters keeps the current posters on screen (softly dimmed) until the new ones
    // are ready, then fades them in: no blank flash, no jump.
    var switching by remember { mutableStateOf(false) }
    val filterKey = "$mode|$trendType|$genreLabel"
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(filterKey) {
        live = false
        loadingMore = false
        val known = hub.knownBrowse(mode, trendType, genre)
        if (known != null) browse = known
        switching = known == null && browse != null
        val fresh = runCatching { hub.browse(mode, trendType, genre) }.getOrNull()
        browse = fresh ?: known ?: emptyList()
        live = fresh != null
        switching = false
    }
    // Posters a little below the screen, fetched ahead so they're there when you scroll to them.
    LaunchedEffect(browse) { browse?.let { l -> Prefetch.images(context, l.take(36).map { it.show.poster }) } }
    val gridAlpha by androidx.compose.animation.core.animateFloatAsState(if (switching) 0.35f else 1f, label = "grid")
    // First load: tile skeletons, then the grid fades in row by row (at once when it was kept from last time).
    val reveal = rememberReveal(mode, ready = browse != null, instant = browse != null, stage = browse?.size)
    fun loadMore() {
        if (loadingMore || !live || browse == null || !hub.browseHasMore(mode, trendType, genre)) return
        val forKey = filterKey
        loadingMore = true
        scope.launch {
            val more = runCatching { hub.browse(mode, trendType, genre, more = true) }.getOrNull()
            if (forKey == filterKey && more != null) browse = more
            loadingMore = false
        }
    }
    // Swipe down: a fresh list from TMDB (the page also refreshes by itself every few hours).
    var refreshing by remember { mutableStateOf(false) }
    fun refresh() {
        if (refreshing) return
        val forKey = filterKey
        refreshing = true
        scope.launch {
            val fresh = runCatching { hub.browse(mode, trendType, genre, fresh = true) }.getOrNull()
            if (forKey == filterKey && fresh != null) { browse = fresh; live = true }
            refreshing = false
        }
    }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(listState) {
        androidx.compose.runtime.snapshotFlow { listState.isScrollInProgress }.collect { if (it) onScroll() }
    }
    // Endless list: the next batch loads as you near the bottom.
    LaunchedEffect(listState, filterKey, live) {
        androidx.compose.runtime.snapshotFlow {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 4
        }.collect { nearEnd -> if (nearEnd) loadMore() }
    }
    PullRefresh(refreshing, { refresh() }, Modifier.fillMaxSize()) {
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 20.dp).testTag(if (reveal.open && browse != null) "reveal:open" else "reveal:hold"),
        state = listState, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val list = browse
        if (list == null) {
            // First load: tile-shaped skeletons in the same grid (with the date strip on Coming soon), not a spinner.
            items(4, key = { "skeleton-$it" }) { i ->
                Row(if (i == 0) Modifier.testTag("section:grid") else Modifier, horizontalArrangement = Arrangement.spacedBy(PosterGap)) {
                    repeat(3) { PosterTileSkeleton(withStrip = mode == "soon", Modifier.weight(1f)) }
                }
            }
        } else if (list.isEmpty()) item {
            Text(
                if (mode == "soon") "Nothing coming up for this filter yet. Try another genre in Filters, or All."
                else "Nothing here on your apps right now.",
                color = Palette.TextDim, modifier = Modifier.padding(vertical = 16.dp),
            )
        } else {
            val rows = list.chunked(3)
            items(rows.size, key = { "browse-$mode-$trendType-$genreLabel-$it" }) { i ->
                Revealed(reveal, order = i, modifier = Modifier.animateItem().then(if (i == 0) Modifier.testTag("section:grid") else Modifier)) {
                Row(Modifier.graphicsLayer { alpha = gridAlpha }, horizontalArrangement = Arrangement.spacedBy(PosterGap)) {
                    rows[i].forEach { hit -> PosterTile(hub, hit, Modifier.weight(1f)) { onOpen(hit.show.toRef(hit.options)) } }
                    repeat(3 - rows[i].size) { Spacer(Modifier.weight(1f)) }
                }
                }
            }
            // The next batch on its way: a row of tile skeletons where it will land.
            if (loadingMore) item(key = "more") {
                Row(horizontalArrangement = Arrangement.spacedBy(PosterGap)) {
                    repeat(3) { PosterTileSkeleton(withStrip = mode == "soon", Modifier.weight(1f)) }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    }
}

/** A full-width switch where exactly one option is on. */
@Composable
internal fun Segmented(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Surface).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (k, label) ->
            val on = selected == k
            Text(
                label, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1,
                color = if (on) Palette.Text else Palette.TextDim, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .background(if (on) Palette.SurfaceHighest else Color.Transparent)
                    .clickable { Haptics.tick(); onSelect(k) }.padding(vertical = 9.dp),
            )
        }
    }
}

/** Space between Discover's posters side by side: the same 6dp as My List's swipe rows, so the posters are a little bigger. */
private val PosterGap = 6.dp

/**
 * Just the poster, and under it the foot: the app logos (up to three), the $ when renting or
 * buying is a way to watch, on Coming soon the date, and a green check when it's already in My
 * List. The poster carries the title, and
 * nothing covers it.
 */
@Composable
private fun PosterTile(hub: DeviceHub, hit: SearchHit, modifier: Modifier, onClick: () -> Unit) {
    val app = hit.included.firstOrNull()
    val date = hit.releaseDate?.let { d -> runCatching { java.time.LocalDate.parse(d) }.getOrNull() }
    // Already in My List? A green check at the start of the foot says so without opening it.
    val saved by hub.library.items.collectAsState()
    val inList = remember(saved, hit.show.id) { hub.library.find(hit.show) != null }
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Palette.SurfaceHigh).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            PosterArt(hit.show.poster, hit.show.title, Modifier.fillMaxSize())
        }
        // Paying is a way to watch it (or the only way it's coming): the same $ as My List. A
        // Coming soon movie headed to your app but out to rent now gets it beside the app's logo.
        val paidKnown = if (hit.options.isNotEmpty() && hit.included.isEmpty()) true else if (app != null && hit.releaseDate == null) false else null
        PosterFoot(
            hit.show.poster,
            tag = date?.let { dateBadge(it) }, tagColor = Palette.Accent,
            options = hit.included,
            paid = { PaidStampFor(hub, hit.show.id, hit.show.imdbId, known = paidKnown, inFoot = true) },
            inList = inList,
        )
    }
}

/** [PosterTile]'s skeleton: the poster and its foot. */
@Composable
private fun PosterTileSkeleton(withStrip: Boolean, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp))) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).skeleton(androidx.compose.ui.graphics.RectangleShape))
        Box(Modifier.fillMaxWidth().height(maxOf(PosterFootHeight, lineHeightOf(TagText.copy(fontSize = 10.5.sp)) + 10.dp)).background(Palette.SurfaceHigh))
    }
}

@Composable
private fun Chip(label: String, on: Boolean, compact: Boolean = false, onClick: () -> Unit) =
    AppChip(label, on, compact = compact, onClick = onClick)

@Composable
private fun SearchField(value: String, loading: Boolean, onChange: (String) -> Unit, onSearch: () -> Unit, onClear: () -> Unit, onVoice: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).background(Palette.SurfaceHigh).padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Search, null, tint = Palette.TextDim)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) FitText("Shows, movies, actors…", color = Palette.TextDim, style = MaterialTheme.typography.bodyLarge)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Palette.Text),
                cursorBrush = SolidColor(Palette.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (loading) BusyDot(8.dp)
        Spacer(Modifier.width(8.dp))
        if (value.isNotEmpty()) AppIconButton(AppIcons.Clear, "Clear", size = 34.dp, iconSize = 17.dp, tint = Palette.TextDim, background = Palette.SurfaceHighest, onClick = onClear)
        else AppIconButton(AppIcons.Mic, "Voice search", size = 36.dp, iconSize = 19.dp, background = Palette.SurfaceHighest, onClick = onVoice)
    }
}

// --------------------------------------------------------------------------- results

@Composable
private fun ResultCard(hub: DeviceHub, hit: SearchHit, onOpen: (TitleRef) -> Unit) {
    val show = hit.show
    val ref = show.toRef(hit.options)
    val saved by hub.library.items.collectAsState()
    val savedEntry = remember(saved, show.id) { hub.library.find(show) }
    val isSaved = savedEntry != null
    val best = hit.included.firstOrNull()
    val cheapest = hit.other.firstOrNull { it.price != null }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Palette.Surface).clickable { onOpen(ref) }.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // TMDB titles keep the poster they came with. Another catalog's poster can be wrong, so
            // its spot shimmers until TMDB's is checked: one poster, never one then another.
            val tmdbTitle = show.id.startsWith("tv/") || show.id.startsWith("movie/")
            val poster by produceState<String?>(if (tmdbTitle && show.poster != null) show.poster else PosterPending, show.id) {
                if (value == PosterPending) value = runCatching { hub.posterFor(show) }.getOrNull() ?: show.poster
            }
            Box(Modifier.width(64.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(Palette.SurfaceHigh)) {
                if (poster == PosterPending) Shimmer(Modifier.fillMaxSize()) else PosterArt(poster, show.title, Modifier.fillMaxSize())
                PaidStampFor(
                    hub, show.id, show.imdbId, known = if (hit.included.isNotEmpty()) false else if (hit.options.isNotEmpty()) true else null,
                    compact = true, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(show.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(show.year?.toString(), if (show.isSeries) "Show" else "Movie").joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                )
                Spacer(Modifier.height(6.dp))
                // Where it's available, as small app icons; paid ones show their price.
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    hit.included.take(4).forEach { ServiceBadge(it, 22) }
                    if (best == null && cheapest != null) {
                        ServiceBadge(cheapest, 22)
                        Text("${cheapest.label}", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                    } else if (hit.other.isNotEmpty()) {
                        Text("+${hit.other.size} paid", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                    }
                    if (hit.options.isEmpty()) {
                        // Not out yet? Say when and where instead of "Not streaming". Until that's
                        // known, a short skeleton line; then the answer fades in (no text swap).
                        val known = remember(show.id) { hub.knownAvailability(show.id) }
                        val up by produceState<Pair<Boolean, DeviceHub.Availability.Coming?>>(
                            if (known != null) true to (known as? DeviceHub.Availability.Coming) else false to null, show.id,
                        ) {
                            if (!value.first) value = true to (runCatching { hub.availability(show.id, show.imdbId) }.getOrNull() as? DeviceHub.Availability.Coming)
                        }
                        androidx.compose.animation.Crossfade(up, animationSpec = androidx.compose.animation.core.tween(220), label = "coming") { (answered, u) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (!answered) SkeletonLines(MaterialTheme.typography.bodySmall, Modifier.width(110.dp))
                                else if (u != null) {
                                    u.option?.let { ServiceBadge(it, 22) }
                                    Text((u.option?.let { "${it.serviceName} · " } ?: if (u.paidOnly) "Rent or buy · " else "Coming ") + dateBadge(u.date).lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }, style = MaterialTheme.typography.bodySmall, color = Palette.Accent)
                                } else Text(if (TvMazeIds.of(show.id) != null) "Coming soon" else "Not streaming", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                            }
                        }
                    }
                }
            }
            // One tap adds (or removes) without leaving search.
            // Same + / check as the title page's My List button.
            Spacer(Modifier.width(8.dp))
            AppIconButton(
                if (isSaved) AppIcons.Check else AppIcons.Add,
                if (isSaved) "Remove from My List" else "Add to My List",
                size = 36.dp, iconSize = 18.dp,
                tint = if (isSaved) Palette.Accent else Palette.Text,
                background = if (isSaved) Palette.Accent.copy(alpha = 0.16f) else Palette.SurfaceHigh,
            ) {
                if (savedEntry != null) hub.library.removeWithUndo(savedEntry.id) else hub.library.add(show)
            }
        }
        // A show in My List plays your next episode, the same as its page and My List (and asks
        // YouTube TV or the streaming app when both have it).
        val next = remember(savedEntry, show.id) {
            savedEntry?.takeIf { show.isSeries }?.let { t ->
                hub.library.cached(t.id)?.let { d -> hub.library.status(t, d).let { it.nextUp ?: it.latest } }
            }?.takeIf { it.aired && it.options.isNotEmpty() }
        }
        var choosing by remember(show.id) { mutableStateOf(false) }
        fun playNext(opt: app.tvremote.core.search.WatchOption) {
            val t = savedEntry ?: return
            val ep = next ?: return
            Guard.play(hub, "Play ${show.title}") { hub.library.play(t.id, show.title, ep, opt) }
        }
        if (choosing && next != null) PlayChoiceDialog(next, onDismiss = { choosing = false }) { choosing = false; playNext(it) }
        when {
            show.isSeries && next != null -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallAction("Episodes", Modifier.weight(1f)) { onOpen(ref) }
                SmallAction("Play ${next.code}", Modifier.weight(1f).playDim(), filled = true) {
                    if (playChoices(next).size == 2) choosing = true else playNext(next.options.first())
                }
            }
            show.isSeries -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallAction("Episodes", Modifier.weight(1f)) { onOpen(ref) }
                if (best != null) SmallAction("Play on ${best.serviceName}", Modifier.weight(1f).playDim(), filled = true) { Guard.play(hub, "Play ${show.title}") { hub.watch(best, show.title, series = true) } }
            }
            best != null -> PlayPill(best) { Guard.play(hub, "Play ${show.title}") { hub.watch(best, show.title, series = show.isSeries) } }
            cheapest != null -> SmallAction("${cheapest.label} on ${cheapest.serviceName}", Modifier.fillMaxWidth()) { onOpen(ref) }
        }
    }
}

/** [ResultCard]'s skeleton: poster, title and year, app icons, the + button and the action row. */
@Composable
private fun ResultCardSkeleton() {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Palette.Surface).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(64.dp).aspectRatio(2f / 3f).skeleton(RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                SkeletonLines(MaterialTheme.typography.titleMedium, width = 0.75f)
                SkeletonLines(MaterialTheme.typography.bodySmall, width = 0.35f)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { repeat(2) { Box(Modifier.size(22.dp).skeleton(RoundedCornerShape(6.dp))) } }
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(36.dp).skeleton(CircleShape))
        }
        Box(Modifier.fillMaxWidth().height(44.dp).skeleton(RoundedCornerShape(14.dp)))
    }
}

/** A poster address still being checked (see [ResultCard]). */
private const val PosterPending = "\u0000pending"

@Composable
private fun SmallAction(text: String, modifier: Modifier, filled: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.tactile(RoundedCornerShape(14.dp), onClick = onClick).height(44.dp).background(if (filled) Palette.Text else Palette.SurfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (filled) Palette.Background else Palette.Text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp))
    }
}

/** Sort for the Watch list: a small text button that opens a menu. Coming soon is always soonest first. */
@Composable
private fun SortMenu(sort: String, soonOnly: Boolean, iconOnly: Boolean = false, onSort: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val labels = sortLabels
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = !soonOnly) { Haptics.tick(); open = true }.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val label = if (soonOnly) "Soonest" else labels.first { it.first == sort }.second
            Icon(AppIcons.Sort, if (iconOnly) "Sort: $label" else null, tint = if (iconOnly) Palette.Text else Palette.TextDim, modifier = Modifier.size(if (iconOnly) 18.dp else 16.dp))
            if (!iconOnly) {
                Spacer(Modifier.width(4.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, color = Palette.Text, maxLines = 1, softWrap = false)
            }
        }
        if (open) AppSheet("Sort", onDismiss = { open = false }) {
            labels.forEach { (k, label) ->
                SheetRow(label, sortHints[k], selected = k == sort) { onSort(k); open = false }
            }
        }
    }
}

private val sortLabels = listOf("trending" to "Trending", "popular" to "Popular", "new" to "Newest")

private val sortHints = mapOf(
    "trending" to "What people are watching this week",
    "popular" to "Most popular overall",
    "newest" to "Latest releases first",
    "new" to "Latest releases first",
)

@Composable
private fun FilterButton(active: Int, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clip(CircleShape).background(if (active > 0) Palette.Text else Palette.Surface).clickable { Haptics.tick(); onClick() }, contentAlignment = Alignment.Center) {
        Icon(AppIcons.Tune, "Filters", tint = if (active > 0) Palette.Background else Palette.Text, modifier = Modifier.size(18.dp))
    }
}

/** Everything beyond type and sort: when (out now or coming soon) and genre. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FiltersSheet(
    trendType: String, soonOnly: Boolean, genreLabel: String?,
    onSoon: (Boolean) -> Unit, onGenre: (String?) -> Unit, onClear: () -> Unit, onClose: () -> Unit,
) {
    AppSheet(
        "Filters", onDismiss = onClose,
        action = { if (soonOnly || genreLabel != null) AppButton("Clear", style = ButtonStyle.Secondary, small = true, onClick = onClear) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SheetLabel("Genre")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Any", genreLabel == null) { onGenre(null) }
                app.tvremote.core.search.Tmdb.genres
                    .filter { g -> trendType == "all" || (if (trendType == "tv") g.tv else g.movie).isNotEmpty() }
                    .forEach { g -> Chip(g.label, genreLabel == g.label) { onGenre(g.label) } }
            }
            AppButton("Show results", Modifier.fillMaxWidth(), onClick = onClose)
        }
    }
}
