package app.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tvremote.core.search.SearchHit
import app.tvremote.core.search.Services
import app.tvremote.core.search.StreamingService
import app.tvremote.devices.DeviceHub
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

/** Search across your streaming services, or jump straight into one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WatchScreen(hub: DeviceHub) {
    var query by remember { mutableStateOf("") }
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

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                placeholder = { Text("Search a show or movie") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = ""; results = null; error = null }) {
                        Icon(Icons.Filled.Clear, "Clear")
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { runSearch() }),
            )
        }

        if (loading) item {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        error?.let { msg -> item { Text(msg, color = MaterialTheme.colorScheme.error) } }

        val hits = results
        if (hits != null) {
            if (hits.isEmpty() && !loading) item { Text("Nothing found.") }
            items(hits, key = { it.show.id }) { hit -> SearchResult(hub, hit) }
        } else {
            item { Text("Open an app", style = MaterialTheme.typography.titleMedium) }
            item {
                val mine = Services.all.filter { it.apiId in hub.prefs.myServices }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    mine.forEach { svc -> ServiceTile(svc) { hub.launchService(svc) } }
                }
            }
            item {
                TextButton(onClick = {
                    showAllApps = !showAllApps
                    if (showAllApps) scope.launch {
                        allApps = runCatching { hub.installedApps(refresh = true) }
                            .onFailure { error = it.message }.getOrDefault(emptyMap())
                    }
                }) { Text(if (showAllApps) "Hide other Apple TV apps" else "Show all Apple TV apps") }
            }
            if (showAllApps) {
                items(allApps.entries.sortedBy { it.value.lowercase() }, key = { it.key }) { (bundle, name) ->
                    Text(
                        name,
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { hub.launchBundle(bundle) }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                    )
                    HorizontalDivider()
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun ServiceTile(service: StreamingService, onClick: () -> Unit) {
    val color = runCatching { Color(android.graphics.Color.parseColor(service.colorHex)) }.getOrDefault(Color.DarkGray)
    Box(
        Modifier
            .size(width = 104.dp, height = 64.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (color == Color.Black) Color(0xFF2A2F3A) else color)
            .clickable(onClick = onClick)
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(service.displayName, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 2)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchResult(hub: DeviceHub, hit: SearchHit) {
    val show = hit.show
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface).padding(10.dp),
    ) {
        AsyncImage(
            model = show.poster,
            contentDescription = null,
            modifier = Modifier.size(width = 72.dp, height = 108.dp).clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(show.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(show.year?.toString(), if (show.showType == "series") "Series" else "Movie").joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            if (hit.options.isEmpty()) {
                Text("Not on your services", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    hit.options.forEach { opt ->
                        AssistChip(
                            onClick = { hub.watch(opt) },
                            label = { Text("Play on ${opt.service.displayName}") },
                            colors = AssistChipDefaults.assistChipColors(labelColor = MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
        }
    }
}
