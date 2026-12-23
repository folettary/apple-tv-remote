package app.tvremote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Every room, over the page you're browsing: held open from the round button ([PlayTargetButton]). */
object RoomDrawer {
    val open = mutableStateOf(false)
}

/** How long the drawer stays after a pick, to see the outline land on the room. */
private const val PICKED_MS = 520L

/** The keys on the lawn, as in the Remote's house. */
private val LawnKey = Color(0xFF232949)

/** What it says over the house: where Play goes, or whose house this is when that room isn't in it. */
internal fun roomDrawerWords(house: String, room: String?, rooms: Int, away: Boolean, reachable: Boolean): AskWords = AskWords(
    title = if (room != null) playIn(room) else house,
    line = when {
        rooms == 0 -> "No rooms here yet"
        away -> "Not on this Wi-Fi"
        !reachable -> "Can't reach your devices"
        room == null -> "Tap a room to play there"
        rooms == 1 -> "The only room here"
        else -> "Tap a room to change it"
    },
    primary = "", icon = null,
)

/** Over the browsing pages, under the questions the house asks ([HouseDrawerLayer]). */
@Composable
fun RoomDrawerLayer(hub: DeviceHub) {
    // Stays while it leaves.
    var shown by remember { mutableStateOf(false) }
    if (RoomDrawer.open.value && !shown) shown = true
    if (shown) RoomDrawerPage(hub) { shown = false }
}

/**
 * The house as a drawer: each room with what's on in it, the one Play goes to outlined. Tap another
 * and Play goes there; the page behind it stays where it was. On the lawn: your other houses, Add
 * a room, and Settings.
 */
@Composable
private fun RoomDrawerPage(hub: DeviceHub, onGone: () -> Unit) {
    val changes by hub.prefs.changes.collectAsState()
    val active by hub.activeTvId.collectAsState()
    val here by hub.hereHouse.collectAsState()
    val ready by hub.playReady.collectAsState()
    var shown by remember { mutableStateOf(hub.houseOf(active)) }
    val rooms = remember(changes, shown) { hub.roomsIn(shown) }
    val setUp = remember(changes, shown) { rooms.map { it.first }.filter { hub.devicesIn(it).isNotEmpty() }.toSet() }
    val others = remember(changes, shown) { hub.prefs.houses.filter { it.id != shown } }
    val away = hub.hasHouses && here != null && here != shown
    val glances = allGlances(hub)

    val scope = rememberCoroutineScope()
    val motionOn = rememberMotionOn()
    val u = LocalDensity.current.density
    val navBar = WindowInsets.navigationBars.getBottom(LocalDensity.current).toFloat()
    val status = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()

    val leaving = !RoomDrawer.open.value
    var picking by remember { mutableStateOf(false) }
    // 0: below the screen. 1: up.
    val rise = remember { Animatable(0f) }
    var drag by remember { mutableFloatStateOf(0f) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(leaving) {
        if (!leaving) {
            picking = false; drag = 0f
            keyboard?.hide(); focus.clearFocus()
            if (motionOn) rise.animateTo(1f, tween(440, easing = Motion.Glide)) else rise.snapTo(1f)
        } else {
            if (motionOn) rise.animateTo(0f, tween(DROP_MS, easing = FastOutLinearInEasing)) else rise.snapTo(0f)
            onGone()
        }
    }
    // How the other rooms are, now and then while you look. Another house's can't answer from here.
    LaunchedEffect(leaving, rooms, away) { if (!leaving && !away) while (true) { hub.glances.look(rooms.map { it.first }); delay(8_000) } }

    fun close() { RoomDrawer.open.value = false }
    BackHandler(enabled = !leaving) { close() }
    val live = !leaving && !picking

    fun pick(id: String) {
        if (!live || id !in setUp) return
        Haptics.click()
        if (id == active) return close()
        picking = true
        hub.switchTo(id)
        scope.launch { delay(PICKED_MS); close() }
    }

    val moment = rememberHouseMoment(hub.prefs.birthday.takeIf { changes >= 0 }, HouseLook.byId(hub.prefs.houseLook))
    val time = rememberHouseTime()
    val words = roomDrawerWords(hub.houseName(shown) ?: "Home", rooms.firstOrNull { it.first == active }?.second, rooms.size, away, ready != false)
    var wordsH by remember { mutableIntStateOf((96 * u).toInt()) }
    var footH by remember { mutableIntStateOf((86 * u + navBar).toInt()) }

    BoxWithConstraints(Modifier.fillMaxSize().testTag("room-drawer")) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val plan = remember(rooms, w, h, status, wordsH, footH, u) { askPlan(rooms, w, h, status, wordsH.toFloat(), footH.toFloat(), u) }
        fun top() = h - plan.height + (1f - rise.value) * plan.height + drag

        // The page behind it, dimmed. A tap there puts the drawer away.
        Box(
            Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = 0.66f * rise.value.coerceIn(0f, 1f))) }
                .clickable(remember { MutableInteractionSource() }, null, enabled = !leaving) { close() }
                .clearAndSetSemantics { },
        )
        Box(Modifier.fillMaxSize().clearAndSetSemantics { }.graphicsLayer { shape = StageShape(top(), 30 * u); clip = true }.background(Night)) {
            Box(Modifier.fillMaxSize().graphicsLayer { translationY = top() }) {
                HouseRooms(Guard.Kind.PLAY, plan.house, glances, setUp, active, moment, time, null, null, { 0f }, { 1f })
            }
        }
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height((plan.height / u).dp)
                .graphicsLayer { translationY = top() - (h - plan.height) }
                .semantics { paneTitle = words.title }
                .draggable(
                    rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) }, Orientation.Vertical, enabled = live,
                    onDragStopped = { v ->
                        if (drag > 110 * u || v > 900 * u) close()
                        else Animatable(drag).animateTo(0f, Motion.bouncy()) { drag = value.coerceAtLeast(0f) }
                    },
                )
                .pointerInput(plan, live, active, setUp) { detectTapGestures { at -> plan.house.at(at)?.let { pick(it.id) } } },
        ) {
            for (r in plan.house.rooms) RoomNode(r, glanceWords(glances[r.id], r.id in setUp), r.id == active, r.id in setUp) { pick(r.id) }
            Box(Modifier.align(Alignment.TopCenter).padding(top = 11.dp).size(36.dp, 4.dp).clip(Corners.Pill).background(Color.White.copy(alpha = 0.28f)))
            DrawerWords(words, Modifier.align(Alignment.TopCenter).onSizeChanged { if (it.height > wordsH) wordsH = it.height })
            AppIconButton(AppIcons.Close, "Close", Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 14.dp), size = 40.dp, iconSize = 20.dp, background = Color(0x59081028)) { close() }
            // One row, in the middle while it fits; more houses or large text scroll sideways.
            BoxWithConstraints(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { if (it.height > footH) footH = it.height }.padding(top = 20.dp).navigationBarsPadding().padding(bottom = 14.dp)) {
                val wide = maxWidth
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).widthIn(min = wide).padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
                ) {
                    others.forEach { o -> LawnButton(o.name, AppIcons.Home, live) { shown = o.id } }
                    // Beside other houses these are the round keys they are in the Remote's house, or they'd run off a phone's edge.
                    @Composable fun key(label: String, icon: ImageVector, onClick: () -> Unit) =
                        if (others.isEmpty()) LawnButton(label, icon, live, onClick)
                        else AppIconButton(icon, label, size = 48.dp, iconSize = 21.dp, background = LawnKey, enabled = live) { onClick() }
                    key("Add a room", AppIcons.Add) { close(); AddTv.open(hub) }
                    key("Settings", AppIcons.Settings) { close(); OpenSettings.request.value = true }
                }
            }
        }
    }
}

@Composable
private fun LawnButton(label: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) = AppButton(
    onClick, Modifier.heightIn(min = 48.dp), enabled = enabled, small = true,
    colors = ButtonDefaults.buttonColors(containerColor = LawnKey, contentColor = Palette.Text),
) {
    Icon(icon, null, Modifier.size(17.dp))
    Text(label, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 7.dp))
}
