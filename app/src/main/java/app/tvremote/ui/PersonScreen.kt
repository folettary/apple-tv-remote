package app.tvremote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.search.Credit
import app.tvremote.core.search.Filmography
import app.tvremote.core.search.Person
import app.tvremote.devices.DeviceHub

/** A page that sits over the tabs: a title, or an actor's filmography. Back pops one. */
sealed interface Page {
    val key: String
    data class Title(val ref: TitleRef) : Page { override val key get() = "title:${ref.id}" }
    data class Actor(val person: Person) : Page { override val key get() = "person:${person.id}" }
}

private fun initials(name: String) = name.split(' ').filter { it.isNotBlank() }.let { w -> (w.firstOrNull()?.take(1).orEmpty() + (if (w.size > 1) w.last().take(1) else "")) }.uppercase()

/** A round headshot, or their initials on a dark disc when TMDB has no photo. */
@Composable
fun Headshot(person: Person, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
        // The photo fades in over the shimmer; initials only when there's no photo (or it fails).
        FadeImage(person.photo, person.name, Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(initials(person.name), color = Palette.TextDim, fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.32f).sp)
            }
        }
    }
}

/** Discover search: matching actors, above the shows and movies. */
@Composable
fun PersonResult(person: Person, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tactile(Corners.Large) { onClick() }.background(Palette.Surface).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Headshot(person, 56.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            WordText(person.name, style = MaterialTheme.typography.titleMedium)
            Text(
                if (person.knownFor.isEmpty()) "Actor" else "Actor · " + person.knownFor.joinToString(", "),
                style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.mayShorten(),
            )
        }
        Icon(AppIcons.ChevronRight, null, tint = Palette.TextDim)
    }
}

/** A cast card at normal text size. */
private val CastWidth = 78.dp
private val CastHeight = 104.dp

/** Cast cards grow with the text on them. */
@Composable
private fun castScale() = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 2f)

/** Title pages: the main cast as little posters, swiped sideways; tap one for that actor's page. */
@Composable
fun CastRow(cast: List<Person>, onPerson: (Person) -> Unit) {
    val scale = castScale()
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        cast.forEach { p ->
            val spot = remember(p.id) { RowSpot() }
            Box(
                Modifier.size(CastWidth * scale, CastHeight * scale).growsFrom(spot)
                    .tactile(Corners.Control) { FaceFlight.tapped(p, spot.rect); onPerson(p) }.background(Palette.SurfaceHigh),
            ) {
                FadeImage(p.photo, null, Modifier.fillMaxSize(), alignment = androidx.compose.ui.BiasAlignment(0f, -0.6f)) {
                    Box(Modifier.fillMaxSize().padding(top = 14.dp * scale), contentAlignment = Alignment.TopCenter) {
                        Text(initials(p.name), color = Palette.TextDim, fontWeight = FontWeight.SemiBold, fontSize = 24.sp)
                    }
                }
                Column(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth()
                        .background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to Palette.Background.copy(alpha = 0f), 0.5f to Palette.Background.copy(alpha = 0.78f), 1f to Palette.Background.copy(alpha = 0.92f)))
                        .padding(start = 7.dp, end = 5.dp, top = 18.dp, bottom = 6.dp),
                ) {
                    WordText(p.name, style = CastName, color = Palette.Text)
                    // A long part is set a little smaller, and only then cut.
                    if (p.character.isNotBlank()) FitText(p.character, Modifier.mayShorten(), style = CastPart, color = Palette.Text.copy(alpha = 0.78f))
                }
            }
        }
    }
}

private val CastName = androidx.compose.ui.text.TextStyle(fontFamily = Inter, fontSize = 12.sp, lineHeight = 13.5.sp, fontWeight = FontWeight.SemiBold)
private val CastPart = androidx.compose.ui.text.TextStyle(fontFamily = Inter, fontSize = 11.sp, lineHeight = 14.sp)

/** [CastRow]'s skeleton: the same little posters. */
@Composable
fun CastRowSkeleton() {
    val scale = castScale()
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(), enabled = false).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(5) { Box(Modifier.size(CastWidth * scale, CastHeight * scale).skeleton(Corners.Control)) }
    }
}

/** An actor's page: their shows and movies, newest first, each opening its title page. */
@Composable
fun PersonPage(hub: DeviceHub, person: Person, onOpen: (TitleRef) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var film by remember(person.id) { mutableStateOf<Filmography?>(hub.knownFilmography(person.id)) }
    var error by remember(person.id) { mutableStateOf(false) }
    var tries by remember(person.id) { mutableIntStateOf(0) }
    var kind by rememberSaveable(person.id) { mutableStateOf("all") }
    LaunchedEffect(person.id, tries) {
        if (film != null) return@LaunchedEffect
        val f = hub.filmography(person.id)
        if (f != null) { film = f; error = false } else error = true
    }
    val saved by hub.library.items.collectAsState()
    val f = film
    val credits = f?.credits.orEmpty().filter { kind == "all" || it.item.mediaType == kind }
    // Loading: tile-shaped skeletons until the list and its first posters are in (at most
    // about 0.6s), then one reveal, row by row. Opened before: shown at once.
    val context = androidx.compose.ui.platform.LocalContext.current
    var postersDone by remember(person.id) { mutableStateOf(false) }
    LaunchedEffect(person.id, f != null) {
        if (f == null || postersDone) return@LaunchedEffect
        Prefetch.warm(context, f.credits.take(9).map { it.item.toShow().poster })
        postersDone = true
    }
    val reveal = rememberReveal(person.id, ready = (f != null && postersDone) || error, instant = f != null, stage = f != null)
    // Another chip: posters in both lists glide to their new places and the new ones grow in.
    val shuffle = remember(person.id) { Shuffle() }
    shuffle.listChanged(if (f == null) null else credits.map { it.item.toShow().id })
    LazyColumn(Modifier.fillMaxSize().background(Palette.Background).testTag(if (reveal.open) "reveal:open" else "reveal:hold"), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = LocalUnderBar.current), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 20.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(onClick = onClose)
                Spacer(Modifier.weight(1f))
                PlayTargetButton(hub)
            }
        }
        item {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                // The photo it opened with stays (no swap to a second copy of the same face).
                Headshot(person.takeIf { it.photo != null } ?: f?.person ?: person, 88.dp, Modifier.onGloballyPositioned { FaceFlight.target.value = it.boundsInWindow() })
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    WordText(person.name, style = MaterialTheme.typography.headlineMedium)
                    // The count joins "Actor" with the reveal, in a soft cross-fade.
                    val line = if (f == null || !reveal.open) "Actor" else "Actor · ${f.credits.size} ${if (f.credits.size == 1) "title" else "titles"}"
                    androidx.compose.animation.Crossfade(line, animationSpec = androidx.compose.animation.core.tween(220), label = "count") { t ->
                        Text(t, color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        item {
            // The same chips, in the same order, as Discover's All · Shows · Movies.
            GlideRow(Modifier.padding(horizontal = 20.dp)) {
                listOf("all" to "All", "tv" to "Shows", "movie" to "Movies").forEach { (k, label) -> AppChip(label, kind == k) { kind = k } }
            }
        }
        when {
            f == null && error && reveal.open -> item(key = "error") {
                Revealed(reveal, order = 2) {
                    ErrorCard("Couldn't load their shows and movies", "TMDB didn't answer.", Modifier.padding(horizontal = 20.dp)) { error = false; tries++ }
                }
            }
            f == null || !reveal.open -> items(3, key = { "skeleton-$it" }) { i ->
                Row(Modifier.padding(horizontal = 20.dp).then(if (i == 0) Modifier.testTag("section:credits") else Modifier), horizontalArrangement = Arrangement.spacedBy(PosterGap)) {
                    repeat(3) { CreditTileSkeleton(Modifier.weight(1f)) }
                }
            }
            credits.isEmpty() -> item {
                EmptyState(
                    if (kind == "tv") "No shows listed" else if (kind == "movie") "No movies listed" else "Nothing listed yet",
                    modifier = Modifier.padding(horizontal = 20.dp), icon = AppIcons.Movie,
                )
            }
            else -> {
                val rows = credits.chunked(3)
                items(rows.size, key = { "credits-$it" }) { i ->
                  Revealed(reveal, order = 2 + i, modifier = if (i == 0) Modifier.testTag("section:credits") else Modifier) {
                    // Same gap between posters as Discover.
                    Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(PosterGap)) {
                        rows[i].forEachIndexed { col, c -> androidx.compose.runtime.key(c.item.toShow().id) {
                            val show = remember(c) { c.item.toShow() }
                            val inList = remember(saved, show.id) { hub.library.find(show) != null }
                            // A series' end year isn't in the credits list: its details say when it ended.
                            val years by androidx.compose.runtime.produceState(hub.knownRunYears(show.id), show.id) {
                                if (value == null && show.isSeries) value = runCatching { hub.runYears(show.id) }.getOrNull()
                            }
                            CreditTile(hub, c, show, years, inList, Modifier.weight(1f).then(shuffle.tile(show.id, i * 3 + col))) { onOpen(show.toRef(emptyList())) }
                        } }
                        repeat(3 - rows[i].size) { Spacer(Modifier.weight(1f)) }
                    }
                  }
                }
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}

@Composable
private fun CreditTile(hub: app.tvremote.devices.DeviceHub, c: Credit, show: app.tvremote.core.search.Show, runYears: String?, inList: Boolean, modifier: Modifier, onClick: () -> Unit) {
    WarmWhenShown(show.id, show.isSeries)
    // Only the poster's corners are rounded: a rounded clip on the whole tile cut off the first
    // letter of the caption's last line.
    Column(modifier.tactile(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp), onClick = onClick)) {
        val avail by androidx.compose.runtime.produceState(hub.knownAvailability(show.id), show.id) {
            if (value == null) value = runCatching { hub.availability(show.id, show.imdbId) }.getOrNull()
        }
        val apps = when (val a = avail) {
            is app.tvremote.devices.DeviceHub.Availability.Streaming -> a.options.filter { it.included }
            is app.tvremote.devices.DeviceHub.Availability.Coming -> listOfNotNull(a.option)
            else -> emptyList()
        }
        // The same line as under Discover's posters: the years, the In My List check, the $ and your apps that have it.
        // A series' end year comes a moment later: it cross-fades in ("2017–" to "2017–2022").
        val paid = avail?.let(app.tvremote.devices.DeviceHub::isPaid) ?: false
        PosterCard(show.poster, show.title) { androidx.compose.animation.Crossfade(
            (if (show.isSeries) runYears ?: show.year?.let { "$it–" } else show.year?.toString()) ?: "Coming",
            animationSpec = androidx.compose.animation.core.tween(220), label = "years",
        ) { years ->
            PosterLine(years, short = years.replace(EndYear, "–"), apps = apps, inList = inList, paidKnown = paid, paid = { PaidStampFor(hub, show.id, show.imdbId, known = paid, inFoot = true) })
        } }
        Spacer(Modifier.height(3.dp))
        // Title and part each wrap in full; the row's tiles stay top-aligned.
        WordText(show.title, style = MaterialTheme.typography.labelMedium)
        if (c.character.isNotBlank()) WordText(
            "as ${c.character}", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
    }
}

/** The century of a run's end year, dropped when there's little room: "2017–22". */
private val EndYear = Regex("–\\d\\d(?=\\d\\d)")

/** [CreditTile]'s skeleton: poster, years, title and part. */
@Composable
private fun CreditTileSkeleton(modifier: Modifier) {
    Column(modifier) {
        PosterCardSkeleton()
        Spacer(Modifier.height(3.dp))
        SkeletonLines(MaterialTheme.typography.labelMedium, width = 0.9f)
        SkeletonLines(MaterialTheme.typography.bodySmall, width = 0.65f)
    }
}
