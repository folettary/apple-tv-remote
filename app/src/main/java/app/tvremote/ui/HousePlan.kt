package app.tvremote.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.ceil

/** What stands in a room beside its TV, guessed from the room's name. */
internal enum class Furniture { SOFA, BED, DESK }

/** One room of the drawn house. All in the stage's own pixels. */
internal class PlacedRoom(val id: String, val name: String, val attic: Boolean, val room: Rect, val tv: Rect, val label: Rect, val furniture: Furniture)

/**
 * Where everything in the house goes, for any number of rooms and any phone: the ground floor
 * first, one or two rooms to a floor, and the topmost room under the roof. With one room the attic
 * stays empty.
 */
internal class HousePlan(
    val rooms: List<PlacedRoom>,
    /** Outer walls, roof line to ground. */
    val walls: Rect,
    val ridge: Offset,
    /** The attic's own triangle: its top, and its floor's two ends. */
    val atticTop: Offset, val atticLeft: Offset, val atticRight: Offset,
    val ground: Float,
    /** The bottom of the status bar; the title hangs under it. */
    val head: Float,
) {
    fun room(id: String?) = rooms.firstOrNull { it.id == id }

    /** The room under a point, the attic only inside its slopes. */
    fun at(p: Offset): PlacedRoom? = rooms.firstOrNull { r ->
        if (!r.attic) r.room.contains(p)
        else {
            val k = (p.y - atticTop.y) / (atticLeft.y - atticTop.y)
            k in 0f..1f && p.x > atticTop.x + (atticLeft.x - atticTop.x) * k && p.x < atticTop.x + (atticRight.x - atticTop.x) * k
        }
    }
}

/** How high up a room belongs: cellar, living rooms, everything else, bedrooms, "Upstairs", the attic. */
internal fun roomHeight(name: String): Int {
    val n = name.lowercase()
    fun has(vararg w: String) = w.any { it in n }
    return when {
        has("basement", "cellar", "garage") -> 0
        has("downstairs") -> 1
        has("attic", "loft") -> 6
        has("upstairs", "bonus") -> 5
        has("living", "family", "kitchen", "den", "great room") -> 1
        has("bed", "nursery", "guest", "kid") -> 4
        else -> 3
    }
}

/** How many rooms on each floor, ground floor first, for the rooms that aren't under the roof. */
internal fun floorsFor(n: Int): List<Int> {
    if (n <= 1) return listOf(1)
    if (n == 2) return listOf(1, 1)
    val floors = minOf(4, ceil(n / 2f).toInt())
    // The ground floor has the fewest, so the main room is the big one.
    return List(floors) { i -> n / floors + if (i >= floors - n % floors) 1 else 0 }
}

/** [width] by [height] is the stage over the phone's own buttons, [head] the status bar at its top; [dp] is one dp in pixels. */
internal fun housePlan(rooms: List<Pair<String, String>>, width: Float, height: Float, dp: Float, head: Float = 0f): HousePlan {
    val sorted = rooms.sortedBy { roomHeight(it.second) } // stable: rooms alike keep your order
    val attic = sorted.lastOrNull().takeIf { sorted.size > 1 }
    val rest = if (attic != null) sorted.dropLast(1) else sorted
    val floors = floorsFor(rest.size)
    val ground = height - 128 * dp
    val top = head + 100 * dp
    val all = ground - top
    val roofH = (all * 0.44f).coerceIn(120 * dp, 214 * dp)
    val gap = 4 * dp
    val slab = 8 * dp
    val floorH = ((all - roofH - slab) / floors.size - gap).coerceIn(40 * dp, 146 * dp)
    val left = 24 * dp
    val right = width - 24 * dp
    val wallTop = ground - slab - floors.size * (floorH + gap)
    val out = mutableListOf<PlacedRoom>()
    var next = 0
    floors.forEachIndexed { f, n ->
        val bottom = ground - slab - f * (floorH + gap)
        val w = (right - left - gap * (n - 1)) / n
        repeat(n) { i ->
            val (id, name) = rest.getOrNull(next++) ?: return@repeat
            val r = Rect(left + i * (w + gap), bottom - floorH, left + i * (w + gap) + w, bottom)
            val words = 34 * dp
            val tv: Rect
            val label: Rect
            if (n == 1 && floorH >= 100 * dp) {
                // A room to itself: the TV in the middle (or as near as its name in the corner allows).
                val h = (floorH - 18 * dp - 44 * dp).coerceAtMost(84 * dp)
                val tw = h * 1.74f
                tv = Rect(Offset(maxOf(r.center.x - tw / 2, r.left + 112 * dp), r.top + 18 * dp), androidx.compose.ui.geometry.Size(tw, h))
                label = Rect(r.left + 10 * dp, r.top + 8 * dp, tv.left - 6 * dp, r.top + 8 * dp + words)
            } else if (floorH < 80 * dp) {
                // Many floors: the words on the left, the TV beside them.
                val h = minOf(floorH - 14 * dp, (w * 0.34f) / 1.74f)
                val tw = h * 1.74f
                tv = Rect(Offset(r.right - 8 * dp - tw, r.top + 5 * dp), androidx.compose.ui.geometry.Size(tw, h))
                label = Rect(r.left + 6 * dp, r.top + 5 * dp, tv.left - 4 * dp, r.top + 5 * dp + words)
            } else {
                val h = minOf(floorH - words - 6 * dp - (if (floorH >= 100 * dp) 28 * dp else 4 * dp), (w - 28 * dp) / 1.74f).coerceAtLeast(10 * dp)
                val tw = h * 1.74f
                tv = Rect(Offset(r.center.x - tw / 2, r.top + words + 6 * dp), androidx.compose.ui.geometry.Size(tw, h))
                label = Rect(r.left + 8 * dp, r.top + 6 * dp, r.right - 6 * dp, r.top + 6 * dp + words)
            }
            out += PlacedRoom(id, name, false, r, tv, label, furnitureFor(name))
        }
    }
    val ridge = Offset(width / 2, wallTop - roofH)
    val aTop = Offset(width / 2, ridge.y + 20 * dp)
    val floor = wallTop - gap
    val half = width / 2 - 48 * dp
    if (attic != null) {
        val h = ((floor - aTop.y) * 0.31f).coerceAtLeast(24 * dp)
        val tw = h * 1.74f
        val tv = Rect(Offset(width / 2 - tw / 2, floor - 20 * dp - h), androidx.compose.ui.geometry.Size(tw, h))
        val lTop = tv.top - 36 * dp
        // As wide as the slopes leave at the label's second line.
        val lw = ((lTop + 14 * dp - aTop.y) / (floor - aTop.y) * half * 2 - 6 * dp).coerceAtLeast(60 * dp)
        out += PlacedRoom(
            attic.first, attic.second, true, Rect(width / 2 - half, aTop.y, width / 2 + half, floor), tv,
            Rect(width / 2 - lw / 2, lTop, width / 2 + lw / 2, lTop + 34 * dp), furnitureFor(attic.second),
        )
    }
    return HousePlan(out, Rect(16 * dp, wallTop - gap, width - 16 * dp, ground), ridge, aTop, Offset(width / 2 - half, floor), Offset(width / 2 + half, floor), ground, head)
}

private fun furnitureFor(name: String): Furniture {
    val n = name.lowercase()
    return when {
        listOf("office", "study", "desk", "work").any { it in n } -> Furniture.DESK
        listOf("bed", "guest", "kid", "nursery").any { it in n } -> Furniture.BED
        else -> Furniture.SOFA
    }
}

/** "Play in Bedroom", but "Play upstairs". */
internal fun playIn(room: String): String = when (room.trim().lowercase()) {
    "upstairs", "downstairs", "outside", "outdoors" -> "Play ${room.trim().lowercase()}"
    else -> "Play in $room"
}
