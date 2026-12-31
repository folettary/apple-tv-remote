package app.tvremote.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** How far from the listed day you can go: three days each way, so every weekday is there once. */
private const val DayReach = 3
private const val DayMinutes = 24 * 60

/** The clock's steps, in minutes. */
private const val MinuteStep = 5

/** A day and clock time as minutes from midnight of the listed day. [hour] is 0 for 12. */
internal fun streamMinutesOf(dayOffset: Int, hour: Int, minute: Int, pm: Boolean): Int =
    dayOffset * DayMinutes + (hour + if (pm) 12 else 0) * 60 + minute

/** [minutes] from midnight of [listed], as "Sun 5 PM" or "Sun 5:30 PM". */
internal fun streamTimeLabel(listed: LocalDate, minutes: Int): String {
    val at = listed.atStartOfDay().plusMinutes(minutes.toLong())
    return at.format(DateTimeFormatter.ofPattern(if (at.minute == 0) "EEE h a" else "EEE h:mm a"))
}

/**
 * When a show's new episodes are out: Automatic, or any day and time, on wheels. [pick] and what
 * [onPick] gets are minutes from midnight of the day the episodes are listed ([listed]), null for
 * Automatic. The wheels start at your time, else at [now] (the time in use).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StreamTimePicker(appName: String, listed: LocalDate, now: Int, pick: Int?, onPick: (Int?) -> Unit) {
    val start = remember { (pick ?: now).coerceIn(-DayReach * DayMinutes, (DayReach + 1) * DayMinutes - 1) }
    val clock = remember { LocalTime.MIDNIGHT.plusMinutes(Math.floorMod(start, DayMinutes).toLong()) }
    var day by remember { mutableStateOf(Math.floorDiv(start, DayMinutes)) }
    var hour by remember { mutableStateOf(clock.hour % 12) }
    var minute by remember { mutableStateOf(clock.minute / MinuteStep * MinuteStep) }
    var pm by remember { mutableStateOf(clock.hour >= 12) }
    fun set() = onPick(streamMinutesOf(day, hour, minute, pm))

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Automatic is $appName's usual time.", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice("Automatic", pick == null) { onPick(null) }
            Choice(streamTimeLabel(listed, streamMinutesOf(day, hour, minute, pm)), pick != null) { set() }
        }
        val row = with(LocalDensity.current) { 40.sp.toDp() }
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().height(row).clip(Corners.Control).background(Palette.SurfaceHighest))
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).alpha(if (pick == null) 0.6f else 1f)) {
                val days = remember(listed) { (-DayReach..DayReach).map { listed.plusDays(it.toLong()).format(DateTimeFormatter.ofPattern("EEE")) } }
                Wheel("Day", days, day + DayReach, row, Modifier.weight(1.3f)) { day = it - DayReach; set() }
                Wheel("Hour", remember { (0..11).map { if (it == 0) "12" else "$it" } }, hour, row, Modifier.weight(1f), loops = true) { hour = it; set() }
                Wheel("Minute", remember { (0 until 60 step MinuteStep).map { "%02d".format(it) } }, minute / MinuteStep, row, Modifier.weight(1f), loops = true) { minute = it * MinuteStep; set() }
                Wheel("AM or PM", remember { listOf("AM", "PM") }, if (pm) 1 else 0, row, Modifier.weight(1.1f)) { pm = it == 1; set() }
            }
        }
    }
}

@Composable
private fun Choice(label: String, chosen: Boolean, onClick: () -> Unit) = Text(
    label,
    color = if (chosen) Palette.Background else Palette.Text,
    fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
    style = MaterialTheme.typography.bodyMedium,
    modifier = Modifier.background(if (chosen) Palette.Text else Palette.SurfaceHighest, Corners.Control)
        .tactile(Corners.Control, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
)

/**
 * One column you spin: the value in the middle is the one picked, and tapping a value brings it
 * there. [start] is only where it opens. [loops]: goes round and round, as hours do.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Wheel(
    name: String, values: List<String>, start: Int, row: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier, loops: Boolean = false, onPick: (Int) -> Unit,
) {
    val rounds = if (loops) 200 else 1
    val list = rememberLazyListState(rounds / 2 * values.size + start)
    val rowPx = with(LocalDensity.current) { row.toPx() }
    val middle by remember(rowPx) { derivedStateOf { list.firstVisibleItemIndex + if (list.firstVisibleItemScrollOffset > rowPx / 2) 1 else 0 } }
    val picked by rememberUpdatedState(onPick)
    val scope = rememberCoroutineScope()
    LaunchedEffect(list, rowPx) {
        snapshotFlow { middle }.drop(1).collect { Haptics.tick(); picked(it % values.size) }
    }
    LazyColumn(
        modifier.height(row * 3).testTag("wheel:$name")
            .semantics { contentDescription = name; stateDescription = values[middle % values.size] },
        state = list,
        contentPadding = PaddingValues(vertical = row),
        flingBehavior = rememberSnapFlingBehavior(list, SnapPosition.Start),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(rounds * values.size) { i ->
            val on = i == middle
            Box(
                Modifier.fillMaxWidth().height(row).clickable(remember { MutableInteractionSource() }, indication = null) {
                    // The one already in the middle: takes the time as it stands.
                    if (i == middle) picked(i % values.size) else scope.launch { list.animateScrollToItem(i) }
                },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    values[i % values.size], maxLines = 1, softWrap = false,
                    color = if (on) Palette.Text else Palette.TextDim.copy(alpha = 0.6f),
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}
