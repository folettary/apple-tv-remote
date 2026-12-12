package app.tvremote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.atv.AtvButton
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.DeviceHub.SearchAssist.Stage

/**
 * Floats over whatever screen you're on after a show opens in an app that can't take links
 * (Netflix): says what's happening, has a small d-pad for the profile picker, and a
 * "Search for me" button that walks to Search and types the title.
 */
@Composable
fun SearchAssistSheet(hub: DeviceHub, modifier: Modifier = Modifier) {
    val a by hub.assist.collectAsState()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.runtime.LaunchedEffect(a != null) { if (a != null) focusManager.clearFocus(true) }
    BackHandler(enabled = a != null) { hub.assistDismiss() }
    AnimatedVisibility(a != null, modifier, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        val s = a ?: return@AnimatedVisibility
        Column(
            Modifier.padding(12.dp).fillMaxWidth().shadow(24.dp, RoundedCornerShape(26.dp))
                .clip(RoundedCornerShape(26.dp)).background(Palette.SurfaceHigh).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("FIND IN ${s.service.uppercase()}", color = Palette.TextDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                    Text(s.text, color = Palette.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                IconButton(onClick = { hub.assistDismiss() }) { Icon(Icons.Rounded.Close, "Close", tint = Palette.TextDim) }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                when (s.stage) {
                    Stage.NAVIGATING, Stage.OPENING, Stage.PRESSED -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Palette.Accent)
                    Stage.TYPED, Stage.RESULT -> Icon(Icons.Rounded.CheckCircle, null, tint = Palette.Green, modifier = Modifier.size(20.dp))
                    else -> Icon(Icons.Rounded.Search, null, tint = Palette.TextDim, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    when (s.stage) {
                        Stage.WAITING -> if (s.typeOnTap) "Open Search in ${s.service} with the arrows (pick your profile first if it asks). Then tap Type it."
                            else if (s.canNavigate) "If ${s.service} asks who's watching, pick your profile with the arrows. Then tap Search for me."
                            else "Open Search in ${s.service} with the arrows. The title is typed in as soon as the search box opens."
                        Stage.NAVIGATING -> if (s.typeOnTap) "Typing…" else "Going to Search in ${s.service}…"
                        Stage.TYPED -> "Typed into ${s.service} search. Pick it from the results on the TV."
                        Stage.NOT_FOUND -> "Couldn't find Search from here. Open it with the arrows: the title gets typed as soon as the search box opens."
                        Stage.OPENING -> "Typed it. Opening the top result…"
                        Stage.RESULT -> "Opened the top result in ${s.service}. If it's ${s.text}, press Play."
                        Stage.PRESSED -> "Pressing Play…"
                        Stage.WRONG -> "That's ${s.playingInstead ?: "another title"}, not ${s.text}. Go back and pick it from the results."
                    },
                    color = if (s.stage == Stage.TYPED || s.stage == Stage.RESULT || s.stage == Stage.WRONG) Palette.Text else Palette.TextDim,
                    fontSize = 14.sp,
                )
            }

            // Small d-pad for the profile picker and picking a result.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                RemoteButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", size = 44.dp) { hub.press(AtvButton.MENU) }
                RemoteButton(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Left", size = 44.dp) { hub.press(AtvButton.LEFT) }
                RemoteButton(Icons.Rounded.KeyboardArrowUp, "Up", size = 44.dp) { hub.press(AtvButton.UP) }
                RemoteButtonContent("OK", 52.dp, background = Palette.SurfaceHighest, onClick = { hub.press(AtvButton.SELECT) }) {
                    Text("OK", color = Palette.Text, fontWeight = FontWeight.SemiBold)
                }
                RemoteButton(Icons.Rounded.KeyboardArrowDown, "Down", size = 44.dp) { hub.press(AtvButton.DOWN) }
                RemoteButton(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Right", size = 44.dp) { hub.press(AtvButton.RIGHT) }
            }

            if (s.stage == Stage.RESULT) {
                AppButton(
                    onClick = { hub.assistPlayResult() },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Text, contentColor = Palette.Background),
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Press Play", fontWeight = FontWeight.SemiBold)
                }
                AppButton("Wrong title? Back to results", style = ButtonStyle.Secondary, small = true, onClick = { hub.assistBackToResults() })
            } else if (s.stage == Stage.WRONG) {
                AppButton(onClick = { hub.assistBackToResults() }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Palette.Text, contentColor = Palette.Background)) { Text("Back to results", fontWeight = FontWeight.SemiBold) }
            } else if (s.stage == Stage.OPENING || s.stage == Stage.PRESSED) {
                Unit
            } else if (s.stage == Stage.TYPED) {
                AppButton(onClick = { hub.assistDismiss() }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Palette.SurfaceHighest, contentColor = Palette.Text)) { Text("Done") }
            } else if (s.typeOnTap) {
                AppButton(
                    onClick = { hub.assistTypeNow() },
                    enabled = s.stage != Stage.NAVIGATING,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Text, contentColor = Palette.Background),
                ) {
                    Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Type it", fontWeight = FontWeight.SemiBold)
                }
            } else if (s.canNavigate) {
                AppButton(
                    onClick = { hub.assistGoToSearch() },
                    enabled = s.stage != Stage.NAVIGATING,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Text, contentColor = Palette.Background),
                ) {
                    Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Search for me", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
