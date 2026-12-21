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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.search.Credit
import app.tvremote.core.search.Filmography
import app.tvremote.core.search.Person
import app.tvremote.devices.DeviceHub
import coil.compose.AsyncImage

/** A page that sits over the tabs: a title, or an actor's filmography. Back pops one. */
sealed interface Page {
    val key: String
    data class Title(val ref: TitleRef) : Page { override val key get() = "title:${ref.id}" }
    data class Actor(val person: Person) : Page { override val key get() = "person:${person.id}" }
}

/** A round headshot, or their initials on a dark disc when TMDB has no photo. */
@Composable
fun Headshot(person: Person, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
        // The photo fades in over the shimmer; initials only when there's no photo (or it fails).
        FadeImage(person.photo, person.name, Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val initials = person.name.split(' ').filter { it.isNotBlank() }.let { w -> (w.firstOrNull()?.take(1).orEmpty() + (if (w.size > 1) w.last().take(1) else "")) }.uppercase()
                Text(initials, color = Palette.TextDim, fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.32f).sp)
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

/** Title pages: the main cast, swiped sideways; tap a face for that actor's page. */
@Composable
fun CastRow(cast: List<Person>, onPerson: (Person) -> Unit) {
    Column(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(Corners.Large).background(Palette.Surface).padding(vertical = 14.dp),
    ) {
        Text("CAST", style = SectionLabel, modifier = Modifier.padding(horizontal = 16.dp))
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            // Names and parts wrap in full ("President Josiah Bartlet", never "Josiah…"); with
            // large text the cards widen so a word isn't broken across lines.
            val wide = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
            cast.forEach { p ->
                val spot = remember(p.id) { RowSpot() }
                Column(
                    Modifier.width(82.dp * wide).tactile(Corners.Small) { FaceFlight.tapped(p, spot.rect); onPerson(p) }.padding(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Headshot(p, 64.dp, Modifier.growsFrom(spot))
                    Spacer(Modifier.height(6.dp))
                    WordText(p.name, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                    if (p.character.isNotBlank()) WordText(
                        p.character, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** [CastRow]'s skeleton: the same card, five headshots and two lines each for name and part. */
@Composable
fun CastRowSkeleton() {
    Column(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(Corners.Large).background(Palette.Surface).padding(vertical = 14.dp),
    ) {
        SkeletonLines(SectionLabel, Modifier.padding(horizontal = 16.dp).width(44.dp))
        Spacer(Modifier.height(10.dp))
        Row(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val wide = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
            repeat(5) {
                Column(Modifier.width(82.dp * wide).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(64.dp).skeleton(CircleShape))
                    Spacer(Modifier.height(6.dp))
                    // The card is as tall as its longest entry: names take two lines at this width
                    // ("Millie Bobby / Brown"), the longest parts three ("Eleven / Jane / Hopper").
                    SkeletonLines(MaterialTheme.typography.labelMedium, lines = 2, width = 0.9f, lastWidth = 0.6f)
                    SkeletonLines(MaterialTheme.typography.bodySmall, lines = 3, width = 0.8f, lastWidth = 0.5f)
                }
            }
        }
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
        // The same poster as Discover: the In My List check on its corner, and a blurred foot under
        // it with the $ for rent or buy and the logos of your apps that have it.
        val avail by androidx.compose.runtime.produceState(hub.knownAvailability(show.id), show.id) {
            if (value == null) value = runCatching { hub.availability(show.id, show.imdbId) }.getOrNull()
        }
        val apps = when (val a = avail) {
            is app.tvremote.devices.DeviceHub.Availability.Streaming -> a.options.filter { it.included }
            is app.tvremote.devices.DeviceHub.Availability.Coming -> listOfNotNull(a.option)
            else -> emptyList()
        }
        Column(Modifier.fillMaxWidth().clip(Corners.Control).background(Palette.SurfaceHigh)) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) { PosterArt(show.poster, show.title, Modifier.fillMaxSize()); if (inList) InListCorner() }
            PosterFoot(
                show.poster, options = apps,
                paid = { PaidStampFor(hub, show.id, show.imdbId, known = avail?.let(app.tvremote.devices.DeviceHub::isPaid) ?: false, inFoot = true) },
            )
        }
        Spacer(Modifier.height(5.dp))
        // Title, part and year each wrap in full; the row's tiles stay top-aligned.
        WordText(show.title, style = MaterialTheme.typography.labelMedium)
        if (c.character.isNotBlank()) WordText(
            "as ${c.character}", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
        // A series' end year comes a moment later: it cross-fades in ("2017–" to "2017–2022").
        androidx.compose.animation.Crossfade(
            (if (show.isSeries) runYears ?: show.year?.let { "$it–" } else show.year?.toString()) ?: "Coming",
            animationSpec = androidx.compose.animation.core.tween(220), label = "years",
        ) { years -> WordText(years, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim) }
    }
}

/** [CreditTile]'s skeleton: poster, title, part and years. */
@Composable
private fun CreditTileSkeleton(modifier: Modifier) {
    Column(modifier) {
        Column(Modifier.fillMaxWidth().clip(Corners.Control)) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).skeleton(androidx.compose.ui.graphics.RectangleShape))
            Box(Modifier.fillMaxWidth().height(maxOf(PosterFootHeight, lineHeightOf(TagText.copy(fontSize = 10.5.sp)) + 10.dp)).background(Palette.SurfaceHigh))
        }
        Spacer(Modifier.height(5.dp))
        SkeletonLines(MaterialTheme.typography.labelMedium, width = 0.9f)
        SkeletonLines(MaterialTheme.typography.bodySmall, width = 0.65f)
        SkeletonLines(MaterialTheme.typography.bodySmall, width = 0.35f)
    }
}
