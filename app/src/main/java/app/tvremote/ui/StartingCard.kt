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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.DeviceHub.SearchAssist
import app.tvremote.devices.Launches.Stage

/**
 * The Starting card at the top of the Remote tab after Play: what's happening on the TV, and
 * only the one button that fits (Press Play, Open again, Search, Try again). The search helper's
 * steps show here too, with the remote right below for picking a profile or a result.
 */
@Composable
fun StartingCard(hub: DeviceHub, modifier: Modifier = Modifier) {
    val launch by hub.launches.launch.collectAsState()
    val assist by hub.assist.collectAsState()
    val visible = launch != null || assist != null
    AnimatedVisibility(visible, modifier, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        val l = launch
        val a = assist
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Palette.Surface).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val poster = l?.poster
                if (poster != null) {
                    coil.compose.AsyncImage(
                        model = poster, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.size(width = 34.dp, height = 50.dp).clip(RoundedCornerShape(6.dp)).background(Palette.SurfaceHigh),
                    )
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        (l?.service ?: a?.service)?.let { if (a != null) "FIND IN ${it.uppercase()}" else it.uppercase() } ?: "",
                        color = Palette.TextDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
                    )
                    Text(
                        l?.title ?: a?.text ?: "", style = MaterialTheme.typography.titleSmall, color = Palette.Text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                StageIcon(l?.stage, a?.stage)
                IconButton(onClick = { hub.launches.dismiss(); hub.assistDismiss() }) {
                    Icon(Icons.Rounded.Close, "Close", tint = Palette.TextDim)
                }
            }

            val text = when {
                l?.stage == Stage.PLAYING -> "Playing"
                a != null -> assistText(a)
                else -> l?.status.orEmpty()
            }
            if (text.isNotBlank()) Text(text, color = if (l?.stage == Stage.PLAYING) Palette.Text else Palette.TextDim, fontSize = 14.sp)

            when {
                l?.stage == Stage.PLAYING -> Unit
                a != null -> AssistActions(hub, a)
                l == null -> Unit
                l.stage == Stage.AUTO_PLAY -> SecondaryButton("Don't press Play", Icons.Rounded.Close) { hub.launches.cancelAuto() }
                l.stage == Stage.TITLE_PAGE -> {
                    PrimaryButton("Press Play", Icons.Rounded.PlayArrow) { Haptics.click(); hub.launches.pressPlay() }
                    if (l.canOpenAgain || l.canSearch) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (l.canOpenAgain) SmallTextButton("Open again") { hub.launches.openAgain() }
                        if (l.canSearch) SmallTextButton("Search in ${l.service}") { hub.launches.startSearch() }
                    }
                }
                l.stage == Stage.NOT_OPENED && l.canOpenAgain -> PrimaryButton("Try again", Icons.Rounded.Refresh) { hub.launches.openAgain() }
                else -> Unit
            }
        }
    }
}

@Composable
private fun StageIcon(stage: Stage?, assist: SearchAssist.Stage?) {
    val busy = when {
        stage == Stage.PLAYING -> false
        assist != null -> assist == SearchAssist.Stage.NAVIGATING || assist == SearchAssist.Stage.OPENING || assist == SearchAssist.Stage.PRESSED
        else -> stage == Stage.STARTING || stage == Stage.WATCHING || stage == Stage.CHECKING
    }
    val done = stage == Stage.PLAYING || assist == SearchAssist.Stage.TYPED || assist == SearchAssist.Stage.RESULT
    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
        when {
            done -> Icon(Icons.Rounded.CheckCircle, null, tint = Palette.Green, modifier = Modifier.size(20.dp))
            busy -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Palette.Accent)
        }
    }
}

private fun assistText(s: SearchAssist): String = when (s.stage) {
    SearchAssist.Stage.WAITING -> if (s.typeOnTap) "Open Search in ${s.service} with the remote below (pick your profile first if it asks). Then tap Type it."
        else if (s.canNavigate) "If ${s.service} asks who's watching, pick your profile with the remote below. Then tap Search for me."
        else "Open Search in ${s.service} with the remote below. The title is typed in as soon as the search box opens."
    SearchAssist.Stage.NAVIGATING -> if (s.typeOnTap) "Typing…" else "Going to Search in ${s.service}…"
    SearchAssist.Stage.TYPED -> "Typed into ${s.service} search. Pick it from the results with the remote below."
    SearchAssist.Stage.NOT_FOUND -> "Couldn't find Search from here. Open it with the remote: the title gets typed as soon as the search box opens."
    SearchAssist.Stage.OPENING -> "Typed it. Opening the top result…"
    SearchAssist.Stage.RESULT -> "Opened the top result in ${s.service}. If it's ${s.text}, press Play."
    SearchAssist.Stage.PRESSED -> "Pressing Play…"
    SearchAssist.Stage.WRONG -> "That's ${s.playingInstead ?: "another title"}, not ${s.text}. Go back and pick it from the results."
}

@Composable
private fun AssistActions(hub: DeviceHub, s: SearchAssist) {
    when {
        s.stage == SearchAssist.Stage.RESULT -> {
            PrimaryButton("Press Play", Icons.Rounded.PlayArrow) { Haptics.click(); hub.assistPlayResult() }
            SmallTextButton("Wrong title? Back to results") { hub.assistBackToResults() }
        }
        s.stage == SearchAssist.Stage.WRONG -> PrimaryButton("Back to results", Icons.AutoMirrored.Rounded.ArrowBack) { hub.assistBackToResults() }
        s.stage == SearchAssist.Stage.OPENING || s.stage == SearchAssist.Stage.PRESSED -> Unit
        s.stage == SearchAssist.Stage.TYPED -> SecondaryButton("Done", Icons.Rounded.CheckCircle) { hub.assistDismiss() }
        s.typeOnTap -> PrimaryButton("Type it", Icons.Rounded.Search, enabled = s.stage != SearchAssist.Stage.NAVIGATING) { hub.assistTypeNow() }
        s.canNavigate -> PrimaryButton("Search for me", Icons.Rounded.Search, enabled = s.stage != SearchAssist.Stage.NAVIGATING) { hub.assistGoToSearch() }
    }
}

@Composable
private fun PrimaryButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    AppButton(
        onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = Palette.Text, contentColor = Palette.Background),
    ) {
        Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SecondaryButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    AppButton(
        onClick = onClick, modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = Palette.SurfaceHighest, contentColor = Palette.Text),
    ) {
        Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SmallTextButton(label: String, onClick: () -> Unit) {
    AppButton(label, style = ButtonStyle.Secondary, small = true, onClick = onClick)
}
