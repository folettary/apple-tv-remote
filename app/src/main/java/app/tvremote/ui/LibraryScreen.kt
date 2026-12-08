package app.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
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
import app.tvremote.devices.Phase
import app.tvremote.devices.Release
import app.tvremote.devices.Schedule
import app.tvremote.devices.SavedTitle
import app.tvremote.devices.SeriesData
import app.tvremote.devices.SeriesStatus
import coil.compose.AsyncImage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * My Shows, sorted by what's soonest: new episodes ready now, then what's coming up by date,
 * then shows that aren't out yet, then everything you're caught up on, then movies.
 */
@Composable
fun LibraryScreen(hub: DeviceHub, onOpen: (TitleRef) -> Unit) {
    val items by hub.library.items.collectAsState()
    val data = remember { mutableStateMapOf<String, SeriesData>() }
    val failed = remember { mutableStateMapOf<String, Boolean>() }
    var refreshTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(items.map { it.id }, refreshTick) {
        val refresh = refreshTick > 0
        coroutineScope {
            items.filter { it.isSeries && (refresh || it.id !in data) }.map { t ->
                async {
                    runCatching { hub.library.episodes(t.id, t.imdbId, t.title, refresh = refresh) }
                        .onSuccess { data[t.id] = it; failed.remove(t.id) }
                        .onFailure { failed[t.id] = true }
                }
            }.awaitAll()
        }
    }

    // Everything below is plain values computed once per composition.
    val series = items.filter { it.isSeries }
    val statuses: Map<String, SeriesStatus> = series.mapNotNull { t -> data[t.id]?.let { t.id to hub.library.status(t, it) } }.toMap()
    fun st(t: SavedTitle) = statuses[t.id]
    val ready = series.filter { st(it)?.phase == Phase.READY }
        .sortedByDescending { st(it)?.unwatched?.lastOrNull()?.airDate ?: LocalDate.MIN }
    // Shows mid-season get new episodes every week; full-season drops would sink under them,
    // so drops (and anything with a finished season to catch up on) get their own section.
    // Weekly shows trickle in; everything else that's waiting (a season dropped all at once,
    // a new batch of a show released in parts, a finished season) is a binge, kept apart.
    val airing = ready.filter { st(it)?.release == Release.WEEKLY }
    val binge = ready.filter { it !in airing }
    // New shows with a premiere date sit in Coming up with everything else, by date.
    val upcoming = series.filter { st(it)?.phase == Phase.UPCOMING || (st(it)?.phase == Phase.NOT_RELEASED && st(it)?.nextDate != null) }
        .sortedBy { st(it)?.nextDate }
    // Only shows with no date at all are left here.
    val notOut = series.filter { st(it)?.phase == Phase.NOT_RELEASED && st(it)?.nextDate == null }
        .sortedBy { it.title.lowercase() }
    val caughtUp = series.filter { it !in ready && it !in upcoming && it !in notOut }
        .sortedWith(compareBy({ st(it)?.phase == Phase.ENDED }, { it.title.lowercase() }))
    val movies = items.filter { !it.isSeries }.sortedBy { it.title.lowercase() }

    val newCount = ready.sumOf { st(it)?.unwatched?.size ?: 0 }
    val thisWeek = (upcoming + notOut).count { t -> st(t)?.nextDate?.let { ChronoUnit.DAYS.between(LocalDate.now(), it) in 0..7 } == true }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("My Shows", style = MaterialTheme.typography.headlineMedium)
                    if (items.isNotEmpty()) Text(
                        listOfNotNull(
                            if (newCount > 0) "$newCount new episode${if (newCount == 1) "" else "s"}" else "You're all caught up",
                            if (thisWeek > 0) "$thisWeek coming this week" else null,
                        ).joinToString(" · "),
                        color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (series.isNotEmpty()) IconButton(onClick = { refreshTick++ }) {
                    Icon(Icons.Rounded.Refresh, "Check for new episodes", tint = Palette.TextDim)
                }
            }
        }
        if (items.isEmpty()) item {
            Column(
                Modifier.fillMaxWidth().padding(top = 24.dp).clip(RoundedCornerShape(22.dp)).background(Palette.Surface).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Nothing saved yet", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Search in Watch and tap the bookmark on a show or movie. New episodes and air dates will show up here.",
                    color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        if (binge.isNotEmpty()) {
            // A row of its own at the top, so drops never get pushed down by weekly shows.
            item { Header("BINGE READY", binge.size) }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(binge, key = { "binge-" + it.id }) { t -> st(t)?.let { BingeCard(hub, t, it) { onOpen(t.toRef()) } } }
                }
            }
        }
        if (airing.isNotEmpty()) {
            item { Header("NEW EPISODES", airing.size) }
            items(airing, key = { "air-" + it.id }) { t -> st(t)?.let { ReadyCard(hub, t, it) { onOpen(t.toRef()) } } }
        }
        if (upcoming.isNotEmpty()) {
            item { Header("COMING UP", upcoming.size) }
            item { Group(upcoming) { t -> st(t)?.let { DatedRow(t, it) { onOpen(t.toRef()) } } } }
        }
        if (notOut.isNotEmpty()) {
            item { Header("NO DATE YET", notOut.size) }
            item { Group(notOut) { t -> st(t)?.let { DatedRow(t, it) { onOpen(t.toRef()) } } } }
        }
        if (caughtUp.isNotEmpty()) {
            item { Header("CAUGHT UP", caughtUp.size) }
            item {
                Group(caughtUp) { t ->
                    val s = st(t)
                    CompactRow(
                        t,
                        when {
                            s == null && failed[t.id] == true -> "Couldn't check episodes"
                            s == null -> "Checking for new episodes…"
                            s.phase == Phase.ENDED -> "Ended · watched ${s.watchedCount} of ${s.airedCount}"
                            else -> "All caught up" + (s.latest?.airDate?.let { " · last ${friendlyDate(it)}" } ?: "")
                        },
                        s?.release,
                    ) { onOpen(t.toRef()) }
                }
            }
        }
        if (movies.isNotEmpty()) {
            item { Header("MOVIES", movies.size) }
            item { Group(movies) { t -> CompactRow(t, listOfNotNull("Movie", t.year?.toString()).joinToString(" · ")) { onOpen(t.toRef()) } } }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

fun SavedTitle.toRef() = TitleRef(id, title, imdbId, poster, isSeries, year)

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
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = SectionLabel)
        Spacer(Modifier.width(8.dp))
        Text("$count", style = SectionLabel.copy(color = Palette.TextDim.copy(alpha = 0.6f)))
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
            Poster(t.poster, 64)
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
            if (best != null) Box(Modifier.weight(1f)) { PlayPill(best) { hub.library.play(t.id, t.title, ep, best) } }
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
        Poster(t.poster, 44)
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
                date?.let { shortDate(it) } ?: (t.year?.takeIf { it > LocalDate.now().year }?.let { "$it" } ?: ""),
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
        Poster(t.poster, 44)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
        if (release != null && release != Release.ENDED) { Spacer(Modifier.width(8.dp)); ReleaseTag(release) }
    }
}

@Composable
private fun Poster(url: String?, widthDp: Int) {
    AsyncImage(
        model = url, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = Modifier.width(widthDp.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(Palette.SurfaceHigh),
    )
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
            AsyncImage(
                model = t.poster, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Palette.SurfaceHigh),
            )
            Box(Modifier.align(Alignment.TopStart).padding(8.dp)) { Badge("${st.unwatched.size} LEFT") }
            if (best != null) Box(
                Modifier.align(Alignment.BottomEnd).padding(8.dp).size(40.dp).clip(RoundedCornerShape(50))
                    .background(Palette.Text).clickable { hub.library.play(t.id, t.title, ep, best) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.PlayArrow, "Play ${ep.code}", tint = Palette.Background) }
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
