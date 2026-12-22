package app.tvremote

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.tvremote.ui.cameraAt
import app.tvremote.ui.floorsFor
import app.tvremote.ui.housePlan
import app.tvremote.ui.playIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The drawn house holds any number of rooms on any phone, each big enough to see and to touch. */
class HousePlanTest {
    private val names = listOf("Living Room", "Bedroom", "Office", "Upstairs", "Kitchen", "Guest Room", "Den", "Basement", "Patio", "Gym", "Studio", "Playroom")
    private fun rooms(n: Int) = names.take(n).mapIndexed { i, s -> "r$i" to s }

    @Test fun everyRoomFitsOnEveryPhone() {
        for ((w, h) in listOf(360f to 640f, 360f to 732f, 393f to 805f, 411f to 860f)) for (n in 1..12) {
            val at = "$n rooms on $w x $h"
            val p = housePlan(rooms(n), w, h, 1f, head = 24f)
            assertEquals(at, n, p.rooms.size)
            assertTrue("$at: the roof clears the title", p.ridge.y >= 24f + 90f)
            assertTrue("$at: the ground leaves room for the buttons", p.ground <= h - 110f)
            for (r in p.rooms) {
                assertTrue("$at: ${r.name} on screen ${r.room}", r.room.left >= 0 && r.room.right <= w && r.room.top > 0 && r.room.bottom <= p.ground)
                assertTrue("$at: ${r.name}'s TV inside ${r.room} ${r.tv}", r.tv.left >= r.room.left && r.tv.right <= r.room.right && r.tv.top >= r.room.top && r.tv.bottom <= r.room.bottom)
                assertTrue("$at: ${r.name} has words ${r.label}", r.label.width >= (if (n <= 7) 56f else 40f))
                assertTrue("$at: ${r.name}'s words clear its TV", !r.label.overlaps(r.tv))
                assertEquals("$at: a tap on ${r.name}'s TV finds it", r.id, p.at(r.tv.center)?.id)
                if (n <= 7) assertTrue("$at: ${r.name} is big enough to touch ${r.room}", r.room.width >= 48 && r.room.height >= 48)
            }
            for (a in p.rooms) for (b in p.rooms) if (a !== b && !a.attic && !b.attic) assertTrue("$at: ${a.name} and ${b.name} overlap", !a.room.overlaps(b.room))
        }
    }

    @Test fun roomsGoWhereTheyBelong() {
        val p = housePlan(rooms(4), 411f, 812f, 1f)
        assertEquals("Upstairs is under the roof", "Upstairs", p.rooms.single { it.attic }.name)
        assertEquals("The living room has the ground floor", "Living Room", p.rooms.maxBy { it.room.bottom }.name)
        assertEquals("On its own", p.rooms.maxOf { it.room.width }, p.rooms.maxBy { it.room.bottom }.room.width)
        assertEquals(listOf(listOf(1), listOf(1, 1), listOf(1, 2), listOf(2, 2), listOf(1, 2, 2)), (1..5).map { floorsFor(it) })
        assertNull("Beside the roof is sky", p.at(Offset(30f, p.ridge.y + 20f)))
    }

    @Test fun theCameraStartsAtThePadAndEndsAtTheTv() {
        val pad = Rect(20f, 200f, 391f, 600f)
        val tv = Rect(150f, 480f, 270f, 550f)
        val near = cameraAt(0f, pad, tv)
        assertEquals(pad.width, near.width, 0.5f); assertEquals(pad.height, near.height, 0.5f); assertEquals(pad.center.x, near.center.x, 0.5f)
        val far = cameraAt(1f, pad, tv)
        assertEquals(1f, far.scale, 0.001f); assertEquals(tv.height, far.height, 0.5f); assertEquals(tv.center.y, far.center.y, 0.5f)
        assertTrue("Always stepping back", (0..19).all { cameraAt(it / 20f, pad, tv).scale > cameraAt((it + 1) / 20f, pad, tv).scale })
    }

    @Test fun wordsReadRight() {
        assertEquals("Play in Bedroom", playIn("Bedroom"))
        assertEquals("Play upstairs", playIn("Upstairs"))
    }
}
