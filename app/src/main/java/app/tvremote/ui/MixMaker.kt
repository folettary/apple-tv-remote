package app.tvremote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.Shuffle
import app.tvremote.devices.Shuffle.Mix
import app.tvremote.devices.Shuffle.MixShow
import kotlinx.coroutines.delay

/** Making a mix, or changing one: a page over the whole app, from My List or from the touchpad. */
internal object MixMaker {
    /** [mix]: what to start from; null for a new, empty one. */
    data class Ask(val mix: Mix?)
    val ask = mutableStateOf<Ask?>(null)
    fun open(mix: Mix? = null) { ask.value = Ask(mix) }
    fun close() { ask.value = null }
}

/** A name for a mix you didn't name: what's in it, short enough to read on a tile. */
internal fun mixName(shows: List<MixShow>, theme: String? = null): String = if (theme == Shuffle.CHRISTMAS) "Christmas mix" else when (shows.size) {
    0 -> "New mix"
    1 -> shows[0].title
    2 -> "${shows[0].title} & ${shows[1].title}"
    else -> "${shows[0].title} & ${shows.size - 1} more"
}

@Composable
internal fun MixMakerLayer(hub: DeviceHub) {
    val ask = MixMaker.ask.value
    var last by remember { mutableStateOf(ask) }
    if (ask != null) last = ask
    AnimatedVisibility(
        ask != null,
        enter = fadeIn(tween(200)) + slideInVertically(tween(320, easing = Motion.Glide)) { it / 10 },
        exit = fadeOut(tween(160)) + slideOutVertically(tween(220)) { it / 14 },
    ) {
        last?.let { a -> key(a) { MixPage(hub, a.mix) } }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun MixPage(hub: DeviceHub, from: Mix?) {
    BackHandler { MixMaker.close() }
    val mixes by hub.shuffle.mixes.collectAsState()
    val run by hub.shuffle.run.collectAsState()
    val library by hub.library.items.collectAsState()
    val room by hub.activeTvId.collectAsState()
    val saved = from != null && mixes.any { it.id == from.id }
    // The shuffle that's on: your changes count from its next episode.
    val on = from != null && run?.mix?.id == from.id

    var picked by remember { mutableStateOf(from?.shows.orEmpty()) }
    var name by remember { mutableStateOf(if (saved) from!!.name else "") }
    var checkAfter by remember { mutableIntStateOf(from?.checkAfter ?: Shuffle.CHECK_AFTER) }
    var theme by remember { mutableStateOf(from?.theme) }
    var asked by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<MixShow>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    // How many episodes of each can come on in this room; -1 when it couldn't be looked up.
    val counts = remember(room, theme) { mutableStateMapOf<String, Int>() }

    LaunchedEffect(asked) {
        val q = asked.trim()
        if (q.length < 2) { found = null; searching = false; return@LaunchedEffect }
        searching = true
        delay(350)
        found = runCatching { hub.search(q) }.getOrDefault(emptyList()).filter { it.show.showType == "series" }
            .map { MixShow(it.show.id, it.show.imdbId, it.show.title, it.show.poster) }.distinctBy { it.id }
        searching = false
    }
    for (s in picked) key(s.id, room, theme) {
        LaunchedEffect(Unit) { if (s.id !in counts) counts[s.id] = runCatching { hub.shuffle.count(s, theme) }.getOrDefault(-1) }
    }
    // Yours, with the ones already picked first; or what you searched for.
    val shows = remember(library, found) {
        found ?: (from?.shows.orEmpty() + picked + library.filter { it.isSeries }.sortedByDescending { it.lastWatchedAt ?: it.addedAt }.map { MixShow(it.id, it.imdbId, it.title, it.poster) }).distinctBy { it.id }
    }
    fun result() = Mix(
        id = from?.id?.takeIf { saved } ?: "mix:${System.currentTimeMillis()}",
        name = name.trim().ifBlank { mixName(picked, theme) }, shows = picked, checkAfter = checkAfter, theme = theme, from = from?.from,
    )
    fun flip(s: MixShow) {
        Haptics.tick()
        picked = if (picked.any { it.id == s.id }) picked.filterNot { it.id == s.id } else picked + s
    }

    Column(
        Modifier.fillMaxSize().background(Palette.Background).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .statusBarsPadding().imePadding().testTag("mix-page"),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (saved) "Change the mix" else if (on) "Make it a mix" else "New mix", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            AppIconButton(AppIcons.Close, "Close") { MixMaker.close() }
        }
        LazyVerticalGrid(
            GridCells.Fixed(3), Modifier.weight(1f).testTag("mix-choices"), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { Fan(picked) }
            item(span = { GridItemSpan(maxLineSpan) }) { AppTextField(name, { name = it }, label = "Name", placeholder = mixName(picked, theme)) }
            item(span = { GridItemSpan(maxLineSpan) }) { AppTextField(asked, { asked = it }, Modifier.testTag("mix-search"), label = "Add any show", placeholder = "Family Guy, South Park…") }
            if (searching && found == null || found?.isEmpty() == true || shows.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    when { searching -> "Searching…"; found?.isEmpty() == true -> "No shows found for \"${asked.trim()}\"."; else -> "Search for the shows you want in it." },
                    color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium,
                )
            }
            items(shows, key = { it.id }) { s -> ShowTile(s, picked.any { it.id == s.id }, counts[s.id], theme) { flip(s) } }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Which episodes", style = MaterialTheme.typography.titleSmall)
                    FlowRow(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(null to "All of them", Shuffle.CHRISTMAS to "Christmas ones").forEach { (t, l) -> AppChip(l, theme == t) { theme = t } }
                    }
                    Text("Ask if I'm still watching after", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2 to "2 episodes", 4 to "4 episodes", 0 to "Never").forEach { (n, l) -> AppChip(l, checkAfter == n) { checkAfter = n } }
                    }
                    Text(if (checkAfter == 0) "It keeps going until you stop it." else "If nobody answers, the TV turns off 10 minutes later.", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
                    if (saved) AppButton("Delete this mix", Modifier.padding(top = 8.dp), style = ButtonStyle.Danger, small = true, icon = AppIcons.Delete) { deleting = true }
                }
            }
        }
        val total = picked.sumOf { (counts[it.id] ?: 0).coerceAtLeast(0) }
        val counting = picked.any { it.id !in counts }
        val shownTotal by androidx.compose.animation.core.animateIntAsState(total, tween(if (rememberMotionOn()) 450 else 0), label = "episodes")
        val many = if (total > 0) " ${"%,d".format(shownTotal)} ${if (total == 1) "episode" else "episodes"}" else ""
        Row(Modifier.fillMaxWidth().background(Palette.Surface).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!on) AppButton("Save", Modifier.testTag("mix-save"), style = ButtonStyle.Secondary, enabled = picked.isNotEmpty()) { hub.shuffle.save(result()); MixMaker.close() }
            fun go() {
                val m = result()
                hub.shuffle.save(m)
                if (on) hub.shuffle.adopt(m)
                MixMaker.close()
                if (!on) Guard.play(hub, "Shuffle ${m.name}", m.shows.map { it.poster }) { hub.shuffle.start(m) }
            }
            val room = Modifier.weight(1f).testTag("mix-go")
            // Lit once there's something to shuffle.
            if (on || picked.isEmpty() || (!counting && total == 0)) AppButton(
                when { picked.isEmpty() -> "Pick some shows"; on -> "Done"; else -> "Nothing to shuffle here" }, room, enabled = on && picked.isNotEmpty(),
            ) { go() }
            else PlayButton("Shuffle$many", room, rememberPosterLight(picked.first().poster), icon = AppIcons.Shuffle) { go() }
        }
    }
    Leaving(deleting) {
        AppDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete ${from?.name}?") },
            text = { Text("The shows stay in My List.", color = Palette.TextDim) },
            confirmButton = { AppButton("Delete", style = ButtonStyle.Danger) { deleting = false; from?.let { hub.shuffle.delete(it.id) }; MixMaker.close() } },
            dismissButton = { AppButton("Cancel", style = ButtonStyle.Quiet) { deleting = false } },
        )
    }
}

/** What's in the mix, held like a hand of cards. */
@Composable
private fun Fan(shows: List<MixShow>) {
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 104.dp), contentAlignment = Alignment.Center) {
        if (shows.isEmpty()) Text("Tap the shows you want. They can be on different apps.", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
        val step = minOf(44.dp, (maxWidth - 70.dp) / maxOf(1, shows.size - 1))
        shows.forEachIndexed { i, s ->
            key(s.id) {
                val o = i - (shows.size - 1) / 2f
                val x by animateDpAsState(step * o, Motion.pop(), label = "fanX")
                val turn by animateFloatAsState((o * 5f).coerceIn(-18f, 18f), label = "fanTurn")
                Box(Modifier.zIndex(i.toFloat()).offset(x = x).rotate(turn).size(width = 58.dp, height = 87.dp).clip(Corners.Small).border(1.dp, Color.White.copy(alpha = 0.14f), Corners.Small)) {
                    PosterArt(s.poster, s.title, Modifier.fillMaxSize(), track = false)
                }
            }
        }
    }
}

@Composable
private fun ShowTile(s: MixShow, on: Boolean, count: Int?, theme: String?, onClick: () -> Unit) {
    val none = on && count == 0
    Column(Modifier.tactile(Corners.Control, onClick = onClick).testTag("mix-show-${s.id}").semantics { contentDescription = s.title; selected = on; role = Role.Checkbox }) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(Corners.Control).then(if (on) Modifier.border(2.5.dp, LocalAccent.current, Corners.Control) else Modifier)) {
            PosterArt(s.poster, s.title, Modifier.fillMaxSize().alpha(if (none) 0.4f else 1f), track = false)
            androidx.compose.animation.AnimatedVisibility(on, Modifier.align(Alignment.TopEnd).padding(7.dp), enter = fadeIn() + androidx.compose.animation.scaleIn(Motion.pop()), exit = fadeOut(tween(120))) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(LocalAccent.current), contentAlignment = Alignment.Center) { Icon(AppIcons.Check, null, Modifier.size(16.dp), tint = Color.White) }
            }
        }
        // One line kept for every tile, so picking one never moves the rest.
        Text(
            when { !on -> ""; count == null -> "Looking…"; count < 0 -> "Couldn't check"; count == 0 -> if (theme == null) "Not on this TV" else "None to play"; count == 1 -> "1 episode"; else -> "$count episodes" },
            color = if (none) Palette.Amber else Palette.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.mayShorten().padding(top = 4.dp),
        )
    }
}

// ------------------------------------------------------------------------- My List's row

private val TileWidth = 216.dp
private val TileHeight = 156.dp
private val MixPoster = 58.dp

/** How long the race keeps going at least, and the gap after each of its hops: quick at first, then slowing down. */
private const val HOPS = 15
private fun hopMs(n: Int) = 55L + minOf(n, HOPS) * minOf(n, HOPS) * 19L / 10L

/** My List's Shuffles: one tap and something is on. The pencil (or a long press) changes a mix. */
@Composable
internal fun MixRow(hub: DeviceHub) {
    val mixes by hub.shuffle.mixes.collectAsState()
    LaunchedEffect(mixes) { hub.shuffle.makeChristmasMix() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val row = rememberLazyListState()
        LazyRow(
            Modifier.requiredWidth(maxWidth + 40.dp).pageRow(row).testTag("strip:shuffles"), state = row, userScrollEnabled = false,
            contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(mixes, key = { it.id }) { m -> Box(Modifier.animateItem()) { MixTile(hub, m, onEdit = { MixMaker.open(m) }) { Guard.play(hub, "Shuffle ${m.name}", m.shows.map { it.poster }) { hub.shuffle.start(m) } } } }
            item(key = "new") {
                Row(
                    Modifier.animateItem().tactile(Corners.Large) { MixMaker.open() }.testTag("mix-new").width(if (mixes.isEmpty()) 240.dp else 132.dp).heightIn(min = TileHeight)
                        .background(Palette.Surface).border(1.dp, Palette.Outline, Corners.Large).padding(16.dp).semantics { role = Role.Button },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(AppIcons.Add, null, Modifier.size(22.dp), tint = Palette.Text)
                    Column {
                        Text("New mix", style = MaterialTheme.typography.titleSmall)
                        if (mixes.isEmpty()) Text("Random episodes of the shows you pick", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

/**
 * A mix: its shows in the dark, and one light that can't sit still between them. Shuffle it and the
 * light races, slows down and lands on the show that's coming on.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MixTile(hub: DeviceHub, m: Mix, onEdit: () -> Unit, onPlay: () -> Unit) {
    val p = rememberPress()
    val motionOn = rememberMotionOn()
    var lit by remember(m.shows) { mutableIntStateOf(0) }
    var racing by remember { mutableStateOf(false) }
    var landed by remember { mutableStateOf<Shuffle.Run?>(null) }
    // Four at most; one that isn't among them takes the last spot when it's picked.
    val shows = m.shows.take(4).let { l -> landed?.show?.takeIf { on -> l.none { it.id == on.id } }?.let { l.dropLast(1) + it } ?: l }
    fun hop() { if (shows.size > 1) lit = (lit + (1 until shows.size).random()) % shows.size }

    LaunchedEffect(m, motionOn) {
        landed = null; racing = false
        hub.shuffle.finding.filter { it == m.id }.collect {
            // What the shuffle picks, whenever that is during the race.
            val picked = async { hub.shuffle.run.first { it?.mix?.id == m.id && it.doing == Shuffle.Doing.OPENING } }
            racing = true
            var n = 0
            while (if (motionOn) n < HOPS || !picked.isCompleted else !picked.isCompleted) {
                if (!picked.isCompleted && !finding(hub, m)) break // nothing in it plays here
                if (motionOn) { hop(); Haptics.tick() }
                delay(hopMs(++n))
            }
            racing = false
            if (picked.isCompleted) {
                val run = picked.await()
                landed = run
                lit = m.shows.take(4).indexOfFirst { it.id == run?.show?.id }.let { if (it < 0) minOf(m.shows.size, 4) - 1 else it }
                Haptics.click()
                delay(2_800)
                landed = null
            }
            picked.cancel()
        }
    }
    val wander = whileSeen(m, { (1_700L..3_000L).random() }) { if (!racing && landed == null) hop() }

    Column(
        // Taller with large text, never cut.
        Modifier.press(p).width(TileWidth).heightIn(min = TileHeight).clip(Corners.Large).background(Palette.Surface)
            .border(1.dp, if (landed != null) Color.White.copy(alpha = 0.44f) else Palette.Outline, Corners.Large)
            .combinedClickable(p.source, null, onLongClick = { Haptics.heavy(); onEdit() }, onClick = onPlay)
            .testTag("mix-${m.id}").semantics { contentDescription = "Shuffle ${m.name}"; role = Role.Button }.then(wander),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
            // The posters in it, side by side and overlapping as much as they need to.
            val step = if (shows.size > 1) minOf((maxWidth - MixPoster) / (shows.size - 1), MixPoster + 6.dp) else 0.dp
            shows.forEachIndexed { i, s ->
                key(s.id) {
                    val on by animateFloatAsState(if (i == lit) 1f else 0f, tween(if (racing) 60 else 450), label = "mixLight")
                    MixPosterInTheDark(s, on, big = landed != null, Modifier.zIndex(if (i == lit) 5f else i.toFloat()).padding(start = step * i))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val on = landed
                Text(on?.show?.title ?: m.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten())
                Text(
                    when { on != null -> "${on.episode.code}, starting now"; racing -> "Picking one"; m.theme == Shuffle.CHRISTMAS -> "Christmas episodes"; m.shows.size == 1 -> "1 show"; else -> "${m.shows.size} shows" },
                    style = CaptionText, color = if (on != null) Palette.Text else Palette.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten(),
                )
            }
            Spacer(Modifier.width(4.dp))
            AppIconButton(AppIcons.Edit, "Change ${m.name}", size = 28.dp, iconSize = 13.dp, tint = Palette.TextDim, onClick = onEdit)
            Spacer(Modifier.width(6.dp))
            // In the light of the show it landed on, or its first one's.
            LampMark(rememberPosterLight((landed?.show ?: m.shows.firstOrNull())?.poster), 34.dp, 0.dp, icon = AppIcons.Shuffle, modifier = Modifier.playDim().alpha(if (racing) 0.5f else 1f))
        }
    }
}

/** One of a mix's posters: dark, or lit and a little forward ([on], 0 to 1); more so once it's the pick ([big]). */
@Composable
private fun MixPosterInTheDark(s: MixShow, on: Float, big: Boolean, modifier: Modifier) {
    val grown by animateFloatAsState(if (big) 1f else 0f, tween(260), label = "mixPick")
    Box(
        modifier.size(MixPoster, MixPoster * 1.5f).graphicsLayer {
            val k = 1f + on * (0.05f + 0.06f * grown)
            scaleX = k; scaleY = k; translationY = -3.dp.toPx() * on
        }.drawBehind {
            if (on > 0f) { val r = size.height * 0.72f; drawCircle(Brush.radialGradient(0.45f to Color(0xFFCFE0FF).copy(alpha = 0.42f * on), 1f to Color(0x00CFE0FF), radius = r), r) }
        }.clip(Corners.Small),
    ) {
        PosterArt(s.poster, s.title, Modifier.fillMaxSize().drawWithContent {
            drawContent()
            drawRect(Color.Black.copy(alpha = 0.62f * (1f - on)))
            drawRoundRect(Color.White.copy(alpha = 0.12f + (0.4f + 0.45f * grown) * on), cornerRadius = CornerRadius(10.dp.toPx()), style = Stroke((1f + grown * on).dp.toPx() * 2))
        }, track = false)
    }
}

private fun finding(hub: DeviceHub, m: Mix) = hub.shuffle.finding.value == m.id
