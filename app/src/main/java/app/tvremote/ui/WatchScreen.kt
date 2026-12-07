package app.tvremote.ui

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tvremote.core.search.SearchHit
import app.tvremote.core.search.Season
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import app.tvremote.devices.DeviceHub
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

/** Search everything, see where it streams (your services first), tap to play on the TV. */
@Composable
fun WatchScreen(hub: DeviceHub) {
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SearchHit>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showAllApps by remember { mutableStateOf(false) }
    var allApps by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    fun runSearch() {
        if (query.isBlank()) return
        focus.clearFocus()
        loading = true
        error = null
        scope.launch {
            try {
                results = hub.search(query.trim())
            } catch (e: Exception) {
                error = e.message
            } finally {
                loading = false
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("Watch", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 8.dp))
        }
        item {
            SearchField(query, onChange = { query = it }, onSearch = { runSearch() }, onClear = { query = ""; results = null; error = null })
        }
        if (loading) item {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Palette.Text, strokeWidth = 2.dp)
            }
        }
        error?.let { msg -> item { Text(msg, color = Palette.Red) } }

        val hits = results
        if (hits != null) {
            if (hits.isEmpty() && !loading) item { Text("Nothing found.", color = Palette.TextDim) }
            items(hits, key = { it.show.id }) { hit -> ResultCard(hub, hit) }
        } else {
            item { Text("YOUR APPS", style = SectionLabel) }
            item { AppGrid(hub) }
            item {
                Text(
                    if (showAllApps) "Hide other Apple TV apps" else "All Apple TV apps",
                    color = Palette.Accent,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                        showAllApps = !showAllApps
                        if (showAllApps) scope.launch {
                            allApps = runCatching { hub.installedApps(refresh = true) }
                                .onFailure { error = it.message }.getOrDefault(emptyMap())
                        }
                    }.padding(vertical = 8.dp),
                )
            }
            if (showAllApps) {
                items(allApps.entries.sortedBy { it.value.lowercase() }, key = { it.key }) { (bundle, name) ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Surface)
                            .clickable { hub.launchBundle(bundle) }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(name, Modifier.weight(1f))
                        Icon(Icons.Rounded.PlayArrow, null, tint = Palette.TextDim)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, onSearch: () -> Unit, onClear: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(16.dp)).background(Palette.SurfaceHigh).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = Palette.TextDim)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text("Shows, movies…", color = Palette.TextDim, style = MaterialTheme.typography.bodyLarge)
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
        if (value.isNotEmpty()) IconButton(onClick = onClear) { Icon(Icons.Rounded.Clear, "Clear", tint = Palette.TextDim) }
    }
}

/** tvOS-style grid of the user's apps, with their real icons. */
@Composable
private fun AppGrid(hub: DeviceHub) {
    val mine = Services.all.filter { it.apiId in hub.prefs.myServices }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        mine.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { svc ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable { hub.launchService(svc) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AppIconImage(svc, RoundedCornerShape(22.dp), Modifier.fillMaxWidth().aspectRatio(1f))
                        Spacer(Modifier.height(6.dp))
                        Text(svc.displayName, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim, maxLines = 1)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// --------------------------------------------------------------------------- results

@Composable
private fun ResultCard(hub: DeviceHub, hit: SearchHit) {
    val show = hit.show
    var episodesOpen by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Palette.Surface).padding(14.dp)) {
        Row {
            AsyncImage(
                model = show.poster,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.width(84.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(Palette.SurfaceHigh),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(show.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(show.year?.toString(), if (show.isSeries) "Series" else "Movie").joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.TextDim,
                )
                if (show.overview.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(show.overview, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        OptionList(hub, hit.options, emptyText = "Not streaming anywhere right now")

        if (show.isSeries) {
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { episodesOpen = !episodesOpen }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Episodes", style = MaterialTheme.typography.labelLarge, color = Palette.Accent, modifier = Modifier.weight(1f))
                Icon(if (episodesOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Palette.Accent)
            }
            AnimatedVisibility(episodesOpen) { Episodes(hub, show.id) }
        }
    }
}

/** Included-with-your-services options as big buttons; paid ones as smaller chips with prices. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OptionList(hub: DeviceHub, options: List<WatchOption>, emptyText: String) {
    val included = options.filter { it.included }
    val other = options.filterNot { it.included }
    if (options.isEmpty()) {
        Text(emptyText, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        included.forEach { opt -> PrimaryOption(opt) { hub.watch(opt) } }
        if (other.isNotEmpty()) {
            if (included.isNotEmpty()) Text("MORE OPTIONS", style = SectionLabel, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                other.forEach { opt -> SecondaryOption(opt) { hub.watch(opt) } }
            }
        }
    }
}

@Composable
private fun PrimaryOption(opt: WatchOption, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Palette.Text).clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ServiceBadge(opt, 34)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Play on ${opt.serviceName}", color = Palette.Background, fontWeight = FontWeight.SemiBold)
            Text(opt.label, color = Palette.Background.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.Rounded.PlayArrow, null, tint = Palette.Background)
    }
}

@Composable
private fun SecondaryOption(opt: WatchOption, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).border(1.dp, Palette.Outline, RoundedCornerShape(50)).clickable(onClick = onClick)
            .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ServiceBadge(opt, 22)
        Spacer(Modifier.width(8.dp))
        Text("${opt.serviceName} · ${opt.label}", style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun ServiceBadge(opt: WatchOption, sizeDp: Int) {
    val svc = opt.service
    if (svc != null) {
        AppIconImage(svc, RoundedCornerShape((sizeDp / 4).dp), Modifier.size(sizeDp.dp), fallbackText = (sizeDp / 4).sp())
    } else {
        Box(Modifier.size(sizeDp.dp).clip(CircleShape).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
            Text(opt.serviceName.take(1), color = Palette.Text, fontWeight = FontWeight.Bold)
        }
    }
}

private fun Int.sp() = androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Sp)

// -------------------------------------------------------------------------- episodes

@Composable
private fun Episodes(hub: DeviceHub, showId: String) {
    var seasons by remember(showId) { mutableStateOf<List<Season>?>(null) }
    var error by remember(showId) { mutableStateOf<String?>(null) }
    var selected by remember(showId) { mutableIntStateOf(0) }

    LaunchedEffect(showId) {
        runCatching { hub.seriesDetails(showId) }
            .onSuccess { show ->
                seasons = show.seasons.orEmpty()
                // Start on the newest season that has something to watch.
                selected = show.seasons.orEmpty().indexOfLast { it.streamingOptions.isNotEmpty() }.coerceAtLeast(0)
            }
            .onFailure { error = it.message }
    }

    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val list = seasons
        when {
            error != null -> Text(error!!, color = Palette.Red, style = MaterialTheme.typography.bodySmall)
            list == null -> CircularProgressIndicator(color = Palette.Text, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            list.isEmpty() -> Text("No episode list available.", color = Palette.TextDim)
            else -> {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    list.forEachIndexed { i, s ->
                        val active = i == selected
                        Text(
                            s.title.ifBlank { "Season ${i + 1}" },
                            color = if (active) Palette.Background else Palette.Text,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clip(RoundedCornerShape(50))
                                .background(if (active) Palette.Text else Palette.SurfaceHigh)
                                .clickable { selected = i }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
                val season = list.getOrNull(selected)
                season?.episodes.orEmpty().forEachIndexed { i, ep ->
                    EpisodeRow(hub, i + 1, ep.title, hub.watchOptions(ep.streamingOptions))
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(hub: DeviceHub, number: Int, title: String, options: List<WatchOption>) {
    var expanded by remember { mutableStateOf(false) }
    val best = options.firstOrNull()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.SurfaceHigh).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$number", color = Palette.TextDim, style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(30.dp))
            Text(title.ifBlank { "Episode $number" }, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (best != null) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .background(if (best.included) Palette.Text else Palette.SurfaceHighest)
                        .clickable { hub.watch(best) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.PlayArrow, "Play on ${best.serviceName}", tint = if (best.included) Palette.Background else Palette.Text)
                }
                if (options.size > 1) {
                    IconButton(onClick = { expanded = !expanded }) {
                        Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "More options", tint = Palette.TextDim)
                    }
                }
            }
        }
        if (best != null && !expanded) {
            Text(
                "${best.serviceName} · ${best.label}",
                style = MaterialTheme.typography.bodySmall,
                color = if (best.included) Palette.Green else Palette.TextDim,
                modifier = Modifier.padding(start = 30.dp),
            )
        }
        if (best == null) {
            Text("Not available", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, modifier = Modifier.padding(start = 30.dp))
        }
        AnimatedVisibility(expanded) {
            Column(Modifier.padding(top = 8.dp)) { OptionList(hub, options, emptyText = "") }
        }
    }
}
