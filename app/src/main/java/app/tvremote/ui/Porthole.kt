package app.tvremote.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.delay

/** How long the room's name stands under the button after a tap, before the house's is back. */
private const val ROOM_NAME_MS = 1_900L

/**
 * The Remote's round button: tap it and the window opens until you're in the next room, hold it
 * (or tap the house's name under it) and the camera steps back to the house.
 */
@Composable
internal fun Porthole(house: HouseView) {
    val hub = house.hub
    RoomButton(
        hub, "porthole", says = { next -> if (next != null) "Switch to ${hub.roomName(next)}" else "Rooms" },
        onAll = { house.stepBack() }, onNext = { id, at, ring -> house.swap(id, at, ring) },
    )
}

/**
 * The same button on every other page, where it says which room Play goes to: tap for the next
 * room, whose name shows under it for a moment, hold for them all ([RoomDrawer]). The page stays.
 */
@Composable
internal fun PlayTargetButton(hub: DeviceHub, modifier: Modifier = Modifier) {
    val active by hub.activeTvId.collectAsState()
    var went by remember { mutableStateOf<String?>(null) }
    var taps by remember { mutableIntStateOf(0) }
    LaunchedEffect(taps) { if (went != null) { delay(ROOM_NAME_MS); went = null } }
    Box(modifier) {
        RoomButton(
            hub, "room-button", says = { playIn(hub.roomName(active)) }, instead = went,
            onAll = { Haptics.click(); RoomDrawer.open.value = true },
            onNext = { id, _, _ -> Haptics.click(); hub.switchTo(id); went = hub.roomName(id); taps++ },
        )
    }
}

/**
 * The round button at the top right of every page: a window into the next room at this house,
 * showing what's on there. Tap on to go around every room here; hold it, or tap the house's name
 * under it, to see them all. With only one room here a tap does that too.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RoomButton(
    hub: DeviceHub, tag: String, says: (next: String?) -> String, instead: String? = null,
    /** To the next room, from the button's middle, in the color of its light. */
    onAll: () -> Unit, onNext: (id: String, at: Offset, ring: Color) -> Unit,
) {
    val active by hub.activeTvId.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    val rooms by hub.glances.rooms.collectAsState()
    val next = remember(active, changes) { hub.nextRoom() }
    // What's on there, asked once as the page opens and as you change rooms.
    LaunchedEffect(next) { if (next != null) hub.glances.look(listOf(next)) }
    val g = next?.let { rooms[it] }
    val lit = g?.hasSomething == true || g?.music == true
    val light = glanceLight(g)
    val ring by animateColorAsState(if (lit) light else Color.White.copy(alpha = 0.16f), label = "window")
    var center by remember { mutableStateOf(Offset.Zero) }
    HouseUnder(hub, onClick = onAll, instead = instead) {
        Box(Modifier.size(40.dp).onGloballyPositioned { center = it.wholeInWindow().center }) {
            val p = rememberPress()
            Box(
                Modifier.press(p).size(40.dp).clip(CircleShape).background(Palette.SurfaceHigh).testTag(tag)
                    .combinedClickable(
                        p.source, indication = null, role = Role.Button,
                        onClickLabel = next?.let { "Switch to ${hub.roomName(it)}" }, onLongClickLabel = "All rooms", onLongClick = onAll,
                    ) { if (next != null) onNext(next, center, if (lit) light else Palette.TextDim) else onAll() }
                    .semantics { contentDescription = says(next) },
                contentAlignment = Alignment.Center,
            ) {
                if (lit) Box(Modifier.fillMaxSize().padding(2.dp).clip(CircleShape)) { TvFace(g) }
                else Icon(AppIcons.Tv, null, tint = Palette.Text, modifier = Modifier.size(20.dp))
                if (next != null) Box(Modifier.fillMaxSize().border(2.dp, ring, CircleShape))
            }
            ReachBadge(hub)
        }
    }
}

/** Pulling down here steps the camera back to the house. Sideways and taps still do what they did. */
internal fun Modifier.pullsBack(house: HouseView?): Modifier = if (house == null) this else composed {
    draggable(
        rememberDraggableState { dy -> if (dy > 0 || house.pulling) house.pull(dy) }, Orientation.Vertical,
        onDragStopped = { v -> house.letGo(v) },
    )
}

/** How long a finger rests on the handle before the picture comes off the pad: sooner than a held OK (the system's long press). */
private const val HANDLE_HOLD_MS = 350L

/**
 * The handle on the touchpad's picture: rest a finger on it and the picture comes off the pad
 * while the camera steps back, so you can set it down in another room without letting go. It sits
 * where you press Up, so until it's held it takes nothing: taps and swipes there are the TV's.
 */
@Composable
internal fun BoxScope.CarryHandle(house: HouseView) {
    val hub = house.hub
    val active by hub.activeTvId.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    val some = remember(active, changes) { hub.roomsIn(hub.houseOf(active)).size > 1 }
    if (!some) return
    var spot by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // It stretches while you hold, so you can see it's about to give.
    var held by remember { mutableStateOf(false) }
    val wide by animateDpAsState(if (held) 84.dp else 34.dp, tween(if (held) HANDLE_HOLD_MS.toInt() else 160), label = "handle")
    Box(
        Modifier.align(Alignment.TopCenter).size(width = 92.dp, height = 30.dp).testTag("carry-handle")
            .onGloballyPositioned { spot = it }
            .semantics { contentDescription = "Move to another room"; role = Role.Button; onClick { house.stepBack(); true } }
            .pointerInput(house) {
                val slop = 9.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // On the stage's own ground: the pad doesn't move under the finger.
                    fun onStage(p: Offset) = (spot?.wholeInWindow()?.topLeft ?: Offset.Zero) + p - house.origin
                    var at = down.position
                    held = true
                    try {
                        // Lifted, moved or joined by another finger before the hold is up: the pad's, untouched.
                        val left = withTimeoutOrNull(HANDLE_HOLD_MS) {
                            while (true) {
                                val e = awaitPointerEvent()
                                val c = e.changes.firstOrNull { it.id == down.id }
                                if (c == null || !c.pressed || e.changes.size > 1 || (c.position - down.position).getDistance() > slop) break
                                at = c.position
                            }
                        }
                        if (left != null) return@awaitEachGesture
                    } finally { held = false }
                    // Nothing to pick up: it stays the pad's, so a longer hold is still a held OK.
                    if (house.open || house.carrying != null || !house.lift(hub.activeTvId.value, onStage(at), whole = true)) return@awaitEachGesture
                    var far = 0f
                    var ended = false
                    try {
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            far = maxOf(far, (c.position - at).getDistance())
                            if (!c.pressed) { ended = !c.isConsumed; c.consume(); break }
                            c.consume()
                            house.follow(onStage(c.position))
                        }
                    } finally {
                        // Let go without going anywhere: back on the pad, whatever room it happened to be over.
                        house.letDown(cancelled = !ended || far <= slop, home = true)
                    }
                }
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(Modifier.padding(top = 9.dp).size(width = wide, height = 4.dp).clip(Corners.Pill).background(Color.White.copy(alpha = 0.5f)))
    }
}

