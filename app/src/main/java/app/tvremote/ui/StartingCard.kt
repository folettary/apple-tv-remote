package app.tvremote.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.delay
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.DeviceHub.SearchAssist
import app.tvremote.devices.Launches.Stage

/**
 * What happens after Play, while it's worth showing: a launch on its way, or the search helper.
 * Null once nothing is starting. A launch that reached Playing hands over to Now Playing as soon
 * as the device names what's on ([nowPlaying] not null), so the pad goes straight to the art.
 */
internal data class Starting(val launch: app.tvremote.devices.Launches.Launch?, val assist: SearchAssist?)

@Composable
internal fun startingNow(hub: DeviceHub): Starting? {
    val launch by hub.launches.launch.collectAsState()
    val assist by hub.assist.collectAsState()
    val now by hub.nowPlaying.collectAsState()
    val l = launch
    val a = assist
    return when {
        a != null -> Starting(l, a)
        l == null -> null
        l.stage == Stage.PLAYING && now != null -> null
        else -> Starting(l, null)
    }
}

/**
 * The Starting card inside the touchpad (Apple TV, Roku, Fire TV and Google TV remotes), so the
 * pad keeps its full size while an app opens: the show's art fills the pad, with the app, title,
 * what's happening and the one button that fits at the bottom, and Close in the corner. Only the
 * buttons take touches: the rest of the pad still swipes and clicks, so a profile or a search
 * result is picked right on it. While a finger is down ([touch] 0..1) the art steps back.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.PadStarting(hub: DeviceHub, s: Starting, touch: Float, compact: Boolean = false, reserveTop: androidx.compose.ui.unit.Dp = 0.dp) {
    val l = s.launch
    val a = s.assist
    val service = l?.service ?: a?.service
    val svc = remember(service) { nowService(service) }
    val title = l?.title ?: a?.text
    // A wide still of the show when TMDB has one (looked up while the app opens), else its poster.
    var wide by remember(title) { mutableStateOf<String?>(null) }
    LaunchedEffect(title) {
        val t = title?.takeIf { it != service } ?: return@LaunchedEffect
        repeat(20) { hub.wideArt(t)?.let { wide = it; return@LaunchedEffect }; delay(500) }
    }
    val art: String? = wide ?: l?.poster
    val artAlpha = 0.6f * (1f - 0.65f * touch)
    Box(Modifier.matchParentSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - 0.5f * touch }.brandWash(svc))
        if (art != null) {
            androidx.compose.animation.Crossfade(art, Modifier.fillMaxSize(), label = "startArt") { url ->
                FadeImage(url, null, Modifier.fillMaxSize(), alpha = artAlpha) {}
            }
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.25f),
                    0.35f to Color.Black.copy(alpha = 0.30f),
                    0.68f to Palette.Background.copy(alpha = 0.90f),
                    1f to Palette.Background.copy(alpha = 0.97f),
                ),
            ),
        )
        // Just the app (opened from Apps, or no art): its lit logo, like Now Playing.
        if (art == null && svc != null) PadLitLogo(service, svc, touch, "start-logo", reserveTop = reserveTop, clearEnd = 58.dp)
    }
    AppIconButton(
        AppIcons.Close, "Close", Modifier.align(Alignment.TopEnd).padding(14.dp), size = 36.dp, iconSize = 18.dp,
        tint = Palette.Text.copy(alpha = 0.8f), background = Color.Black.copy(alpha = 0.45f),
    ) { hub.launches.dismiss(); hub.assistDismiss() }
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = if (compact) 14.dp else 18.dp, top = reserveTop + 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f, fill = false).graphicsLayer { alpha = 1f - 0.55f * touch }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StageIcon(l?.stage, a?.stage, small = true)
                Text(kicker(l, a), color = Palette.Text.copy(alpha = 0.8f), style = KickerText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                title.orEmpty(), style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Palette.Text,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten(),
            )
            val text = statusText(l, a, onPad = true)
            // Each new step's words rise into place.
            if (text.isNotBlank()) androidx.compose.animation.AnimatedContent(
                text,
                transitionSpec = {
                    (androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(300, easing = Motion.Glide)) { it / 3 } +
                        androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 40))) togetherWith
                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))
                },
                modifier = Modifier.weight(1f, fill = false),
                label = "startText",
            ) { t ->
                Text(
                    t, color = Palette.Text.copy(alpha = 0.82f), fontSize = 14.sp, maxLines = if (compact) 1 else 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.mayShorten(),
                )
            }
        }
        FlowRow(
            Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { Actions(hub, l, a, onPad = true, mainOnly = compact) }
    }
}

/** "NETFLIX", or "FIND IN NETFLIX" for the search helper. */
private fun kicker(l: app.tvremote.devices.Launches.Launch?, a: SearchAssist?): String =
    (l?.service ?: a?.service)?.let { if (a != null) "FIND IN ${it.uppercase()}" else it.uppercase() } ?: ""

private fun statusText(l: app.tvremote.devices.Launches.Launch?, a: SearchAssist?, onPad: Boolean): String = when {
    l?.stage == Stage.PLAYING && a == null -> "Playing"
    a != null -> assistText(a, onPad)
    else -> l?.status.orEmpty()
}

/** The one main button that fits, then any smaller ones (Open again, Search). */
@Composable
private fun Actions(hub: DeviceHub, l: app.tvremote.devices.Launches.Launch?, a: SearchAssist?, onPad: Boolean, mainOnly: Boolean = false) {
    @Composable fun main(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) =
        AppButton(label, style = ButtonStyle.Primary, small = !onPad || mainOnly, pill = true, enabled = enabled, icon = icon, onClick = onClick)
    @Composable fun press(onClick: () -> Unit) {
        val title = l?.title ?: a?.text
        PlayButton("Press Play", light = rememberPosterLight(l?.poster ?: remember(title) { title?.let { hub.launchPoster(it) } }), small = !onPad || mainOnly, pill = true, onClick = onClick)
    }
    // The quick remote keeps only the main button; Open again and Search stay on the full remote.
    @Composable fun second(label: String, icon: ImageVector? = null, onClick: () -> Unit) {
        if (!mainOnly) AppButton(label, style = ButtonStyle.Secondary, small = !onPad, pill = true, icon = icon, onClick = onClick)
    }
    when {
        a != null -> when {
            a.stage == SearchAssist.Stage.RESULT -> {
                press { Haptics.click(); hub.assistPlayResult() }
                second("Wrong title? Back") { hub.assistBackToResults() }
            }
            a.stage == SearchAssist.Stage.WRONG -> main("Back to results", AppIcons.ArrowBack) { hub.assistBackToResults() }
            a.stage == SearchAssist.Stage.OPENING || a.stage == SearchAssist.Stage.PRESSED -> Unit
            a.stage == SearchAssist.Stage.TYPED -> second("Done", AppIcons.CheckCircle) { hub.assistDismiss() }
            a.typeOnTap -> main("Type it", AppIcons.Search, enabled = a.stage != SearchAssist.Stage.NAVIGATING) { hub.assistTypeNow() }
            a.canNavigate -> main("Search for me", AppIcons.Search, enabled = a.stage != SearchAssist.Stage.NAVIGATING) { hub.assistGoToSearch() }
        }
        l == null || l.stage == Stage.PLAYING -> Unit
        // Always shown, the quick remote too: it's the only way to stop the countdown.
        l.stage == Stage.AUTO_PLAY -> AppButton("Don't press Play", style = ButtonStyle.Secondary, small = !onPad || mainOnly, pill = true, icon = AppIcons.Close) { hub.launches.cancelAuto() }
        l.stage == Stage.TITLE_PAGE -> {
            press { Haptics.click(); hub.launches.pressPlay() }
            if (l.canOpenAgain) second("Open again") { hub.launches.openAgain() }
            if (l.canSearch) second("Search in ${l.service}") { hub.launches.startSearch() }
        }
        l.stage == Stage.NOT_OPENED && l.canOpenAgain -> main("Try again", AppIcons.Refresh) { hub.launches.openAgain() }
        else -> Unit
    }
}

@Composable
private fun StageIcon(stage: Stage?, assist: SearchAssist.Stage?, small: Boolean = false) {
    val busy = when {
        stage == Stage.PLAYING -> false
        assist != null -> assist == SearchAssist.Stage.NAVIGATING || assist == SearchAssist.Stage.OPENING || assist == SearchAssist.Stage.PRESSED
        else -> stage == Stage.STARTING || stage == Stage.WATCHING || stage == Stage.CHECKING
    }
    val done = stage == Stage.PLAYING || assist == SearchAssist.Stage.TYPED || assist == SearchAssist.Stage.RESULT
    // On the pad it sits before the app's name, and takes no room when there's nothing to show.
    if (small && !done && !busy) return
    Box(Modifier.size(if (small) 22.dp else 28.dp).then(if (small) Modifier.padding(end = 6.dp) else Modifier), contentAlignment = Alignment.CenterStart) {
        // Each step lands with a check that draws itself in; once it plays, small bars move.
        androidx.compose.animation.AnimatedContent(
            when { stage == Stage.PLAYING && assist == null -> 2; done -> 1; busy -> 0; else -> -1 },
            transitionSpec = {
                (androidx.compose.animation.scaleIn(Motion.pop(), initialScale = 0.5f) + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(140))) togetherWith
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))
            },
            contentAlignment = Alignment.CenterStart,
            label = "stageIcon",
        ) { k ->
            val sz = if (small) 14.dp else 20.dp
            when (k) {
                2 -> PlayingBars(sz)
                1 -> DrawnCheck(sz)
                0 -> BusyDot(if (small) 8.dp else 10.dp)
                else -> Unit
            }
        }
    }
}

private fun assistText(s: SearchAssist, onPad: Boolean): String = assistWords(s).let { if (onPad) it.replace("with the remote below", "on this pad") else it }

private fun assistWords(s: SearchAssist): String = when (s.stage) {
    SearchAssist.Stage.WAITING -> if (s.typeOnTap) "Open Search in ${s.service} with the remote below (pick your profile first if it asks). Then tap Type it."
        else if (s.canNavigate) "If ${s.service} asks who's watching, pick your profile with the remote below. Then tap Search for me."
        else "Open Search in ${s.service} with the remote below. The title is typed in as soon as the search box opens."
    SearchAssist.Stage.NAVIGATING -> if (s.typeOnTap) "Typing…" else "Going to Search in ${s.service}…"
    SearchAssist.Stage.TYPED -> "Typed into ${s.service} search. Pick it from the results with the remote below."
    SearchAssist.Stage.NOT_FOUND -> "Couldn't find Search from here. Open it with the remote below: the title gets typed as soon as the search box opens."
    SearchAssist.Stage.OPENING -> "Typed it. Opening the top result…"
    SearchAssist.Stage.RESULT -> "Opened the top result in ${s.service}. If it's ${s.text}, press Play."
    SearchAssist.Stage.PRESSED -> "Pressing Play…"
    SearchAssist.Stage.WRONG -> "That's ${s.playingInstead ?: "another title"}, not ${s.text}. Go back and pick it from the results."
}

/** A green circle whose check draws itself in. */
@Composable
internal fun DrawnCheck(size: androidx.compose.ui.unit.Dp) {
    val draw = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { draw.animateTo(1f, androidx.compose.animation.core.tween(320, delayMillis = 80, easing = Motion.Glide)) }
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        drawCircle(Palette.Green)
        val check = androidx.compose.ui.graphics.Path().apply {
            moveTo(this@Canvas.size.width * 0.28f, this@Canvas.size.height * 0.52f)
            lineTo(this@Canvas.size.width * 0.44f, this@Canvas.size.height * 0.67f)
            lineTo(this@Canvas.size.width * 0.73f, this@Canvas.size.height * 0.36f)
        }
        val measure = androidx.compose.ui.graphics.PathMeasure().apply { setPath(check, false) }
        val part = androidx.compose.ui.graphics.Path()
        measure.getSegment(0f, measure.length * draw.value, part, true)
        drawPath(
            part, Palette.Background,
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                this@Canvas.size.width * 0.12f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round,
            ),
        )
    }
}

/** Three small green bars bouncing, like a level meter: it's playing. Still with Remove animations on. */
@Composable
internal fun PlayingBars(size: androidx.compose.ui.unit.Dp) {
    val motionOn = rememberMotionOn()
    val beat = androidx.compose.animation.core.rememberInfiniteTransition(label = "playingBars")
    val t by beat.animateFloat(
        0f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing)),
        label = "beat",
    )
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.width / 5f
        repeat(3) { i ->
            val phase = if (motionOn) ((t + i * 0.33f) % 1f) else 0.5f
            val h = this.size.height * (0.35f + 0.65f * kotlin.math.abs(kotlin.math.sin(phase * kotlin.math.PI.toFloat())))
            drawRoundRect(
                Palette.Green, topLeft = androidx.compose.ui.geometry.Offset(w * (i * 2f), this.size.height - h),
                size = androidx.compose.ui.geometry.Size(w, h), cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 2f),
            )
        }
    }
}
