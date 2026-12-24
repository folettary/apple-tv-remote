package app.tvremote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub
import java.time.Month
import java.time.MonthDay
import java.time.format.TextStyle
import java.util.Locale

/** Settings, Seasons and holidays: follow the calendar or keep one look, see it, and set a birthday. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HouseLookPage(hub: DeviceHub, onBack: () -> Unit) {
    val prefs = hub.prefs
    val changes by prefs.changes.collectAsState()
    val held = HouseLook.byId(prefs.houseLook).takeIf { changes >= 0 }
    val birthday = prefs.birthday
    var asking by rememberSaveable { mutableStateOf(false) }
    Leaving(asking) { BirthdayDialog(birthday, onDismiss = { asking = false }) { prefs.birthday = it; asking = false } }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton(Modifier.padding(end = 12.dp), onClick = onBack)
            Text("Seasons and holidays", style = PageTitle, modifier = Modifier.padding(bottom = 4.dp))
        }
        LookPreview(hub, rememberHouseMoment(birthday, held))
        Label("LOOK")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppChip("Follow the calendar", held == null) { prefs.houseLook = null }
            HouseLook.entries.forEach { l -> AppChip(l.label, held == l) { prefs.houseLook = l.id } }
        }
        Text(
            if (held == null) "The house changes with the date. The light outside always follows the clock." else "${held.label} stays until you pick Follow the calendar.",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, modifier = Modifier.padding(horizontal = 4.dp),
        )
        Label("BIRTHDAY")
        Group(padded = true) {
            Text(if (birthday == null) "Set a date and the house gets a cake and balloons that day." else birthdayWords(birthday), style = MaterialTheme.typography.bodyMedium, color = if (birthday == null) Palette.TextDim else Palette.Text)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(if (birthday == null) "Set birthday" else "Change", small = true) { asking = true }
                if (birthday != null) AppButton("Remove", small = true, style = ButtonStyle.Quiet) { prefs.birthday = null }
            }
        }
        Spacer(Modifier.height(28.dp + LocalUnderBar.current))
    }
}

private fun birthdayWords(d: MonthDay) = "${d.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${d.dayOfMonth}"

/** Your own house in the chosen look, at this hour. */
@Composable
private fun LookPreview(hub: DeviceHub, moment: HouseMoment) {
    val rooms = remember { hub.roomsIn(hub.houseOf(hub.activeTvId.value)) }
    val time = rememberHouseTime()
    // The whole house in a shorter picture: drawn smaller, and with less sky since no words hang in it.
    val d = LocalDensity.current
    Box(Modifier.fillMaxWidth().height(380.dp).clip(Corners.Large).testTag("look-preview").semantics { contentDescription = "Your house, ${moment.look.label}" }) {
        CompositionLocalProvider(LocalDensity provides Density(d.density * 0.72f, d.fontScale)) { BoxWithConstraints(Modifier.fillMaxSize()) {
            val u = LocalDensity.current.density
            val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
            val plan = remember(rooms, w, h, u) { housePlan(rooms, w, h, u, head = -58 * u) }
            HouseScenery(plan, moment, { time.floatValue }, { Lawn(20f, size.width / density - 20) }) { plan.rooms.map { RoomLight(it, Color(0xFF8794C8), 0f) } }
            Box(Modifier.fillMaxSize().drawBehind { plan.rooms.forEach { drawRect(Color(0xFF0C0D15), it.tv.topLeft, it.tv.size) } })
        } }
    }
}

/** The day picked, or null while it isn't one (nothing chosen yet, or June 31). */
internal fun birthdayOf(month: Int, day: String): MonthDay? = day.toIntOrNull()?.let { n -> runCatching { MonthDay.of(month, n) }.getOrNull() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BirthdayFields(month: Int, day: String, onMonth: (Int) -> Unit, onDay: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Month.entries.forEach { m -> AppChip(m.getDisplayName(TextStyle.SHORT, Locale.getDefault()), month == m.value, compact = true) { onMonth(m.value) } }
        }
        AppTextField(day, { t -> onDay(t.filter(Char::isDigit).take(2)) }, label = "Day", placeholder = "e.g. 12", keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
    }
}

@Composable
private fun BirthdayDialog(was: MonthDay?, onDismiss: () -> Unit, onPick: (MonthDay) -> Unit) {
    var month by rememberSaveable { mutableStateOf(was?.monthValue ?: 0) }
    var day by rememberSaveable { mutableStateOf(was?.dayOfMonth?.toString().orEmpty()) }
    val picked = birthdayOf(month, day)
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("Birthday") },
        text = { BirthdayFields(month, day, onMonth = { month = it }, onDay = { day = it }) },
        confirmButton = { AppButton(style = ButtonStyle.Primary, enabled = picked != null, onClick = { picked?.let(onPick) }) { Text("Save") } },
        dismissButton = { AppButton(style = ButtonStyle.Quiet, onClick = onDismiss) { Text("Cancel") } },
    )
}
