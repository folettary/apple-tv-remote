package app.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.EpisodeItem
import app.tvremote.devices.SavedTitle
import app.tvremote.devices.SeriesStatus
import coil.compose.AsyncImage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** My Shows: what's new, what's next, and everything saved. */
@Composable
fun LibraryScreen(hub: DeviceHub, onOpen: (TitleRef) -> Unit) {
    val items by hub.library.items.collectAsState()
    val episodes = remember { mutableStateMapOf<String, List<EpisodeItem>>() }

    LaunchedEffect(items.map { it.id }) {
        coroutineScope {
            items.filter { it.isSeries && it.id !in episodes }.map { t ->
                async { runCatching { hub.library.episodes(t.id, t.imdbId) }.getOrNull()?.let { episodes[t.id] = it.second } }
            }.awaitAll()
        }
    }

    val series = items.filter { it.isSeries }
    val statuses = series.associate { it.id to episodes[it.id]?.let { eps -> hub.library.status(it, eps) } }
    val upNext = series.filter { statuses[it.id]?.nextUp != null }
        .sortedByDescending { statuses[it.id]?.nextUp?.airDate }
    val rest = items.filter { it !in upNext }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Text("My Shows", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 8.dp)) }
        if (items.isEmpty()) item {
            Text(
                "Nothing saved yet. Search for a show or movie in Watch and tap the bookmark to keep it here. New episodes will show up at the top.",
                color = Palette.TextDim,
            )
        }
        if (upNext.isNotEmpty()) {
            item { Text("UP NEXT", style = SectionLabel) }
            items(upNext, key = { "next-" + it.id }) { t -> statuses[t.id]?.let { st -> UpNextCard(hub, t, st) { onOpen(t.toRef()) } } }
        }
        if (rest.isNotEmpty()) {
            item { Text(if (upNext.isEmpty()) "SAVED" else "ALL CAUGHT UP & MOVIES", style = SectionLabel) }
            items(rest, key = { it.id }) { t -> SavedRow(t, statuses[t.id]) { onOpen(t.toRef()) } }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

fun SavedTitle.toRef() = TitleRef(id, title, imdbId, poster, isSeries, year)

@Composable
private fun UpNextCard(hub: DeviceHub, t: SavedTitle, st: SeriesStatus, onOpen: () -> Unit) {
    val ep = st.nextUp ?: return
    val best = ep.options.firstOrNull()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Palette.Surface).clickable(onClick = onOpen).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Poster(t.poster, 60)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(8.dp))
                    if (st.unwatched.size > 1) Badge("${st.unwatched.size} NEW") else if (ep.isNew) Badge("NEW")
                }
                Text("${ep.code} · ${ep.title}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(ep.airDate?.let { "Released ${friendlyDate(it)}" }, best?.serviceName).joinToString(" · "),
                    color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
                )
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

@Composable
private fun SavedRow(t: SavedTitle, st: SeriesStatus?, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Palette.Surface).clickable(onClick = onOpen).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Poster(t.poster, 44)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    !t.isSeries -> listOfNotNull("Movie", t.year?.toString()).joinToString(" · ")
                    st == null -> "Checking for new episodes…"
                    st.upcoming?.airDate != null -> "Caught up · next episode ${friendlyDate(st.upcoming.airDate)}"
                    else -> "Caught up" + (st.latest?.airDate?.let { " · latest ${friendlyDate(it)}" } ?: "")
                },
                color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
            )
        }
        Box(Modifier.size(36.dp).clip(CircleShape).background(Palette.SurfaceHigh), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PlayArrow, null, tint = Palette.TextDim, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun Poster(url: String?, widthDp: Int) {
    AsyncImage(
        model = url, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = Modifier.width(widthDp.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(Palette.SurfaceHigh),
    )
}
