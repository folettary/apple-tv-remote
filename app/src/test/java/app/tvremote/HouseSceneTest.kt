package app.tvremote

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.tvremote.ui.HouseLook
import app.tvremote.ui.HouseMoment
import app.tvremote.ui.HousePace
import app.tvremote.ui.HouseStudio
import app.tvremote.ui.Lawn
import app.tvremote.ui.RoomLight
import app.tvremote.ui.drawDecorations
import app.tvremote.ui.drawHouse
import app.tvremote.ui.drawSurroundings
import app.tvremote.ui.housePlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Draws the house in every look, by day and by night. Pictures go to build/house-looks. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class HouseSceneTest {
    private val names = listOf("a" to "Living Room", "b" to "Office", "c" to "Bedroom", "d" to "Upstairs", "e" to "Guest", "f" to "Den", "g" to "Garage")
    private fun at(date: LocalDate, hour: Int, look: HouseLook) = HouseMoment(date.atTime(hour, 0).atZone(ZoneId.of("America/Los_Angeles")), look)
    private fun date(l: HouseLook) = when (l) { HouseLook.SPRING, HouseLook.EASTER, HouseLook.ST_PATRICK -> LocalDate.of(2027, 4, 5); HouseLook.SUMMER, HouseLook.JULY_4, HouseLook.BIRTHDAY -> LocalDate.of(2027, 7, 4); HouseLook.FALL, HouseLook.HALLOWEEN, HouseLook.THANKSGIVING -> LocalDate.of(2027, 10, 31); else -> LocalDate.of(2026, 12, 31) }

    private fun draw(m: HouseMoment, rooms: Int = 4, w: Int = 411, h: Int = 860, u: Float = 1f, s: Float = 11f, lawn: Lawn? = Lawn(132f, 232f), decorated: Boolean = true): Bitmap {
        val image = ImageBitmap((w * u).toInt(), (h * u).toInt())
        CanvasDrawScope().draw(Density(u), LayoutDirection.Ltr, Canvas(image), Size(w * u, h * u)) {
            val plan = housePlan(names.take(rooms), size.width, size.height, u, 32 * u)
            val paints = HouseStudio.paint(plan, m, u)
            drawSurroundings(paints, m, s)
            drawHouse(paints, plan.rooms.mapIndexed { i, r -> RoomLight(r, Color(0xFF4FA3C7), if (i % 2 == 0) 1f else 0f) }, m)
            if (decorated) drawDecorations(paints, m, s, lawn)
        }
        return image.asAndroidBitmap()
    }

    private fun save(name: String, all: List<Bitmap>) {
        val sheet = Bitmap.createBitmap(all.sumOf { it.width }, all.maxOf { it.height }, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(sheet); var x = 0f
        all.forEach { c.drawBitmap(it, x, 0f, null); x += it.width }
        File("build/house-looks").apply { mkdirs() }.resolve("$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun everyLookByDayAndNight() {
        for ((n, part) in HouseLook.entries.chunked(5).withIndex()) {
            save("day-$n", part.map { draw(at(date(it), 10, it)) })
            save("night-$n", part.map { draw(at(date(it), 21, it)) })
        }
        save("hours", listOf(6, 7, 9, 12, 16, 17, 18).map { draw(at(LocalDate.of(2026, 12, 22), it, HouseLook.CHRISTMAS)) })
    }

    /** One room to seven, small phones and big ones. */
    @Test fun anyHouse() {
        for (look in listOf(HouseLook.CHRISTMAS, HouseLook.HALLOWEEN)) save("houses-${look.id}", (1..7).map { draw(at(date(look), 20, look), rooms = it, w = 360, h = 700, lawn = if (it % 2 == 0) null else Lawn(132f, 186f)) })
    }

    /** A lit room means a TV that's on: no look may draw in a room, but for the tree at Christmas and the wreath under the roof. */
    @Test fun nothingIsDrawnInTheRooms() {
        val plan = housePlan(names.take(4), 411f, 860f, 1f, 32f)
        for (look in HouseLook.entries) for (s in listOf(8f, 21.7f, 40.3f)) for (hour in listOf(10, 21)) {
            val m = at(date(look), hour, look)
            val plain = draw(m, s = s, decorated = false); val dressed = draw(m, s = s)
            for (r in plan.rooms.filter { !it.attic }) {
                var changed = 0
                for (y in r.room.top.toInt() + 2 until r.room.bottom.toInt() - 2 step 3) for (x in r.room.left.toInt() + 2 until r.room.right.toInt() - 2 step 3) {
                    if (look == HouseLook.CHRISTMAS && r.name == "Living Room" && x > r.tv.right) continue
                    if (look == HouseLook.HALLOWEEN && x > r.room.right - 14) continue // a spider on the wall
                    if (y < r.room.top + 16) continue // the last bulb's glow, on the ceiling
                    if (plain.getPixel(x, y) != dressed.getPixel(x, y)) changed++
                }
                assertEquals("${look.label} at $hour, ${r.name}", 0, changed)
            }
        }
    }

    @Test fun itMoves() {
        for (look in HouseLook.entries) assertTrue(look.label, !draw(at(date(look), 21, look), s = 9f).sameAs(draw(at(date(look), 21, look), s = 9.4f)))
    }

    /** The wind bends the trees, but their trunks stay where they grow. */
    @Test fun trunksStandStill() {
        val m = at(LocalDate.of(2027, 7, 10), 12, HouseLook.SUMMER)
        fun strip(b: Bitmap, y: Int) = (0 until 15).map { b.getPixel(it, y) }
        val a = draw(m, s = 9f, decorated = false); val b = draw(m, s = 11.6f, decorated = false)
        val ground = 860 - 128
        assertEquals("at the ground", strip(a, ground - 8), strip(b, ground - 8))
        assertTrue("in the crown", (300 until 340).any { strip(a, it) != strip(b, it) })
    }

    /** Painting takes long and placing doesn't, so everything a look can show is painted before it's shown. */
    @Test fun nothingIsPaintedWhileYouWatch() {
        val plan = housePlan(names.take(4), 411f, 860f, 1f, 32f)
        for (look in HouseLook.entries) for (hour in listOf(10, 21)) {
            val m = at(date(look), hour, look)
            val pieces = HouseStudio.paint(plan, m, 1f).pieces.all
            val before = pieces.keys.toSet()
            for (i in 0 until 16) draw(m, s = 8f + i * 1.77f)
            assertEquals(look.label, emptySet<String>(), pieces.keys - before)
        }
    }

    @Test fun aSlowPhoneGetsAnEvenThirty() {
        fun steps(gap: Long, frames: Int): Pair<HousePace, Int> { val p = HousePace(); var n = 0; for (i in 1..frames) if (p.moves(i * gap)) n++; return p to n }
        steps(8_333_333, 240).let { (p, n) -> assertTrue("120 a second: $n", !p.slow && n in 115..125) }
        steps(16_666_667, 120).let { (p, n) -> assertTrue("60 a second: $n", !p.slow && n in 118..120) }
        val p = HousePace(); var t = 0L
        repeat(62) { t += if (it % 2 == 0) 16_666_667 else 33_333_333; p.moves(t) }
        assertTrue(p.slow)
        var n = 0; repeat(60) { t += 16_666_667; if (p.moves(t)) n++ }
        assertTrue("then every other frame: $n", n in 29..31)
    }
}
