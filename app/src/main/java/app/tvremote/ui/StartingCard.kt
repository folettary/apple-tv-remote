package app.tvremote.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.offset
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
internal fun androidx.compose.foundation.layout.BoxScope.PadStarting(hub: DeviceHub, s: Starting, touch: Float) {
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
        } else if (svc != null) {
            // Just the app (opened from Apps, or no art): its logo above the middle, like Now Playing.
            AppIconImage(
                svc, Corners.Large,
                Modifier.align(Alignment.Center).offset(y = (-80).dp).size(68.dp).graphicsLayer { alpha = 1f - 0.6f * touch },
            )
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
    }
    AppIconButton(
        AppIcons.Close, "Close", Modifier.align(Alignment.TopEnd).padding(14.dp), size = 36.dp, iconSize = 18.dp,
        tint = Palette.Text.copy(alpha = 0.8f), background = Color.Black.copy(alpha = 0.45f),
    ) { hub.launches.dismiss(); hub.assistDismiss() }
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.graphicsLayer { alpha = 1f - 0.55f * touch }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StageIcon(l?.stage, a?.stage, small = true)
                Text(kicker(l, a), color = Palette.Text.copy(alpha = 0.8f), style = KickerText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                title.orEmpty(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Palette.Text,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten(),
            )
            val text = statusText(l, a, onPad = true)
            if (text.isNotBlank()) Text(
                text, color = Palette.Text.copy(alpha = 0.82f), fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.mayShorten(),
            )
        }
        FlowRow(
            Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { Actions(hub, l, a, onPad = true) }
    }
}

/**
 * The Starting card on the Samsung TV remote, which has a d-pad instead of a touchpad: one slim
 * row (poster, title, what's happening, Close) with its buttons under it only when there are any.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun StartingBar(hub: DeviceHub, modifier: Modifier = Modifier) {
    val s = startingNow(hub)
    AnimatedVisibility(s != null, modifier, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        // Keeps the last card while it animates away.
        var last by remember { mutableStateOf<Starting?>(null) }
        if (s != null) last = s
        val shown = s ?: last ?: return@AnimatedVisibility
        val l = shown.launch
        val a = shown.assist
        Column(
            Modifier.fillMaxWidth().clip(Corners.Large).background(Palette.Surface).padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val poster = l?.poster
                if (poster != null) {
                    PosterArt(poster, l.title, Modifier.size(width = 30.dp, height = 44.dp).clip(Corners.Tag).background(Palette.SurfaceHigh))
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        l?.title ?: a?.text ?: "", style = MaterialTheme.typography.titleSmall, color = Palette.Text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten(),
                    )
                    val text = statusText(l, a, onPad = false)
                    Text(text, color = Palette.TextDim, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.mayShorten())
                }
                StageIcon(l?.stage, a?.stage)
                AppIconButton(AppIcons.Close, "Close", size = 34.dp, iconSize = 18.dp, tint = Palette.TextDim) { hub.launches.dismiss(); hub.assistDismiss() }
            }
            if (hasActions(l, a)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Actions(hub, l, a, onPad = false)
                }
            }
        }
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

private fun hasActions(l: app.tvremote.devices.Launches.Launch?, a: SearchAssist?): Boolean = when {
    a != null -> a.stage != SearchAssist.Stage.OPENING && a.stage != SearchAssist.Stage.PRESSED &&
        (a.stage == SearchAssist.Stage.RESULT || a.stage == SearchAssist.Stage.WRONG || a.stage == SearchAssist.Stage.TYPED || a.typeOnTap || a.canNavigate)
    l == null || l.stage == Stage.PLAYING -> false
    l.stage == Stage.AUTO_PLAY || l.stage == Stage.TITLE_PAGE -> true
    else -> l.stage == Stage.NOT_OPENED && l.canOpenAgain
}

/** The one main button that fits, then any smaller ones (Open again, Search). */
@Composable
private fun Actions(hub: DeviceHub, l: app.tvremote.devices.Launches.Launch?, a: SearchAssist?, onPad: Boolean) {
    @Composable fun main(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) =
        AppButton(label, style = ButtonStyle.Primary, small = !onPad, pill = true, enabled = enabled, icon = icon, onClick = onClick)
    @Composable fun second(label: String, icon: ImageVector? = null, onClick: () -> Unit) =
        AppButton(label, style = ButtonStyle.Secondary, small = !onPad, pill = true, icon = icon, onClick = onClick)
    when {
        a != null -> when {
            a.stage == SearchAssist.Stage.RESULT -> {
                main("Press Play", AppIcons.PlayArrow) { Haptics.click(); hub.assistPlayResult() }
                second("Wrong title? Back") { hub.assistBackToResults() }
            }
            a.stage == SearchAssist.Stage.WRONG -> main("Back to results", AppIcons.ArrowBack) { hub.assistBackToResults() }
            a.stage == SearchAssist.Stage.OPENING || a.stage == SearchAssist.Stage.PRESSED -> Unit
            a.stage == SearchAssist.Stage.TYPED -> second("Done", AppIcons.CheckCircle) { hub.assistDismiss() }
            a.typeOnTap -> main("Type it", AppIcons.Search, enabled = a.stage != SearchAssist.Stage.NAVIGATING) { hub.assistTypeNow() }
            a.canNavigate -> main("Search for me", AppIcons.Search, enabled = a.stage != SearchAssist.Stage.NAVIGATING) { hub.assistGoToSearch() }
        }
        l == null || l.stage == Stage.PLAYING -> Unit
        l.stage == Stage.AUTO_PLAY -> second("Don't press Play", AppIcons.Close) { hub.launches.cancelAuto() }
        l.stage == Stage.TITLE_PAGE -> {
            main("Press Play", AppIcons.PlayArrow) { Haptics.click(); hub.launches.pressPlay() }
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
        when {
            done -> Icon(AppIcons.CheckCircle, null, tint = Palette.Green, modifier = Modifier.size(if (small) 14.dp else 20.dp))
            busy -> BusyDot(if (small) 8.dp else 10.dp)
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
