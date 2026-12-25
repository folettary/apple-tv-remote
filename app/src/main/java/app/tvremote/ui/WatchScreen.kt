package app.tvremote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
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
/** Tapping the Discover title while you're on it: back to the top, and the cursor in the search bar. */
object DiscoverTab {
    val reselect = androidx.compose.runtime.mutableIntStateOf(0)
}

/** Search everything, see where it streams (your services first), tap to play on the TV. */
@OptIn(ExperimentalLayoutApi::class)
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
    // Actors whose name matches: one row of faces, above the titles only when they're the better answer.
    var people by remember { mutableStateOf<List<app.tvremote.core.search.Person>>(emptyList()) }
    var peopleFirst by remember { mutableStateOf(false) }
    // The query the results on screen answer (they stay up while the next answer loads).
    var answered by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    var recents by remember { mutableStateOf(hub.prefs.recentSearches) }
    var searchType by rememberSaveable { mutableStateOf("all") }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val fieldFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    // Live search only with the free catalog; otherwise search when you press Search, to spare the paid quota.
    val live = hub.hasFreeSearch
    // Two pages you swipe between: Discover (what's out) and Coming soon.
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { 2 })
    // Decides up/down or sideways for every touch, so page swipes land and scrolls stay scrolls (PageSwipes.kt).
    val swipes = rememberPageSwipes(pager)
    val soonOnly = pager.currentPage == 1
    // What narrows the two pages, said as one sentence under the search bar (FilterLine.kt).
    var picks by rememberSaveable(stateSaver = FilterPicks.Saver) { mutableStateOf(FilterPicks()) }
    val tray = remember { FilterTray() }
    // Your apps that have a catalog to browse (YouTube TV recordings aren't one).
    val catalog = remember(hub.prefs.myServices) {
        hub.prefs.myServices.filter { it in app.tvremote.core.search.Tmdb.networkIds || it == "hulu" }
            .mapNotNull { id -> Services.byApiId(id)?.let { id to it } }.sortedBy { hub.myApps.rank(it.first) }
    }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // Scrolling the results puts the keyboard away.
    LaunchedEffect(listState) {
        androidx.compose.runtime.snapshotFlow { listState.isScrollInProgress }.collect { if (it) { focus.clearFocus(); keyboard?.hide() } }
    }

    fun keepRecent(q: String) {
        val t = q.trim()
        if (t.length < 2) return
        recents = (listOf(t) + recents.filterNot { it.equals(t, ignoreCase = true) }).take(8)
        hub.prefs.recentSearches = recents
    }

    fun runSearch() {
        if (query.isBlank()) return
        submitted = query
        keepRecent(query)
        focus.clearFocus()
    }

    // Live search: results follow the text as you type. Waits for a short pause so each
    // keystroke doesn't spend a search from the free daily quota; repeats come from a cache.
    // While typing, an empty answer waits a little longer before it's shown, so "Nothing found"
    // never flashes up mid-word; the last good results stay until then.
    var retryTick by remember { mutableStateOf(0) }
    LaunchedEffect(if (live) query else submitted, query.isBlank(), retryTick) {
        val q = (if (live) query else submitted).trim()
        if (query.isBlank()) { results = null; people = emptyList(); answered = ""; error = null; loading = false; return@LaunchedEffect }
        if (q.length < 2) {
            results = null; people = emptyList(); answered = ""; error = null; loading = false
            return@LaunchedEffect
        }
        fun show(hits: List<SearchHit>) {
            results = hits; people = hub.searchPeople(q); peopleFirst = hub.searchPeopleFirst(q); answered = q; error = null
        }
        hub.cachedSearch(q)?.let { if (it.isNotEmpty() || hub.searchPeople(q).isNotEmpty() || results == null) { show(it); loading = false; return@LaunchedEffect } }
        if (live) delay(350)
        loading = true
        try {
            val hits = hub.search(q)
            if (hits.isEmpty() && hub.searchPeople(q).isEmpty() && results != null && submitted != query) delay(900)
            show(hits)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Search failed"
        } finally {
            loading = false
        }
    }

    // Back steps out of the search before leaving the tab.
    BackHandler(enabled = query.isNotEmpty()) { query = ""; results = null; error = null; focus.clearFocus() }

    val hideKeyboard = { focus.clearFocus(); keyboard?.hide(); Unit }
    // Another page, or a search: the choices fold away. Back does it too, before leaving the tab.
    LaunchedEffect(soonOnly, focused, query.isNotEmpty()) { tray.close() }
    BackHandler(enabled = tray.open != null) { tray.close() }
    // The search bar and filter line scroll away with the posters, pixel for pixel under your finger
    // (fading as they go), and slide back the moment you scroll up. The posters move up by exactly
    // what the bar gives up, so nothing jumps. A half-hidden bar settles to the nearer side when
    // you let go. While you're searching it stays put.
    val searching = query.isNotEmpty()
    val pinBar = searching || results != null || focused
    val barHide = remember { mutableFloatStateOf(0f) } // pixels of the bar scrolled away
    val barFull = remember { mutableFloatStateOf(0f) } // the bar's full height in pixels
    val pinned = androidx.compose.runtime.rememberUpdatedState(pinBar)
    LaunchedEffect(pinBar) {
        if (pinBar && barHide.floatValue > 0f) androidx.compose.animation.core.animate(barHide.floatValue, 0f) { v, _ -> barHide.floatValue = v }
    }
    // The Discover title tapped while you're on it: the bar comes back and the cursor goes in it.
    val reselect = DiscoverTab.reselect.intValue
    val firstReselect = remember { reselect }
    LaunchedEffect(reselect) {
        if (reselect == firstReselect) return@LaunchedEffect
        if (barHide.floatValue > 0f) androidx.compose.animation.core.animate(barHide.floatValue, 0f) { v, _ -> barHide.floatValue = v }
        runCatching { fieldFocus.requestFocus() }
        keyboard?.show()
    }
    // What the top of the page takes of a scroll by [dy]: open filter choices fold away first, then
    // the bar hides (or comes back).
    fun takeScroll(dy: Float): Float {
        if (pinned.value || dy == 0f) return 0f
        if (dy < 0f) tray.fold(-dy).let { if (it > 0f) return -it }
        val before = barHide.floatValue
        val after = (before - dy).coerceIn(0f, barFull.floatValue)
        barHide.floatValue = after
        return before - after
    }
    val finger = remember { FingerScroll() }
    val tuck = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (available.y == 0f) return androidx.compose.ui.geometry.Offset.Zero
                val byFinger = source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput
                // The top of the page already moved with the finger: only what it left scrolls the posters.
                val left = finger.left
                if (byFinger && left != null) { finger.left = null; return androidx.compose.ui.geometry.Offset(0f, available.y - left) }
                if (byFinger) finger.scrolling = true
                // The part the top took is used up; the rest scrolls the posters.
                return androidx.compose.ui.geometry.Offset(0f, takeScroll(available.y))
            }
            override suspend fun onPostFling(consumed: androidx.compose.ui.unit.Velocity, available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                tray.release()
                val h = barHide.floatValue
                val full = barFull.floatValue
                if (!pinned.value && h > 0f && h < full) {
                    androidx.compose.animation.core.animate(h, if (h > full / 2) full else 0f, animationSpec = androidx.compose.animation.core.tween(180)) { v, _ -> barHide.floatValue = v }
                }
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
    // Titles from My List that match what's typed: shown first, at once, with no waiting on the network.
    val saved by hub.library.items.collectAsState()
    val typed = query.trim()
    val mine = remember(saved, typed) {
        if (typed.length < 2) emptyList()
        else saved.map { it to app.tvremote.core.search.Ranking.match(typed, it.title) }
            .filter { (t, m) -> m >= 75 || (m >= 55 && !app.tvremote.core.search.Ranking.isPartial(typed)) }
            .sortedByDescending { it.second }.map { it.first }.take(3)
    }
    val recentMatches = remember(recents, typed) {
        if (typed.isEmpty()) recents
        else recents.filter { it.startsWith(typed, ignoreCase = true) && !it.equals(typed, ignoreCase = true) }.take(2)
    }
    // Each page says when its filters leave it nothing to show.
    val nothing = remember { androidx.compose.runtime.mutableStateMapOf<Boolean, Boolean>() }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().followFinger(finger) { takeScroll(it) }) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            // The page titles double as the switch, and follow your finger as you swipe. While you
            // search, the results cover both pages, so the title just says Search.
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(searching, Modifier.weight(1f), transitionSpec = { liftMotion() }, label = "searchTitle") { on ->
                    if (on) Text(
                        "Search", style = MaterialTheme.typography.headlineMedium, fontSize = 28.sp, color = Palette.Text, maxLines = 1,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp).testTag("search-title"),
                    )
                    else PageTabs(listOf("Discover", "Coming soon"), pager, Modifier.fillMaxWidth().pageSwipes(swipes).padding(top = 8.dp, bottom = 4.dp)) { if (it == 0) DiscoverTab.reselect.intValue++ }
                }
                // Where Play goes: a round TV button, green dot when that room's TV is on.
                PlayTargetButton(hub)
            }
            Column(
                Modifier
                    .clip(GlowSides)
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
                    SearchField(
                        query, loading, focused, fieldFocus,
                        onFocus = { focused = it },
                        onChange = { query = it }, onSearch = { runSearch() }, onClear = { query = ""; results = null; error = null },
                        onVoice = {
                            try {
                                voice.launch(
                                    android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                        .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Say a show or movie"),
                                )
                            } catch (e: android.content.ActivityNotFoundException) {
                                error = "Voice search isn't available on this phone."
                            }
                        },
                    )
                    // Searching: All, Shows and Movies narrow the results (no sort or filters there).
                    AnimatedContent(searching, transitionSpec = { liftMotion() }, label = "searchChips") { on -> if (on) GlideRow(gap = 6.dp) {
                        listOf("all" to "All", "tv" to "Shows", "movie" to "Movies").forEach { (k, label) ->
                            Chip(label, searchType == k, compact = true) { hideKeyboard(); searchType = k }
                        }
                    }
                    // What you're looking at, in one sentence; each underlined part opens its choices below it.
                    else if (hub.hasFreeSearch) AnimatedContent(soonOnly, transitionSpec = { liftMotion() }, label = "filterLine") { soon ->
                        Column {
                            FilterLine(soon, picks, catalog, tray) { hideKeyboard(); picks = picks.clearedOn(soon) }
                            FilterChoices(soon, picks, catalog, tray) { picks = it }
                        }
                    } }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        val hits = results?.filter { h -> searchType == "all" || (searchType == "tv") == h.show.isSeries }
        // Results fade in one after another, each new answer too (a card already showing stays put).
        val reveal = rememberReveal("search", ready = hits != null, stage = hits)
        // Recent searches: the field is focused and empty, or what you're typing starts one.
        val showRecents = focused && typed.isEmpty() && recents.isNotEmpty()
        // Search rises over the page and the page settles back; clearing it brings the page forward
        // again, scrolled where it was. Results on their way out keep showing what they showed.
        val searchUp = searching || showRecents
        val nowShown = SearchShown(recentMatches, showRecents, mine, searching, loading, hits, error, answered, people, peopleFirst)
        val kept = remember { arrayOf(nowShown) }
        if (searchUp) kept[0] = nowShown
        val places = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        AnimatedContent(searchUp, Modifier.fillMaxSize().nestedScroll(tuck).tapCloses(tray), transitionSpec = { searchMotion() }, label = "search") { up -> places.SaveableStateProvider(up) {
        if (up) {
            val (recentMatches, showRecents, mine, searching, loading, hits, error, answered, people, peopleFirst) = kept[0]
            // Searching: results take over the page, across both Discover and Coming soon.
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = LocalUnderBar.current),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (recentMatches.isNotEmpty() && (showRecents || mine.isEmpty())) {
                    item(key = "recent-label") { Text("RECENT", style = SectionLabel, modifier = Modifier.padding(top = 2.dp)) }
                    items(recentMatches, key = { "recent-$it" }) { r ->
                        // Forgetting one fades it out and the rest close the gap.
                        Box(Modifier.animateItem()) {
                            RecentRow(r, onPick = { query = r; submitted = r; keepRecent(r); hideKeyboard() }) {
                                recents = recents - r; hub.prefs.recentSearches = recents
                            }
                        }
                    }
                }
                // My List first: matches you can play at once, before anything from the network.
                if (mine.isNotEmpty()) {
                    item(key = "mine-label") { Text("IN MY LIST", style = SectionLabel, modifier = Modifier.padding(top = 4.dp)) }
                    items(mine, key = { "mine-${it.id}" }) { t -> Box(Modifier.animateItem()) { MyListMatchRow(hub, t) { keepRecent(typed); onOpen(t.toRef()) } } }
                }
                // Searching: placeholder rows shaped like results, not a spinner.
                if (searching && loading && hits == null) items(3, key = { "skeleton-$it" }) { ResultRowSkeleton() }
                error?.let { msg -> item(key = "error") { ErrorCard("Search didn't work", msg) { retryTick++ } } }
                if (searching && hits != null) {
                    val mineIds = mine.map { it.id }.toSet()
                    // Titles already shown under In My List aren't repeated.
                    val shown = hits.distinctBy { it.show.id }.filter { h -> (hub.library.find(h.show)?.id ?: h.show.id) !in mineIds }
                    // The best match gets a big card with Play, when it's a clear answer and no actor beats it.
                    val best = shown.firstOrNull()?.takeIf { h ->
                        !peopleFirst && app.tvremote.core.search.Ranking.match(answered, h.show.title) >= 75 && hub.library.find(h.show) == null
                    }
                    // Reveal order, worked out before the rows are drawn.
                    var o = 0
                    val peopleTop = if (peopleFirst && people.isNotEmpty()) o++ else -1
                    val bestAt = if (best != null) o++ else -1
                    val peopleBelow = if (!peopleFirst && people.isNotEmpty()) o++ else -1
                    val start = o
                    if (peopleTop >= 0) {
                        item(key = "people-label") { Text("PEOPLE", style = SectionLabel, modifier = Modifier.padding(top = 4.dp)) }
                        item(key = "people") { Revealed(reveal, order = peopleTop) { PeopleRow(people) { keepRecent(typed); onPerson(it) } } }
                    }
                    if (best != null) item(key = "best-${best.show.id}") {
                        Revealed(reveal, order = bestAt) {
                            androidx.compose.runtime.CompositionLocalProvider(LocalPlayLight provides rememberPosterLight(best.show.poster)) { ResultCard(hub, best) { keepRecent(typed); onOpen(it) } }
                        }
                    }
                    if (peopleBelow >= 0) {
                        item(key = "people-label") { Text("PEOPLE", style = SectionLabel, modifier = Modifier.padding(top = 4.dp)) }
                        item(key = "people") { Revealed(reveal, order = peopleBelow) { PeopleRow(people) { keepRecent(typed); onPerson(it) } } }
                    }
                    val rest = shown.filter { it !== best }
                    if (rest.isNotEmpty()) item(key = "titles-label") {
                        Text(if (best != null || people.isNotEmpty() || mine.isNotEmpty()) "MORE RESULTS" else "SHOWS AND MOVIES", style = SectionLabel, modifier = Modifier.padding(top = 4.dp))
                    }
                    itemsIndexed(rest, key = { _, it -> it.show.id }) { i, hit ->
                        Revealed(reveal, order = start + i) { ResultRow(hub, hit) { keepRecent(typed); onOpen(it) } }
                    }
                    if (shown.isEmpty() && people.isEmpty() && mine.isEmpty() && !loading && error == null) item(key = "empty") {
                        // A word still being typed: only well-known titles show for it, so say so instead of "nothing".
                        if (app.tvremote.core.search.Ranking.isPartial(answered)) EmptyState("Keep typing", "Shows and movies appear once a title matches what you've typed.", icon = AppIcons.Search)
                        else EmptyState("Nothing found", "Check the spelling, or search for an actor instead.", icon = AppIcons.Search)
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        } else if (hub.hasFreeSearch) {
            // Swiping literally slides the next page in; each page keeps its own place and posters.
            // The holiday shelf is a row, and takes the sideways swipes that start on it.
            androidx.compose.runtime.CompositionLocalProvider(LocalPageSwipes provides swipes) {
            androidx.compose.foundation.pager.HorizontalPager(
                pager, Modifier.fillMaxSize().pageSwipes(swipes).then(swipes.edge), beyondViewportPageCount = 1, key = { it }, userScrollEnabled = false,
            ) { page ->
                Box(propagateMinConstraints = true) {
                    val soon = page == 1
                    val filters = BrowseFilters(
                        type = picks.typeOn(soon), genreLabel = picks.genreOn(soon), apps = picks.apps.toSet(),
                        hideSaved = picks.hideSaved, includePaid = picks.includePaid, showsTheaters = picks.showsTheaters, soonKind = if (soon) picks.soonKind else "all",
                        season = if (soon) null else picks.season,
                    )
                    BrowsePage(
                        hub, if (soon) "soon" else picks.sort, filters, onOpen,
                        onShowAll = if (picks.changedOn(soon)) ({ picks = picks.clearedOn(soon) }) else null, onScroll = hideKeyboard,
                        shown = pager.currentPage == page, onSeason = { h -> tray.close(); picks = picks.copy(season = h) },
                        onNothing = { nothing[soon] = it },
                    )
                }
            }
            }
        }
        } }
    }
    // Where the bar was: straight to what you picked. The bar's shade is over the page, so this has its own.
    val shade by androidx.compose.animation.core.animateFloatAsState(if (tray.open != null) 1f else 0f, tween(300), label = "seeShade")
    if (shade > 0f) Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(LocalUnderBar.current + 16.dp).graphicsLayer { alpha = shade }.background(
            androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, 0.7f to Palette.Background.copy(alpha = 0.78f), 1f to Palette.Background.copy(alpha = 0.96f)),
        ),
    )
    SeeFiltered(
        soonOnly, picks, catalog, tray, nothing = nothing[soonOnly] == true && picks.changedOn(soonOnly),
        Modifier.align(Alignment.BottomCenter).padding(horizontal = 20.dp).padding(bottom = (LocalUnderBar.current - BarRoom).coerceAtLeast(0.dp) + 16.dp),
    ) { Haptics.tick(); picks = picks.clearedOn(soonOnly) }
    }
}

/**
 * The finger on the page, measured from the screen. The posters can't tell how far it went while the
 * top of the page gives way: they slide along under it, so to them it hardly moves, and the bar went
 * away at half the finger's speed.
 */
private class FingerScroll {
    /** The posters are being scrolled up or down by this touch. */
    var scrolling = false
    /** What the top of the page didn't take, for the posters; null when it's not following. */
    var left: Float? = null
}

private fun Modifier.followFinger(finger: FingerScroll, take: (Float) -> Float): Modifier = composed {
    val now = androidx.compose.runtime.rememberUpdatedState(take)
    pointerInput(finger) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                val c = e.changes.singleOrNull()
                if (c == null || !c.pressed || !c.previousPressed) { finger.scrolling = false; finger.left = null; continue }
                val dy = c.position.y - c.previousPosition.y
                if (finger.scrolling && dy != 0f) finger.left = (finger.left ?: 0f) + dy - now.value(dy)
            }
        }
    }
}

/** What the search results show, held still while they leave. */
private data class SearchShown(
    val recentMatches: List<String>, val showRecents: Boolean, val mine: List<app.tvremote.devices.SavedTitle>, val searching: Boolean, val loading: Boolean,
    val hits: List<SearchHit>?, val error: String?, val answered: String, val people: List<app.tvremote.core.search.Person>, val peopleFirst: Boolean,
)

/** Search (true) rises out of the page as the page settles back a little; closing it is the reverse. */
private fun AnimatedContentTransitionScope<Boolean>.searchMotion(): ContentTransform {
    val glide = tween<Float>(360, easing = Motion.Glide)
    return if (targetState) ContentTransform(
        fadeIn(tween(220, delayMillis = 40)) + slideInVertically(tween(360, easing = Motion.Glide)) { it / 10 },
        fadeOut(tween(180)) + scaleOut(glide, targetScale = 0.95f),
        targetContentZIndex = 1f, sizeTransform = null,
    ) else ContentTransform(
        fadeIn(tween(260, delayMillis = 40)) + scaleIn(glide, initialScale = 0.95f),
        fadeOut(tween(160)) + slideOutVertically(tween(300, easing = Motion.Glide)) { it / 10 },
        targetContentZIndex = 0f, sizeTransform = null,
    )
}

/** The title and chips above it, changing with the page: the new ones rise in as the old lift away. */
private fun AnimatedContentTransitionScope<Boolean>.liftMotion(): ContentTransform {
    val up = if (targetState) 1 else -1
    val glide = tween<androidx.compose.ui.unit.IntOffset>(300, easing = Motion.Glide)
    return ContentTransform(
        fadeIn(tween(200, delayMillis = 70)) + slideInVertically(glide) { up * it / 2 },
        fadeOut(tween(120)) + slideOutVertically(glide) { -up * it / 2 },
        sizeTransform = SizeTransform(clip = false) { _, _ -> tween(300, easing = Motion.Glide) },
    )
}

/** What a browse page shows: type ("all", "tv", "movie"), genre, apps, and Coming soon's own choices. */
private data class BrowseFilters(
    val type: String, val genreLabel: String?, val apps: Set<String>, val hideSaved: Boolean, val includePaid: Boolean, val showsTheaters: Boolean, val soonKind: String, val season: app.tvremote.core.search.Holiday? = null,
)

/** One page of posters (Discover or Coming soon), with its own scroll position and endless loading. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun BrowsePage(hub: DeviceHub, mode: String, filters: BrowseFilters, onOpen: (TitleRef) -> Unit, onShowAll: (() -> Unit)?, onScroll: () -> Unit, shown: Boolean, onSeason: (app.tvremote.core.search.Holiday) -> Unit, onNothing: (Boolean) -> Unit) {
    val trendType = filters.type
    val genreLabel = filters.genreLabel
    val apps = filters.apps
    val season = filters.season
    val genre = app.tvremote.core.search.Tmdb.genres.firstOrNull { it.label == genreLabel }
    val scope = rememberCoroutineScope()
    // Starts from the list as it last looked (kept on the phone), so the page draws at once; the
    // fresh list replaces it when it's in.
    var browse by remember { mutableStateOf(hub.knownBrowse(mode, trendType, genre, apps, season)) }
    var loadingMore by remember { mutableStateOf(false) }
    // True once [browse] is this run's own list for the current filters (more can load after it).
    var live by remember { mutableStateOf(false) }
    // Switching filters keeps the current posters on screen (softly dimmed) until the new ones
    // are ready, then fades them in: no blank flash, no jump.
    var switching by remember { mutableStateOf(false) }
    val filterKey = "$mode|$trendType|$genreLabel|${apps.sorted()}|${season?.id}"
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(filterKey) {
        live = false
        loadingMore = false
        val known = hub.knownBrowse(mode, trendType, genre, apps, season)
        if (known != null) browse = known
        switching = known == null && browse != null
        val fresh = runCatching { hub.browse(mode, trendType, genre, apps = apps, season = season) }.getOrNull()
        browse = fresh ?: known ?: emptyList()
        live = fresh != null
        switching = false
    }
    // What's left after the filters that don't need the network: saved titles hidden, Coming
    // soon's new shows / new seasons, and titles coming only to rent or buy (off unless asked for) or to theaters.
    val saved by hub.library.items.collectAsState()
    val list = remember(browse, saved, filters) {
        browse?.filter { h ->
            (!filters.hideSaved || hub.library.find(h.show) == null) &&
                (mode != "soon" || (if (h.theaters) filters.showsTheaters else filters.includePaid || h.included.isNotEmpty())) &&
                when (filters.soonKind) {
                    "new" -> h.show.isSeries && h.season == null
                    "seasons" -> h.season != null
                    else -> true
                }
        }?.let { l -> if (mode == "soon") l.sortedBy { it.releaseDate ?: "9999" } else l } // a date's titles sit together under it
    }
    // Really nothing: not while it's still looking, or while more is on its way.
    val empty = list != null && list.isEmpty() && !(loadingMore || (live && hub.browseHasMore(mode, trendType, genre, apps, season) && browse.orEmpty().isNotEmpty()))
    LaunchedEffect(empty && !switching) { onNothing(empty && !switching) }
    // The holiday that's near has a shelf of its own on top, until you pick one yourself. It goes by
    // the rest of the line (only shows, only some apps), and is gone when that leaves too few.
    val today = remember(shown) { HouseClock.now().toLocalDate() }
    val near = if (mode == "soon" || season != null || !hub.hasFreeSearch) null else remember(today) { app.tvremote.core.search.Holiday.near(today) }
    val shelfKey = "$trendType|$genreLabel|${apps.sorted()}|${near?.id}"
    fun forShelf() = near?.let { hub.knownBrowse("trending", trendType, genre, apps, it) }
    var shelf by remember(shelfKey) { mutableStateOf(forShelf()) }
    LaunchedEffect(shelfKey, live) {
        // After the page's own list, which matters more.
        if (near != null && (live || shelf == null && browse != null)) shelf = runCatching { hub.browse("trending", trendType, genre, apps = apps, season = near) }.getOrNull() ?: shelf ?: emptyList()
    }
    val shelfHits = remember(shelf, saved, filters.hideSaved) { shelf?.filter { !filters.hideSaved || hub.library.find(it.show) == null }?.take(DeviceHub.HOLIDAY_SHELF) }
    // Posters a little below the screen, fetched ahead so they're there when you scroll to them.
    LaunchedEffect(list) { list?.let { l -> Prefetch.images(context, l.take(36).map { it.show.poster }) } }
    val gridAlpha by androidx.compose.animation.core.animateFloatAsState(if (switching) 0.35f else 1f, label = "grid")
    // Another filter: posters in both lists glide to their new places and the new ones grow in.
    val shuffle = remember { Shuffle() }
    val ids = remember(list) { list?.map { it.show.id } }
    shuffle.listChanged(ids)
    // First load: tile skeletons, then the grid fades in row by row (at once when it was kept from last time).
    val reveal = rememberReveal(mode, ready = browse != null, instant = browse != null, stage = shuffle.stage)
    fun loadMore() {
        if (loadingMore || !live || browse == null || !hub.browseHasMore(mode, trendType, genre, apps, season)) return
        val forKey = filterKey
        loadingMore = true
        scope.launch {
            val more = runCatching { hub.browse(mode, trendType, genre, more = true, apps = apps, season = season) }.getOrNull()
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
            val fresh = runCatching { hub.browse(mode, trendType, genre, fresh = true, apps = apps, season = season) }.getOrNull()
            if (forKey == filterKey && fresh != null) { browse = fresh; live = true }
            refreshing = false
        }
    }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(listState) {
        androidx.compose.runtime.snapshotFlow { listState.isScrollInProgress }.collect { if (it) onScroll() }
    }
    // Another filter: its list starts from the top.
    val topFor = remember { arrayOf(filters to mode) }
    LaunchedEffect(filters, mode) { if (topFor[0] != filters to mode) { topFor[0] = filters to mode; listState.scrollToItem(0) } }
    // The Discover title tapped while you're on it: back to the top.
    val reselect = DiscoverTab.reselect.intValue
    val firstReselect = remember { reselect }
    LaunchedEffect(reselect) { if (reselect != firstReselect) listState.animateScrollToItem(0) }
    // Endless list: the next batch loads as you near the bottom.
    LaunchedEffect(listState, filterKey, live) {
        androidx.compose.runtime.snapshotFlow {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 4
        }.collect { nearEnd -> if (nearEnd) loadMore() }
    }
    // How far from either end of Coming soon its light starts moving toward the first or last row.
    val lightReach = with(androidx.compose.ui.platform.LocalDensity.current) { 260.dp.toPx() }
    // Long press on a poster: add it or play it without opening its page.
    var quick by remember { mutableStateOf<SearchHit?>(null) }
    Leaving(quick) { h -> QuickActions(hub, h, onOpen = { quick = null; onOpen(h.toRef(season ?: near)) }) { quick = null } }
    PullRefresh(refreshing, { refresh() }, Modifier.fillMaxSize()) {
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 20.dp).testTag(if (reveal.open && browse != null) "reveal:open" else "reveal:hold"),
        state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = LocalUnderBar.current), verticalArrangement = Arrangement.spacedBy(if (mode == "soon") 10.dp else PosterGap),
    ) {
        if (list == null) {
            // First load: tile-shaped skeletons in the same grid (under their dates on Coming soon), not a spinner.
            if (mode == "soon") {
                item(key = "skeleton-head") { SoonHeaderSkeleton(Modifier.testTag("section:grid")) }
                items(3, key = { "skeleton-$it" }) { SoonRowSkeleton() }
            } else
            items(4, key = { "skeleton-$it" }) { i ->
                Row(if (i == 0) Modifier.testTag("section:grid") else Modifier, horizontalArrangement = Arrangement.spacedBy(PosterGap)) {
                    repeat(3) { PosterTileSkeleton(Modifier.weight(1f)) }
                }
            }
        } else if (empty) item {
            val hint = if (onShowAll != null) "Change a word in the line above, or start over." else "Pull down to check again."
            if (mode == "soon") EmptyState("Nothing coming up here yet", hint, icon = AppIcons.Schedule, action = onShowAll?.let { "Show everything" }, onAction = onShowAll)
            else EmptyState("Nothing here on your apps right now", hint, icon = AppIcons.Movie, action = onShowAll?.let { "Show everything" }, onAction = onShowAll)
        } else {
            if (near != null && (shelfHits == null || shelfHits.size >= 3)) item(key = "holiday") {
                Revealed(reveal, order = 0, modifier = Modifier.animateItem(fadeInSpec = null, placementSpec = null, fadeOutSpec = tween(160)).padding(bottom = 8.dp)) {
                    HolidayShelf(hub, near, shelfHits, today, moving = shown, onSeeAll = { onSeason(near) }, onLongClick = { Haptics.heavy(); quick = it }) { onOpen(it.toRef(near)) }
                }
            }
            // Coming soon in date groups: This week, Next week, then each month.
            val groups: List<Pair<SoonGroup?, List<SearchHit>>> =
                if (mode == "soon") list.groupBy { soonGroup(it.releaseDate) }.toList() else listOf(null to list)
            var rowNo = 0
            groups.forEachIndexed { gi, (group, hitsInGroup) ->
                if (group != null) item(key = "group-$mode-${group.key}") {
                    SoonHeader(
                        group.title, group.note ?: "${hitsInGroup.size} ${if (hitsInGroup.size == 1) "title" else "titles"}",
                        Modifier.padding(top = if (gi == 0) 0.dp else 8.dp).testTag(if (gi == 0) "section:grid" else "group"),
                    )
                }
                val rows = hitsInGroup.chunked(3)
                rows.forEachIndexed { i, row ->
                    // The row above ends on the same date: its line carries on here without the name again.
                    val goesOn = i > 0 && rows[i - 1].last().releaseDate == row.first().releaseDate
                    val at = rowNo++
                    val rowKey = "browse-${group?.key}-$i"
                    item(key = rowKey) {
                        Revealed(reveal, order = at, modifier = Modifier.animateItem(fadeInSpec = null, placementSpec = null, fadeOutSpec = tween(160)).then(if (at == 0 && group == null) Modifier.testTag("section:grid") else Modifier)) {
                            if (group != null) Box(Modifier.graphicsLayer { alpha = gridAlpha }) {
                                SoonRow(
                                    hub, row, goesOn, lit = { listState.soonLit(rowKey, lightReach) }, tile = { col, hit -> shuffle.tile(hit.show.id, at * 3 + col) },
                                    onLongClick = { Haptics.heavy(); quick = it },
                                ) { onOpen(it.show.toRef(it.options)) }
                            } else Row(Modifier.graphicsLayer { alpha = gridAlpha }, horizontalArrangement = Arrangement.spacedBy(PosterGap)) {
                                row.forEachIndexed { col, hit -> key(hit.show.id) {
                                    PosterTile(
                                        hub, hit, Modifier.weight(1f).then(shuffle.tile(hit.show.id, at * 3 + col)),
                                        onLongClick = { Haptics.heavy(); quick = hit },
                                    ) { onOpen(hit.toRef(season)) }
                                } }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
            // The next batch on its way: a row of tile skeletons where it will land.
            if (loadingMore) item(key = "more") {
                if (mode == "soon") SoonRowSkeleton() else Row(horizontalArrangement = Arrangement.spacedBy(PosterGap)) {
                    repeat(3) { PosterTileSkeleton(Modifier.weight(1f)) }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    }
}

/** A Coming soon date group: "This week" (with its dates), "Next week", or a month. */
internal data class SoonGroup(val key: String, val title: String, val note: String? = null)

private val groupDay = java.time.format.DateTimeFormatter.ofPattern("MMM d")

internal fun soonGroup(date: String?, today: java.time.LocalDate = java.time.LocalDate.now()): SoonGroup {
    val d = date?.let { runCatching { java.time.LocalDate.parse(it.take(10)) }.getOrNull() } ?: return SoonGroup("later", "Later")
    val days = java.time.temporal.ChronoUnit.DAYS.between(today, d)
    return when {
        days < 7 -> SoonGroup("week0", "This week", "${today.format(groupDay)} – ${today.plusDays(6).format(groupDay).let { if (it.substringBefore(' ') == today.format(groupDay).substringBefore(' ')) it.substringAfter(' ') else it }}")
        days < 14 -> SoonGroup("week1", "Next week", "${today.plusDays(7).format(groupDay)} – ${today.plusDays(13).let { e -> if (e.month == today.plusDays(7).month) e.dayOfMonth.toString() else e.format(groupDay) }}")
        else -> {
            val name = d.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
            SoonGroup("m${d.year}-${d.monthValue}", if (java.time.temporal.ChronoUnit.MONTHS.between(today.withDayOfMonth(1), d.withDayOfMonth(1)) >= 11) "$name ${d.year}" else name)
        }
    }
}

/** A recent search: tap to search it again, ✕ to forget it. */
@Composable
private fun RecentRow(text: String, onPick: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tactile(Corners.Card) { onPick() }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(Palette.SurfaceHigh), contentAlignment = Alignment.Center) {
            Icon(AppIcons.Schedule, null, tint = Palette.TextDim, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        AppIconButton(AppIcons.Close, "Forget $text", size = 30.dp, iconSize = 14.dp, tint = Palette.TextDim, background = Color.Transparent, onClick = onRemove)
    }
}

/** Actors for a search, as one sideways row of faces (tap one for their page). */
@Composable
private fun PeopleRow(people: List<app.tvremote.core.search.Person>, onPerson: (app.tvremote.core.search.Person) -> Unit) {
    val wide = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        people.forEach { p ->
            val spot = remember(p.id) { RowSpot() }
            Column(
                Modifier.width(82.dp * wide).tactile(Corners.Small) { FaceFlight.tapped(p, spot.rect); onPerson(p) }.padding(vertical = 6.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Headshot(p, 60.dp, Modifier.growsFrom(spot))
                Spacer(Modifier.height(6.dp))
                WordText(p.name, style = MaterialTheme.typography.labelMedium, color = Palette.Text, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2)
                Text(p.knownFor.firstOrNull() ?: "Actor", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Space between posters side by side (Discover, actor pages): the same as My List's. */
internal val PosterGap = StripGap

/**
 * The poster, and under it the same line as in My List and Coming soon: show or movie, the check when
 * it's already in My List, the $ when renting or buying is a way to watch, and its apps.
 * (Coming soon adds its dates, see SoonRow.kt.)
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PosterTile(hub: DeviceHub, hit: SearchHit, modifier: Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val saved by hub.library.items.collectAsState()
    val inList = remember(saved, hit.show.id) { hub.library.find(hit.show) != null }
    WarmWhenShown(hit.show.id, hit.show.isSeries)
    Column(modifier.combinedClickable(onLongClick = onLongClick, onLongClickLabel = "More", onClick = onClick)) {
        PosterCard(hit.show.poster, hit.show.title) { HitLine(hub, hit, inList) }
    }
}

/** [PosterTile]'s skeleton: the poster and its line. */
@Composable
private fun PosterTileSkeleton(modifier: Modifier) {
    PosterCardSkeleton(modifier)
}

@Composable
private fun Chip(label: String, on: Boolean, compact: Boolean = false, onClick: () -> Unit) =
    AppChip(label, on, compact = compact, onClick = onClick)

@Composable
private fun SearchField(
    value: String, loading: Boolean, focused: Boolean, focusRequester: androidx.compose.ui.focus.FocusRequester, onFocus: (Boolean) -> Unit,
    onChange: (String) -> Unit, onSearch: () -> Unit, onClear: () -> Unit, onVoice: () -> Unit,
) {
    // Tapped: the field lifts a touch and its edge lights up.
    val lit by animateFloatAsState(if (focused) 1f else 0f, tween(260, easing = Motion.Glide), label = "searchFocus")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(Corners.Card)
            .background(androidx.compose.ui.graphics.lerp(Palette.SurfaceHigh, Palette.SurfaceHighest, lit * 0.6f))
            .border(1.5.dp, Palette.Accent.copy(alpha = 0.75f * lit), Corners.Card)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Search, null, tint = androidx.compose.ui.graphics.lerp(Palette.TextDim, Palette.Accent, lit))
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
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).onFocusChanged { onFocus(it.isFocused) },
            )
        }
        AnimatedVisibility(loading, enter = fadeIn(tween(160)) + scaleIn(Motion.pop()), exit = fadeOut(tween(160)) + scaleOut(tween(160))) { BusyDot(8.dp) }
        Spacer(Modifier.width(8.dp))
        PopSwap(value.isNotEmpty()) { typed -> if (typed) AppIconButton(AppIcons.Clear, "Clear", size = 34.dp, iconSize = 17.dp, tint = Palette.TextDim, background = Palette.SurfaceHighest, onClick = onClear)
        else AppIconButton(AppIcons.Mic, "Voice search", size = 36.dp, iconSize = 19.dp, background = Palette.SurfaceHighest, onClick = onVoice) }
    }
}

// --------------------------------------------------------------------------- results

@Composable
private fun ResultCard(hub: DeviceHub, hit: SearchHit, onOpen: (TitleRef) -> Unit) {
    val show = hit.show
    val ref = show.toRef(hit.options)
    val saved by hub.library.items.collectAsState()
    val savedEntry = remember(saved, show.id) { hub.library.find(show) }
    WarmWhenShown(show.id, show.isSeries)
    val isSaved = savedEntry != null
    val best = hit.included.firstOrNull()
    val cheapest = hit.other.firstOrNull { it.price != null }

    Column(
        Modifier.fillMaxWidth().clip(Corners.Large).background(Palette.Surface).clickable { onOpen(ref) }.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // TMDB titles keep the poster they came with. Another catalog's poster can be wrong, so
            // its spot shimmers until TMDB's is checked: one poster, never one then another.
            val tmdbTitle = show.id.startsWith("tv/") || show.id.startsWith("movie/")
            val poster by produceState<String?>(if (tmdbTitle && show.poster != null) show.poster else PosterPending, show.id) {
                if (value == PosterPending) value = runCatching { hub.posterFor(show) }.getOrNull() ?: show.poster
            }
            val posterSpot = remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
            FlyToMyListOnSave(isSaved, posterSpot, poster.takeIf { it != PosterPending })
            Box(Modifier.width(64.dp).aspectRatio(2f / 3f).flightSource(posterSpot).clip(Corners.Small).background(Palette.SurfaceHigh)) {
                if (poster == PosterPending) Shimmer(Modifier.fillMaxSize()) else PosterArt(poster, show.title, Modifier.fillMaxSize())
                PaidStampFor(
                    hub, show.id, show.imdbId, known = if (hit.included.isNotEmpty()) false else if (hit.options.isNotEmpty()) true else null,
                    compact = true, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                WordText(show.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(metaLine(show), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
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
                                    if (u.theaters) Icon(AppIcons.Projector, null, tint = ProjectorLight, modifier = Modifier.size(18.dp))
                                    Text((u.option?.let { "${it.serviceName} · " } ?: if (u.theaters) "In theaters " else if (u.paidOnly) "Rent or buy · " else "Coming ") + dateBadge(u.date).lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }, style = MaterialTheme.typography.bodySmall, color = if (u.theaters) ProjectorLight else Palette.Accent)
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
            Guard.play(hub, "Play ${show.title}", show.poster) { hub.library.play(t.id, show.title, ep, opt) }
        }
        Leaving(next.takeIf { choosing }) { ep -> PlayChoiceDialog(ep, onDismiss = { choosing = false }) { choosing = false; playNext(it) } }
        when {
            show.isSeries && next != null -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallAction("Episodes", Modifier.weight(1f)) { onOpen(ref) }
                PlayButton("Play ${next.code}", Modifier.weight(1f).playDim(), small = true) {
                    if (playChoices(next).size == 2) choosing = true else playNext(next.options.first())
                }
            }
            show.isSeries -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallAction("Episodes", Modifier.weight(1f)) { onOpen(ref) }
                if (best != null) PlayButton("Play on ${best.serviceName}", Modifier.weight(1f).playDim(), small = true) { Guard.play(hub, "Play ${show.title}", show.poster) { hub.watch(best, show.title, series = true) } }
            }
            best != null -> PlayPill(best) { Guard.play(hub, "Play ${show.title}", show.poster) { hub.watch(best, show.title, series = show.isSeries) } }
            cheapest != null -> SmallAction("${cheapest.label} on ${cheapest.serviceName}", Modifier.fillMaxWidth()) { onOpen(ref) }
        }
    }
}

/** A poster address still being checked (see [ResultCard]). */
private const val PosterPending = "\u0000pending"

@Composable
private fun SmallAction(text: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.tactile(Corners.Card, onClick = onClick).height(44.dp).background(Palette.SurfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Palette.Text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp))
    }
}

// --------------------------------------------------------------------------- compact results

/**
 * One search result as a compact row: poster, title, year · type · country, where it streams,
 * and a round + (My List) and ▶ (play on your app) at the right. Tapping the row opens its page.
 */
@Composable
private fun ResultRow(hub: DeviceHub, hit: SearchHit, onOpen: (TitleRef) -> Unit) {
    val show = hit.show
    val ref = show.toRef(hit.options)
    val saved by hub.library.items.collectAsState()
    val savedEntry = remember(saved, show.id) { hub.library.find(show) }
    WarmWhenShown(show.id, show.isSeries)
    val best = hit.included.firstOrNull()
    val cheapest = hit.other.firstOrNull { it.price != null }
    Row(
        Modifier.fillMaxWidth().tactile(Corners.Card) { onOpen(ref) }.padding(vertical = 6.dp).testTag("result-row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(46.dp).aspectRatio(2f / 3f).clip(Corners.Small).background(Palette.SurfaceHigh)) {
            PosterArt(show.poster, show.title, Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            WordText(show.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Palette.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(metaLine(show), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                hit.included.distinctBy { it.serviceName }.take(3).forEach { ServiceBadge(it, 18) }
                when {
                    best == null && cheapest != null -> { ServiceBadge(cheapest, 18); Text(cheapest.label, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 1) }
                    best != null && hit.other.isNotEmpty() -> Text("+${hit.other.size} paid", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 1)
                    hit.options.isEmpty() -> ComingOrNot(hub, show)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        AppIconButton(
            if (savedEntry != null) AppIcons.Check else AppIcons.Add,
            if (savedEntry != null) "Remove from My List" else "Add to My List",
            size = 34.dp, iconSize = 17.dp,
            tint = if (savedEntry != null) Palette.Accent else Palette.Text,
            background = if (savedEntry != null) Palette.Accent.copy(alpha = 0.16f) else Palette.SurfaceHigh,
        ) { if (savedEntry != null) hub.library.removeWithUndo(savedEntry.id) else hub.library.add(show) }
        if (best != null) {
            Spacer(Modifier.width(8.dp))
            PlayLamp(rememberPosterLight(show.poster), 34.dp, "Play on ${best.serviceName}", Modifier.playDim()) {
                Guard.play(hub, "Play ${show.title}", show.poster) { hub.watch(best, show.title, series = show.isSeries) }
            }
        }
    }
}

/** "2005 · Show · UK": the year, show or movie, and where it was made when that's not the US. */
internal fun metaLine(show: app.tvremote.core.search.Show): String = listOfNotNull(
    show.year?.toString(), if (show.isSeries) "Show" else "Movie",
    show.country?.takeIf { it != "US" }?.let { c -> if (c == "GB") "UK" else java.util.Locale("", c).displayCountry.takeIf { it.isNotBlank() } ?: c },
).joinToString(" · ")

/** Not out on any app: when and where it's coming, once known, or "Not streaming". */
@Composable
private fun ComingOrNot(hub: DeviceHub, show: app.tvremote.core.search.Show) {
    val known = remember(show.id) { hub.knownAvailability(show.id) }
    val up by produceState<Pair<Boolean, DeviceHub.Availability.Coming?>>(
        if (known != null) true to (known as? DeviceHub.Availability.Coming) else false to null, show.id,
    ) {
        if (!value.first) value = true to (runCatching { hub.availability(show.id, show.imdbId) }.getOrNull() as? DeviceHub.Availability.Coming)
    }
    androidx.compose.animation.Crossfade(up, animationSpec = androidx.compose.animation.core.tween(220), label = "coming") { (answered, u) ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (!answered) SkeletonLines(MaterialTheme.typography.bodySmall, Modifier.width(90.dp))
            else if (u != null) {
                u.option?.let { ServiceBadge(it, 18) }
                if (u.theaters) Icon(AppIcons.Projector, null, tint = ProjectorLight, modifier = Modifier.size(16.dp))
                Text((u.option?.let { "${it.serviceName} · " } ?: if (u.theaters) "In theaters " else if (u.paidOnly) "Rent or buy · " else "Coming ") + dateBadge(u.date).lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } },
                    style = MaterialTheme.typography.bodySmall, color = if (u.theaters) ProjectorLight else Palette.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else Text(if (TvMazeIds.of(show.id) != null) "Coming soon" else "Not streaming", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
    }
}

/** [ResultRow]'s skeleton. */
@Composable
private fun ResultRowSkeleton() {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(46.dp).aspectRatio(2f / 3f).skeleton(Corners.Small))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            SkeletonLines(MaterialTheme.typography.titleSmall, width = 0.7f)
            SkeletonLines(MaterialTheme.typography.bodySmall, width = 0.35f)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { repeat(2) { Box(Modifier.size(18.dp).skeleton(Corners.Tag)) } }
        }
        Box(Modifier.size(34.dp).skeleton(CircleShape))
    }
}

/** A title from My List that matches the search: shown first, with ▶ for its next episode when there is one. */
@Composable
private fun MyListMatchRow(hub: DeviceHub, t: app.tvremote.devices.SavedTitle, onOpen: () -> Unit) {
    val next = remember(t.id) {
        if (!t.isSeries) null
        else hub.library.cached(t.id)?.let { d -> hub.library.status(t, d).let { it.nextUp ?: it.latest } }?.takeIf { it.aired && it.options.isNotEmpty() }
    }
    var choosing by remember(t.id) { mutableStateOf(false) }
    fun playNext(opt: WatchOption) { val ep = next ?: return; Guard.play(hub, "Play ${t.title}", t.poster) { hub.library.play(t.id, t.title, ep, opt) } }
    val light = rememberPosterLight(t.poster)
    Leaving(next.takeIf { choosing }) { ep ->
        androidx.compose.runtime.CompositionLocalProvider(LocalPlayLight provides light) { PlayChoiceDialog(ep, onDismiss = { choosing = false }) { choosing = false; playNext(it) } }
    }
    Row(
        Modifier.fillMaxWidth().tactile(Corners.Card) { onOpen() }.padding(vertical = 6.dp).testTag("mylist-match"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(46.dp).aspectRatio(2f / 3f).clip(Corners.Small).background(Palette.SurfaceHigh)) {
            PosterArt(t.poster, t.title, Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            WordText(t.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Palette.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(t.year?.toString(), if (t.isSeries) "Show" else "Movie", next?.let { "${it.code} next" }).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        if (next != null) PlayLamp(light, 34.dp, "Play ${next.code}", Modifier.playDim()) {
            if (playChoices(next).size == 2) choosing = true else playNext(next.options.first())
        }
        else Icon(AppIcons.ChevronRight, null, tint = Palette.TextDim)
    }
}

/** Long press on a Discover poster: My List and Play (when it's out on your app), without opening the page. */
@Composable
private fun QuickActions(hub: DeviceHub, hit: SearchHit, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val show = hit.show
    // As it was when the sheet opened, so the row you tap doesn't change its words as the sheet leaves.
    val entry = remember(show.id) { hub.library.find(show) }
    val best = hit.included.firstOrNull()?.takeIf { hit.releaseDate == null }
    AppSheet(show.title, onDismiss = onDismiss) {
        if (entry != null) SheetRow("Remove from My List", icon = AppIcons.Check) { hub.library.removeWithUndo(entry.id); onDismiss() }
        else SheetRow("Add to My List", if (hit.releaseDate != null) "You'll see it in Coming up" else null, icon = AppIcons.Add) { hub.library.add(show); onDismiss() }
        // Listed for one episode: its page plays that one; playing the show would go on from wherever you were.
        if (best != null && hit.episode == null) SheetRow("Play on ${best.serviceName}", icon = AppIcons.PlayArrow) {
            onDismiss(); Guard.play(hub, "Play ${show.title}", show.poster) { hub.watch(best, show.title, series = show.isSeries) }
        }
        SheetRow(if (show.isSeries) "Episodes and details" else "Details", icon = AppIcons.Info) { onOpen() }
    }
}
