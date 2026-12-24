package app.tvremote

import app.tvremote.ui.Gray
import app.tvremote.ui.SameArt
import app.tvremote.ui.dull
import app.tvremote.ui.pickWide
import app.tvremote.ui.sharedSpots
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The big picture on a title's page isn't the poster's own art when there's another one. */
class WidePickTest {
    /** A made-up scene: boxes of every gray, from [seed]. */
    private fun scene(w: Int, h: Int, seed: Int, light: Float = 1f): Gray {
        val r = Random(seed); val v = FloatArray(w * h) { 90f * light }
        repeat(160) {
            val bw = r.nextInt(w / 30, w / 7); val bh = r.nextInt(h / 30, h / 7); val x0 = r.nextInt(w - bw); val y0 = r.nextInt(h - bh); val g = r.nextInt(256) * light
            for (y in y0 until y0 + bh) for (x in x0 until x0 + bw) v[y * w + x] = g
        }
        return Gray(w, h, v)
    }

    private fun Gray.cut(x0: Int, y0: Int, cw: Int, ch: Int) = Gray(cw, ch, FloatArray(cw * ch) { v[(y0 + it / cw) * w + x0 + it % cw] })

    private val wide = scene(1200, 676, 1)
    /** The middle of [wide], as tall as it is. */
    private val poster = wide.cut(500, 0, 450, 675).at(240, 360)

    @Test fun thePostersArtIsFoundInAWiderPicture() {
        val same = sharedSpots(poster, wide.at(300, 169))
        assertTrue("the same art: $same", same >= 2 * SameArt)
        // Closer in, and off to the side.
        val closer = sharedSpots(poster, wide.cut(300, 60, 800, 450).at(300, 169))
        assertTrue("cropped: $closer", closer >= SameArt)
        for (s in 2..6) sharedSpots(poster, scene(300, 169, s)).let { assertTrue("another picture ($s): $it", it < SameArt) }
    }

    @Test fun emptyOrDarkIsDull() {
        assertTrue(dull(Gray(300, 169, FloatArray(300 * 169) { 120f })))
        assertTrue(dull(scene(300, 169, 3, light = 0.15f)))
        assertTrue("a drawing on blank paper", dull(scene(300, 169, 3).let { Gray(it.w, it.h, FloatArray(it.v.size) { n -> 205f + it.v[n] / 6 }) }))
        assertTrue(!dull(scene(300, 169, 3)))
    }

    private var asked = 0
    private fun pick(first: Gray?, vararg others: Pair<String, Gray>, list: List<String>? = others.map { it.first }) = runBlocking {
        val all = others.toMap()
        pickWide(P, W, load = { u -> if (u.contains("/w342/")) poster else if (u.endsWith("/w.jpg")) first else all["/" + u.substringAfterLast('/')] }, others = { asked++; list })?.substringAfterLast('/')
    }

    @Test fun theFirstOneStaysUnlessItsThePoster() {
        val same = wide.at(300, 169); val night = scene(300, 169, 7, light = 0.15f); val other = scene(300, 169, 8)
        assertEquals("w.jpg", pick(other, "/x.jpg" to scene(300, 169, 9)))
        assertEquals("nothing more is asked for", 0, asked)
        assertEquals("the best rated that's different and worth looking at", "c.jpg", pick(same, "/w.jpg" to same, "/a.jpg" to same, "/b.jpg" to night, "/c.jpg" to other, "/d.jpg" to scene(300, 169, 9)))
        assertEquals("nothing else: the one there is", "w.jpg", pick(same, "/a.jpg" to same, "/b.jpg" to night))
        assertEquals("couldn't ask: not decided", null, pick(same, list = null))
        assertEquals("couldn't load: not decided", null, pick(null))
        assertEquals("one couldn't load and no other will do: not decided", null, pick(same, "/a.jpg" to same, list = listOf("/a.jpg", "/gone.jpg")))
    }

    private companion object { const val P = "https://image.tmdb.org/t/p/w342/p.jpg"; const val W = "https://image.tmdb.org/t/p/w1280/w.jpg" }
}
