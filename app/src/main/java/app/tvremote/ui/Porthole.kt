package app.tvremote.ui

import androidx.compose.animation.animateColorAsState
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

/**
 * The Remote's round button: a window into the last room you were in, showing what's on there.
 * Tap it and the window opens until you're in that room; tap again to come back. Hold it (or tap
 * the house's name under it) for every room. With only one room here it opens the house.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun Porthole(house: HouseView) {
    val hub = house.hub
    val active by hub.activeTvId.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    val rooms by hub.glances.rooms.collectAsState()
    val other = remember(active, changes) { hub.otherRoom() }
    // What's on there, asked once as the remote opens and as you change rooms.
    LaunchedEffect(other) { if (other != null) hub.glances.look(listOf(other)) }
    val g = other?.let { rooms[it] }
    val lit = g?.hasSomething == true
    val light = glanceLight(g)
    val ring by animateColorAsState(if (lit) light else Color.White.copy(alpha = 0.16f), label = "window")
    var center by remember { mutableStateOf(Offset.Zero) }
    HouseUnder(hub, onClick = { house.stepBack() }) {
        Box(Modifier.size(40.dp).onGloballyPositioned { center = it.wholeInWindow().center }) {
            val p = rememberPress()
            Box(
                Modifier.press(p).size(40.dp).clip(CircleShape).background(Palette.SurfaceHigh).testTag("porthole")
                    .combinedClickable(
                        p.source, indication = null, role = Role.Button,
                        onLongClickLabel = "All rooms", onLongClick = { house.stepBack() },
                    ) { if (other != null) house.swap(other, center, if (lit) light else Palette.TextDim) else house.stepBack() }
                    .semantics { contentDescription = if (other != null) "Switch to ${hub.roomName(other)}" else "Rooms" },
                contentAlignment = Alignment.Center,
            ) {
                if (lit) Box(Modifier.fillMaxSize().padding(2.dp).clip(CircleShape)) { TvFace(g) }
                else Icon(AppIcons.Tv, null, tint = Palette.Text, modifier = Modifier.size(20.dp))
                if (other != null) Box(Modifier.fillMaxSize().border(2.dp, ring, CircleShape))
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

/**
 * The handle on the touchpad's picture: drag it and the picture comes off the pad while the
 * camera steps back, so you can set it down in another room without letting go. A tap shows the
 * house. Only this small spot is the handle; the rest of the pad is the TV's.
 */
@Composable
internal fun BoxScope.CarryHandle(house: HouseView) {
    val hub = house.hub
    val active by hub.activeTvId.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    val some = remember(active, changes) { hub.roomsIn(hub.houseOf(active)).size > 1 }
    if (!some) return
    var spot by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(
        Modifier.align(Alignment.TopCenter).size(width = 92.dp, height = 30.dp).testTag("carry-handle")
            .onGloballyPositioned { spot = it }
            .semantics { contentDescription = "Move to another room"; role = Role.Button; onClick { house.stepBack(); true } }
            .pointerInput(house) {
                val slop = 9.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    // On the stage's own ground: the pad doesn't move under the finger.
                    fun onStage(p: Offset) = (spot?.wholeInWindow()?.topLeft ?: Offset.Zero) + p - house.origin
                    var far = 0f
                    var ended = false
                    try {
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            far = maxOf(far, (c.position - down.position).getDistance())
                            if (!c.pressed) { ended = !c.isConsumed; c.consume(); break }
                            c.consume()
                            if (far > slop && house.carrying == null && !house.open) house.lift(hub.activeTvId.value, onStage(c.position), whole = true)
                            house.follow(onStage(c.position))
                        }
                    } finally {
                        if (house.carrying != null) house.letDown(cancelled = !ended, home = true)
                        else if (ended && far <= slop) house.stepBack()
                    }
                }
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(Modifier.padding(top = 9.dp).size(width = 34.dp, height = 4.dp).clip(Corners.Pill).background(Color.White.copy(alpha = 0.5f)))
    }
}

