package app.tvremote.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.search.Holiday
import app.tvremote.core.search.StreamingService
import app.tvremote.core.search.Tmdb
import kotlin.math.roundToInt

/** Everything that narrows Discover and Coming soon. Each page has its own type; the rest is shared. */
internal data class FilterPicks(
    /** Discover: "all", "tv" or "movie". */
    val type: String = "all",
    /** Coming soon: "all", "new" (shows), "seasons" or "movie". */
    val soonKind: String = "all",
    val sort: String = "trending",
    val genre: String? = null,
    val apps: List<String> = emptyList(),
    val hideSaved: Boolean = false,
    /** Coming soon only: titles none of your apps will have. */
    val includePaid: Boolean = false,
    /** Coming soon only: movies opening in theaters. */
    val theaters: Boolean = true,
    /** Discover only: just what's for this holiday. */
    val season: Holiday? = null,
) {
    /** The catalog a page asks for: "all", "tv" or "movie". */
    fun typeOn(soon: Boolean): String = if (!soon) type else when (soonKind) { "movie" -> "movie"; "new", "seasons" -> "tv"; else -> "all" }

    /** Whether movies opening in theaters are in Coming soon. Not when only some apps are picked, or only shows. */
    val showsTheaters: Boolean get() = theaters && theatersFit
    private val theatersFit get() = apps.isEmpty() && typeOn(true) != "tv"

    /** The genre on a page: none when its type has no such genre (there are no Horror shows, only movies). */
    fun genreOn(soon: Boolean): String? = genre?.takeIf { it in genresFor(typeOn(soon)) }

    fun changedOn(soon: Boolean): Boolean =
        genreOn(soon) != null || apps.isNotEmpty() || hideSaved || (if (soon) soonKind != "all" || includePaid || !theaters else type != "all" || sort != "trending" || season != null)

    /** Back to everything on this page; the other page keeps what's only its own. */
    fun clearedOn(soon: Boolean): FilterPicks =
        copy(genre = null, apps = emptyList(), hideSaved = false).let { if (soon) it.copy(soonKind = "all", includePaid = false, theaters = true) else it.copy(type = "all", sort = "trending", season = null) }

    /** What you're looking at, in words: "crime shows", "new seasons", "shows & movies". */
    fun titlesOn(soon: Boolean): String {
        val g = genreOn(soon)?.lowercase()?.let { "$it " } ?: ""
        return when (if (soon) soonKind else type) {
            "tv" -> "${g}shows"
            "movie" -> "${g}movies"
            "new" -> "new ${g}shows"
            "seasons" -> "new ${g}seasons"
            else -> if (g.isEmpty()) "shows & movies" else "${g}titles"
        }
    }

    companion object {
        /** Kept while you're on another tab. */
        val Saver = androidx.compose.runtime.saveable.listSaver<FilterPicks, Any?>(
            save = { listOf(it.type, it.soonKind, it.sort, it.genre, it.hideSaved, it.includePaid) + it.apps + it.theaters + it.season?.id },
            restore = {
                // The apps are as many words as there are, up to the yes or no of theaters.
                val apps = it.drop(6).takeWhile { a -> a is String }.map { a -> a as String }
                FilterPicks(
                    it[0] as String, it[1] as String, it[2] as String, it[3] as String?, apps, it[4] as Boolean, it[5] as Boolean,
                    it.getOrNull(6 + apps.size) as? Boolean ?: true, Holiday.byId(it.getOrNull(7 + apps.size) as? String),
                )
            },
        )
    }
}

internal fun genresFor(type: String): List<String> =
    Tmdb.genres.filter { g -> type == "all" || (if (type == "tv") g.tv else g.movie).isNotEmpty() }.map { it.label }

private val Types = listOf("all" to "All", "tv" to "Shows", "movie" to "Movies")
private val SoonKinds = listOf("all" to "All", "new" to "New shows", "seasons" to "New seasons", "movie" to "Movies")
private val Sorts = listOf("trending" to "Trending", "popular" to "Popular", "new" to "Newest")

/** The parts of the sentence you can change. */
internal enum class FilterWord { Sort, Titles, Apps }

/**
 * The choices under the sentence: which part's are open, and how much of them shows. The button at
 * the foot of the page ([SeeFiltered]) puts them away, and so does a swipe up, on them or on the posters.
 */
internal class FilterTray {
    var open by mutableStateOf<FilterWord?>(null)
        private set
    /** How much shows, 0 to 1, of [full] pixels. */
    internal val shown = mutableFloatStateOf(0f)
    internal val full = mutableFloatStateOf(0f)
    /** Where the choices start and the button under them does, on the screen. */
    internal var top by mutableFloatStateOf(0f)
    internal var buttonTop by mutableFloatStateOf(0f)
    /** A finger is folding it: nothing else moves it. */
    internal var folding by mutableStateOf(false)

    fun toggle(word: FilterWord) { folding = false; open = if (open == word) null else word }
    fun close() { folding = false; open = null }

    /** Takes up to [px] of an upward scroll by folding that much away; returns what it took. */
    fun fold(px: Float): Float {
        if (open == null || full.floatValue <= 0f) return 0f
        folding = true
        val before = shown.floatValue * full.floatValue
        val after = (before - px).coerceAtLeast(0f)
        shown.floatValue = after / full.floatValue
        if (after == 0f) close()
        return before - after
    }

    /** The finger let go part way: the rest goes too. */
    fun release() { if (folding) close() }
}

/** While the choices are open, a tap on the page below only puts them away. Drags still go through. */
internal fun Modifier.tapCloses(tray: FilterTray): Modifier = if (tray.open == null) this else pointerInput(tray) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        while (true) {
            val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
            if (!c.pressed) { c.consume(); tray.close(); break }
        }
    }
}

/** Cuts off what's above and below, and leaves room at the sides for a glow. */
internal object GlowSides : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val side = with(density) { 20.dp.toPx() }
        return Outline.Rectangle(Rect(-side, 0f, size.width + side, size.height))
    }
}

/**
 * "Trending crime shows on [N] [HBO]": the whole filter in one sentence. Each underlined part opens
 * its choices right below, over nothing; picking one changes the sentence and the posters at once.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilterLine(soon: Boolean, picks: FilterPicks, services: List<Pair<String, StreamingService>>, tray: FilterTray, onReset: () -> Unit) {
    val on = services.filter { it.first in picks.apps }
    // One app and nothing else to choose there: the word is only a word.
    val appsOpen = services.size > 1 || soon
    Row(Modifier.fillMaxWidth().testTag("filter-line"), verticalAlignment = Alignment.Top) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val titles = picks.titlesOn(soon)
            val titlesChanged = picks.genreOn(soon) != null || (if (soon) picks.soonKind else picks.type) != "all"
            if (!soon) SentenceWord(Sorts.first { it.first == picks.sort }.second, FilterWord.Sort, "Sort", tray, changed = picks.sort != "trending")
            if (!soon) picks.season?.let { SentenceWord(it.label, FilterWord.Titles, "Season", tray, changed = true, holiday = it) }
            SentenceWord(if (soon) titles.replaceFirstChar { it.uppercase() } else titles, FilterWord.Titles, "Titles", tray, changed = titlesChanged)
            Plain(if (soon) "coming to" else "on")
            val theaters = soon && picks.showsTheaters
            val paid = soon && picks.includePaid
            val more = picks.hideSaved || paid
            if (on.isEmpty()) {
                if (appsOpen) SentenceWord("my apps", FilterWord.Apps, "Apps", tray, changed = false, comma = more && !theaters) else Plain(if (more) "my apps," else "my apps")
            } else SentenceApps(on.map { it.second }, tray, comma = more)
            if (theaters) {
                // On a new line they go together.
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Plain("&")
                    SentenceWord("theaters", FilterWord.Apps, "Theaters", tray, changed = false, comma = more)
                }
            }
            if (paid) SentenceWord("or to buy", FilterWord.Apps, "Rent or buy", tray, changed = true, comma = picks.hideSaved)
            if (picks.hideSaved) SentenceWord("not saved", FilterWord.Titles, "My List", tray, changed = true)
        }
        // Everything back to how it started, only while something is changed.
        androidx.compose.animation.AnimatedVisibility(
            picks.changedOn(soon),
            enter = androidx.compose.animation.scaleIn(Motion.pop(), initialScale = 0.3f) + fadeIn(tween(90)),
            exit = androidx.compose.animation.scaleOut(tween(120), targetScale = 0.4f) + fadeOut(tween(110)),
        ) {
            AppIconButton(AppIcons.Replay, "Reset filters", Modifier.padding(start = 8.dp, top = 1.dp), size = 34.dp, iconSize = 16.dp) { Haptics.tick(); onReset() }
        }
    }
}

/** "Shows & movies coming to my apps & theaters" fits on one line on a 411dp wide phone at this size. */
private val SentenceText @Composable get() = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 23.sp, letterSpacing = (-0.25).sp, fontWeight = FontWeight.SemiBold)

/** Room above and below a word, so it's easy to hit; its line sits in the lower part. */
private val WordPad = 6.dp

@Composable
private fun Plain(text: String) = Text(text, style = SentenceText, color = Palette.TextDim, modifier = Modifier.padding(vertical = WordPad))

/** A part you can change: underlined, brighter once it's changed, and lit while its choices are open. A [holiday]'s has its own things hung along the line. */
@Composable
private fun SentenceWord(text: String, word: FilterWord, what: String, tray: FilterTray, changed: Boolean, comma: Boolean = false, holiday: Holiday? = null) {
    val open = tray.open == word
    var lines by remember { mutableStateOf<TextLayoutResult?>(null) }
    Row(verticalAlignment = Alignment.Bottom) {
        Box(
            Modifier.then(if (holiday != null) Modifier.holidayLine(holiday, open) else Modifier.wordLine(open, changed) { lines })
                .tactile(Corners.Tag) { Haptics.tick(); tray.toggle(word) }
                .semantics { role = Role.Button; contentDescription = "$what: $text"; stateDescription = if (open) "Choices open" else "" },
        ) {
            AnimatedContent(text, transitionSpec = { (fadeIn(tween(180, delayMillis = 60)) togetherWith fadeOut(tween(90))) using SizeTransform(clip = false) { _, _ -> tween(220, easing = Motion.Glide) } }, label = "word") { t ->
                Text(t, style = SentenceText, color = Palette.Text, onTextLayout = { if (t == text) lines = it }, modifier = Modifier.padding(vertical = WordPad))
            }
        }
        if (comma) Plain(",")
    }
}

/** The picked apps, as their icons: the first four, then how many more. */
@Composable
private fun SentenceApps(apps: List<StreamingService>, tray: FilterTray, comma: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.wordLine(tray.open == FilterWord.Apps, true) { null }
                .tactile(Corners.Tag) { Haptics.tick(); tray.toggle(FilterWord.Apps) }
                .heightIn(min = 35.dp)
                .clearAndSetSemantics {
                    role = Role.Button; contentDescription = "Apps: " + apps.joinToString { it.displayName }
                    onClick { tray.toggle(FilterWord.Apps); true }
                },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            apps.take(4).forEach { s -> androidx.compose.runtime.key(s.apiId) { AppIconImage(s, Corners.Tag, Modifier.arrives().size(24.dp)) } }
            if (apps.size > 4) Text("+${apps.size - 4}", style = SentenceText, color = Palette.Text)
        }
        if (comma) Plain(",")
    }
}

internal val LineLight = Color(0xFF8EC5FF)

/** The line under a word, under each line of it when it wraps. */
private fun Modifier.wordLine(open: Boolean, changed: Boolean, lines: () -> TextLayoutResult?): Modifier = composed {
    val color by animateColorAsState(if (changed) LineLight else Palette.TextDim.copy(alpha = 0.45f), tween(200), label = "wordLine")
    val lit by animateFloatAsState(if (open) 1f else 0f, tween(220), label = "wordLit")
    drawBehind {
        val t = lines()
        val pad = WordPad.toPx()
        val n = t?.lineCount ?: 1
        for (i in 0 until n) {
            val w = if (t == null || n == 1) size.width else t.getLineRight(i)
            val y = if (t == null || n == 1) size.height - 2.dp.toPx() else pad + t.getLineBottom(i) + 2.dp.toPx()
            if (y > size.height) break // a wrapped word that just got shorter
            drawRoundRect(color.copy(alpha = color.alpha * (1f - lit)), Offset(0f, y - 1.dp.toPx()), Size(w, 2.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()))
            glowLine(Brush.horizontalGradient(listOf(LineLight, Palette.Accent), 0f, w), 0f, w, y, lit)
        }
    }
}

/** The open part's choices, unfolding between the sentence and the posters. */
@Composable
internal fun FilterChoices(soon: Boolean, picks: FilterPicks, services: List<Pair<String, StreamingService>>, tray: FilterTray, onPick: (FilterPicks) -> Unit) {
    val open = tray.open
    var last by remember { mutableStateOf(FilterWord.Titles) }
    if (open != null && last != open) last = open
    LaunchedEffect(open != null, tray.folding) {
        if (tray.folding) return@LaunchedEffect
        animate(tray.shown.floatValue, if (open != null) 1f else 0f, animationSpec = tween(320, easing = Motion.Glide)) { v, _ -> tray.shown.floatValue = v }
    }
    val there by remember { androidx.compose.runtime.derivedStateOf { tray.shown.floatValue > 0f } }
    if (open == null && !there) return
    // Never on down behind the button: with large text they scroll in what's left above it.
    val most = with(LocalDensity.current) {
        val half = (LocalConfiguration.current.screenHeightDp * 0.55f).dp
        if (tray.buttonTop <= 0f) half else (tray.buttonTop - tray.top).toDp().minus(8.dp).coerceIn(minOf(120.dp, half), half)
    }
    val scroll = rememberScrollState()
    val swipeUp = remember(tray, scroll) { FoldSwipe(tray, scroll) }
    Box(
        Modifier.fillMaxWidth().onGloballyPositioned { tray.top = it.positionInRoot().y }.clip(GlowSides).deafWhile(open == null).nestedScroll(swipeUp)
            .layout { m, c ->
                val p = m.measure(c)
                tray.full.floatValue = p.height.toFloat()
                layout(p.width, (p.height * tray.shown.floatValue).roundToInt()) { p.place(0, 0) }
            }
            .graphicsLayer { alpha = (tray.shown.floatValue * 1.4f).coerceAtMost(1f) }
            .testTag("filter-choices"),
    ) {
        AnimatedContent(
            last,
            transitionSpec = { (fadeIn(tween(200, delayMillis = 60)) togetherWith fadeOut(tween(100))) using SizeTransform(clip = false) { _, _ -> tween(300, easing = Motion.Glide) } },
            label = "choices",
        ) { word ->
            // Only a phone with very large text needs to scroll these.
            Column(Modifier.fillMaxWidth().heightIn(max = most).clip(GlowSides).verticalScroll(scroll).padding(top = 14.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (word) {
                    FilterWord.Sort -> Chips(Sorts, picks.sort) { onPick(picks.copy(sort = it)) }
                    FilterWord.Titles -> TitleChoices(soon, picks, onPick)
                    FilterWord.Apps -> AppChoices(soon, picks, services, onPick)
                }
            }
        }
    }
}

/** A swipe up on the choices folds them away under the finger. Ones too tall to show at once scroll first: only a swipe that starts at their end folds them. */
private class FoldSwipe(private val tray: FilterTray, private val choices: ScrollState) : NestedScrollConnection {
    private var folds: Boolean? = null
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y != 0f && folds == null) folds = available.y < 0f && !choices.canScrollForward
        return Offset.Zero
    }
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput && folds == true && available.y < 0f) Offset(0f, -tray.fold(-available.y)) else Offset.Zero
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        folds = null
        tray.release()
        return Velocity.Zero
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(choices: List<Pair<String, String>>, picked: String, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (k, label) -> AppChip(label, picked == k, Modifier.semantics { selected = picked == k }, compact = true) { onPick(k) } }
    }
}

@Composable
private fun ColumnScope.TitleChoices(soon: Boolean, picks: FilterPicks, onPick: (FilterPicks) -> Unit) {
    if (soon) Chips(SoonKinds, picks.soonKind) { onPick(picks.copy(soonKind = it)) }
    else Chips(Types, picks.type) { onPick(picks.copy(type = it)) }
    if (!soon) SeasonChoices(picks.season) { onPick(picks.copy(season = it)) }
    SheetLabel("Genre")
    val genre = picks.genreOn(soon)
    // A second tap on the picked genre takes it off, like Any.
    Chips(listOf("" to "Any") + genresFor(picks.typeOn(soon)).map { it to it }, genre ?: "") { g -> onPick(picks.copy(genre = g.takeIf { it.isNotEmpty() && it != genre })) }
    Toggle("Hide what's in My List", picks.hideSaved, inset = false) { onPick(picks.copy(hideSaved = it)) }
}

/** Every holiday in one row, the one that's near first and then as they come round. A second tap takes it off. */
@Composable
private fun SeasonChoices(picked: Holiday?, onPick: (Holiday?) -> Unit) {
    val today = remember { HouseClock.now().toLocalDate() }
    SheetLabel("Season")
    // Runs on to both edges of the screen, and opens with the picked one in view.
    val row = rememberScrollState()
    val margin = with(LocalDensity.current) { PageMargin.roundToPx() }
    var pickedAt by remember { mutableStateOf<IntRange?>(null) }
    LaunchedEffect(pickedAt != null) {
        val at = pickedAt ?: return@LaunchedEffect
        if (at.last > row.value + row.viewportSize - margin) row.scrollTo(at.last - row.viewportSize + margin)
    }
    Row(
        Modifier.layout { m, c ->
            val p = m.measure(c.copy(minWidth = c.maxWidth + 2 * margin, maxWidth = c.maxWidth + 2 * margin))
            layout(c.maxWidth, p.height) { p.place(-margin, 0) }
        }.testTag("season-row").horizontalScroll(row).padding(horizontal = PageMargin),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        remember(today) { Holiday.inOrder(today) }.forEach { h ->
            AppChip(h.label, picked == h, (if (picked == h) Modifier.onPlaced { val x = margin + it.positionInParent().x.roundToInt(); pickedAt = x..x + it.size.width } else Modifier).semantics { selected = picked == h }, compact = true, icon = { HolidayIcon(h) }) { onPick(h.takeIf { picked != h }) }
        }
    }
}

@Composable
private fun ColumnScope.AppChoices(soon: Boolean, picks: FilterPicks, services: List<Pair<String, StreamingService>>, onPick: (FilterPicks) -> Unit) {
    if (services.size > 1) BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Four to a row, or fewer when large text needs the room for its longest word.
        val measurer = rememberTextMeasurer()
        val style = AppName
        val word = with(LocalDensity.current) { services.flatMap { it.second.displayName.split(' ') }.maxOf { measurer.measure(it, style).size.width }.toDp() } + 4.dp
        val across = (maxWidth / word).toInt().coerceIn(1, 4)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            services.chunked(across).forEach { row ->
                Row {
                    row.forEach { (id, svc) ->
                        val on = id in picks.apps
                        AppLight(svc, on, dark = picks.apps.isNotEmpty() && !on, Modifier.weight(1f)) { onPick(picks.copy(apps = if (on) picks.apps - id else picks.apps + id)) }
                    }
                    repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    if (soon && picks.typeOn(true) != "tv") Toggle(
        "Include theaters", picks.showsTheaters, subtitle = if (picks.apps.isEmpty()) "Movies opening in theaters" else "Off while only some apps are picked", inset = false,
    ) { on -> onPick(if (on) picks.copy(theaters = true, apps = emptyList()) else picks.copy(theaters = false)) }
    if (soon) Toggle("Include rent or buy", picks.includePaid, subtitle = "Titles none of your apps will have", inset = false) { onPick(picks.copy(includePaid = it)) }
}

private val AppName @Composable get() = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)

/** One of your apps: lit in its own color when it's picked, and dark while only others are. */
@Composable
private fun AppLight(svc: StreamingService, on: Boolean, dark: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = remember(svc) { neon(signColor(svc)) }
    val lit by animateFloatAsState(if (on) 1f else 0f, tween(220), label = "appLit")
    val seen by animateFloatAsState(if (dark) 0.4f else 1f, tween(220), label = "appSeen")
    val press = rememberPress()
    Column(
        modifier.press(press).then(Modifier.semantics(mergeDescendants = true) { selected = on; role = Role.Button }).pressClick(press) { Haptics.tick(); onClick() },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.padding(top = 3.dp).drawBehind {
                if (lit <= 0f) return@drawBehind
                // The light around it, in steps that fade out.
                for (i in 0 until 8) {
                    val r = (3f + 9f * (1f - i / 8f)).dp.toPx()
                    drawRoundRect(c, Offset(-r, -r), Size(size.width + 2 * r, size.height + 2 * r), androidx.compose.ui.geometry.CornerRadius(12.dp.toPx() + r), alpha = 0.05f * lit)
                }
            }.border(2.dp, c.copy(alpha = lit), Corners.Card).padding(4.dp),
        ) { AppIconImage(svc, Corners.Control, Modifier.size(46.dp).graphicsLayer { alpha = seen }) }
        Text(
            svc.displayName, style = AppName, textAlign = TextAlign.Center,
            color = if (dark) Palette.TextDim else Palette.Text, maxLines = 2, modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The space beside everything on Discover, which the holidays' row runs through. */
private val PageMargin = 20.dp

/** While you're choosing, the bar at the foot of the page (OtherHalf.kt) steps aside for [SeeFiltered]. */
object BarAside {
    var on by mutableStateOf(false)
        internal set
}

/**
 * The way out of the choices, in the bar's place while they're open: "See Christmas movies" goes to
 * the posters. With [nothing] to see it starts over instead.
 */
@Composable
internal fun SeeFiltered(soon: Boolean, picks: FilterPicks, services: List<Pair<String, StreamingService>>, tray: FilterTray, nothing: Boolean, modifier: Modifier = Modifier, onReset: () -> Unit) {
    val open = tray.open != null
    DisposableEffect(open) {
        BarAside.on = open
        onDispose { BarAside.on = false }
    }
    // On its way out it keeps saying what it said.
    val words = remember { arrayOf(Triple(soon, picks, nothing)) }
    if (open) words[0] = Triple(soon, picks, nothing)
    AnimatedVisibility(
        open, modifier.onGloballyPositioned { tray.buttonTop = it.positionInRoot().y },
        enter = slideInVertically(tween(320, easing = Motion.Glide)) { it } + fadeIn(tween(180)),
        exit = slideOutVertically(tween(240, easing = Motion.Glide)) { it } + fadeOut(tween(160)),
    ) {
        val (onSoon, now, none) = words[0]
        val press = rememberPress()
        Row(
            Modifier.fillMaxWidth().press(press).drawWithContent {
                drawContent()
                // The same light as under the open word.
                val side = 24.dp.toPx()
                glowLine(Brush.horizontalGradient(listOf(LineLight, Palette.Accent), side, size.width - side), side, size.width - side, 0f, 1f)
            }.clip(Corners.Card).background(SeeGround).border(1.dp, LineLight.copy(alpha = 0.4f), Corners.Card)
                .testTag("see-filtered").semantics(mergeDescendants = true) { role = Role.Button }
                .pressClick(press) { if (none) onReset() else tray.close() }
                .heightIn(min = 58.dp).padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            val season = now.season?.takeIf { !onSoon }?.let { it.label + " " } ?: ""
            WordText(
                if (none) "Nothing matches. Start over" else "See $season${now.titlesOn(onSoon)}", style = SentenceText, color = Palette.Text,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f, fill = false),
            )
            if (!none) {
                val on = services.filter { it.first in now.apps }.map { it.second }
                on.take(3).forEach { s -> androidx.compose.runtime.key(s.apiId) { AppIconImage(s, Corners.Tag, Modifier.size(24.dp)) } }
                if (on.size > 3) Text("+${on.size - 3}", style = SentenceText, color = Palette.Text)
                Icon(AppIcons.KeyboardArrowUp, null, tint = LineLight, modifier = Modifier.size(20.dp))
            }
        }
    }
}

private val SeeGround = Color(0xFF1D2733)
