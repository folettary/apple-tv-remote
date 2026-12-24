package app.tvremote.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub

/** Lamplight in a room that just got its TV. */
private val Welcome = Color(0xFFFFB45E)

/** Where in the scene (0..1) each part happens: the room goes up, the TV comes down, the light comes on. */
private const val Built = 0.5f
private const val Hung = 0.72f

private fun part(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)

/** Drops and bounces twice, like something heavy put down. */
internal fun bounce(t: Float): Float = when {
    t < 0.5f -> 4f * t * t
    t < 0.8f -> 1f - (0.0225f - (t - 0.65f) * (t - 0.65f)) * 6f
    t < 1f -> 1f - (0.01f - (t - 0.9f) * (t - 0.9f)) * 5f
    else -> 1f
}

/** The new room's light: it catches, dips and stays on. */
internal fun lamp(t: Float): Float = when {
    t <= 0f -> 0f
    t < 0.2f -> t * 3.6f
    t < 0.36f -> 0.72f - (t - 0.2f) * 3.4f
    else -> 0.18f + 0.82f * Motion.Glide.transform((t - 0.36f) / 0.64f)
}

/**
 * Move-in day, at the end of adding a TV: your house with every room it has, and this one being
 * built into it. Its walls go up from the floor, the TV comes down into place, then its light comes
 * on. A room that was there already only gets the TV and its light. [news] false (looking at it
 * again): the finished house.
 */
@Composable
internal fun MoveIn(hub: DeviceHub, roomId: String, news: Boolean = true) {
    val rooms = remember(roomId) { hub.roomsIn(hub.houseOf(roomId)) }
    if (rooms.none { it.first == roomId }) { CaughtUpSeal(news); return }
    val fresh = remember(roomId) { hub.devicesIn(roomId).size <= 1 }
    MoveInScene(rooms, roomId, fresh, news)
}

@Composable
internal fun MoveInScene(rooms: List<Pair<String, String>>, roomId: String, fresh: Boolean, news: Boolean) {
    val motionOn = rememberMotionOn()
    val play = news && motionOn
    val first = if (fresh) 0f else Built
    val t = remember { Animatable(if (play) first else 1f) }
    LaunchedEffect(Unit) {
        if (!play) { if (news) Haptics.success(); return@LaunchedEffect }
        kotlinx.coroutines.delay(420) // after the step has slid in
        var was = first
        t.animateTo(1f, tween(((1f - first) * 3400).toInt(), easing = LinearEasing)) {
            fun passed(at: Float) = was < at && value >= at
            // Four courses of wall, the TV landing, and the light.
            if ((1..4).any { passed(Built * it / 4.2f) }) Haptics.click()
            if (passed(Built + (Hung - Built) * 0.5f)) Haptics.heavy()
            if (passed(Hung + 0.02f)) Haptics.powerOn()
            was = value
        }
    }
    val floors = floorsFor((rooms.size - 1).coerceAtLeast(1)).size
    val tall = 176 + floors * when (floors) { 1 -> 106; 2 -> 94; else -> 60 }
    val name = rooms.first { it.first == roomId }.second
    // A quiet summer night, whatever the date: only the lamp matters here.
    val night = remember { HouseMoment(java.time.LocalDate.of(2026, 6, 24).atTime(23, 0).atZone(java.time.ZoneId.systemDefault()), HouseLook.SUMMER) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(tall.dp).clip(Corners.Large).testTag("move-in").semantics { contentDescription = "$name, in your house" }) {
      val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat(); val px = LocalDensity.current.density
      // The street scene leaves room for a status bar above and buttons below; a card needs neither.
      val plan = remember(rooms, w, h, px) { housePlan(rooms, w, h + (128 - 24) * px, px, head = -78 * px) }
      fun lit() = lamp(part(t.value, Hung, 1f))
      HouseScenery(plan, night, { 8f }, { null }) { plan.rooms.map { r -> if (r.id == roomId) RoomLight(r, Welcome, lit()) else RoomLight(r, Color(0xFF8794C8), 0.22f) } }
      Canvas(Modifier.fillMaxSize()) {
        val u = density
        val here = plan.room(roomId) ?: return@Canvas
        val light = lit()
        plan.rooms.forEach { if (it.id != roomId) tvSet(it.tv, Color(0xFF8794C8), 0.12f) }
        val shape = Path().apply {
            if (here.attic) { moveTo(plan.atticTop.x, plan.atticTop.y); lineTo(plan.atticRight.x, plan.atticRight.y); lineTo(plan.atticLeft.x, plan.atticLeft.y); close() }
            else addRect(here.room)
        }
        clipPath(shape) {
            val hang = part(t.value, Built, Hung)
            if (hang > 0f) {
                val drop = (here.tv.bottom - here.room.top + 8 * u) * (1f - bounce(hang))
                tvSet(here.tv.translate(0f, -drop), Welcome, light)
            }
        }
        val up = part(t.value, 0f, Built).let { (it * 5).let { c -> kotlin.math.floor(c) + Motion.Glide.transform((c % 1f)) } / 5f }.coerceIn(0f, 1f)
        if (up < 1f) site(here.room, shape, up)
        // Lamplight spills out of the finished room.
        if (light > 0f) drawCircle(Brush.radialGradient(listOf(Welcome.copy(alpha = 0.1f * light), Color.Transparent), here.tv.center, size.width * 0.6f), size.width * 0.6f, here.tv.center)
    }
  }
}

/** The part of the room that isn't there yet: a dark gap with a chalk outline, and dust along the course being laid. */
private fun DrawScope.site(room: Rect, shape: Path, up: Float) {
    val u = density
    val y = room.bottom - room.height * up
    clipPath(shape) { clipRect(room.left, room.top, room.right, y) { drawRect(Color(0xFF0A0D1D), room.topLeft, room.size) } }
    clipRect(room.left - 2 * u, room.top - 2 * u, room.right + 2 * u, y) {
        drawPath(shape, Color.White.copy(alpha = 0.5f), style = Stroke(1.5f * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6 * u, 5 * u))))
    }
    if (up <= 0f) return
    clipPath(shape) {
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Welcome.copy(alpha = 0.55f)), y - 10 * u, y), Offset(room.left, y - 10 * u), Size(room.width, 10 * u))
        drawRect(Color(0xFFFFE2B8), Offset(room.left, y - u), Size(room.width, 2 * u))
        repeat(14) { i ->
            val k = (up * 5 + i * 0.37f) % 1f
            drawCircle(Color(0xFFFFE2B8).copy(alpha = 0.6f * (1 - k)), (1.6f - k) * u, Offset(room.left + room.width * ((i * 0.618f) % 1f), y - k * 16 * u))
        }
    }
}

/** A TV: dark, or showing [light]. */
private fun DrawScope.tvSet(r: Rect, light: Color, level: Float) {
    val u = density
    drawRoundRect(Color(0xFF05060B), r.topLeft, r.size, CornerRadius(3 * u))
    val screen = r.deflate(1.4f * u)
    drawRoundRect(
        Brush.verticalGradient(listOf(lerp(Color(0xFF161A2C), lerp(light, Color.White, 0.45f), level), lerp(Color(0xFF0C0E19), light, level)), screen.top, screen.bottom),
        screen.topLeft, screen.size, CornerRadius(2 * u),
    )
}
