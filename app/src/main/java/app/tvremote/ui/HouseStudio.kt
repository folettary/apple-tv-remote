package app.tvremote.ui

import android.graphics.BitmapShader
import android.graphics.ComposeShader
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Shader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap

/*
 * Keeps the house's paintings. A set is painted away from the screen's thread, once for a season and
 * once for a house; the hour only changes the light they're shown in, which costs nothing to change.
 */

/** Everything painted for one house in one look, and the [scene] that puts it on screen. */
internal class HousePaints(val lines: Lines, val look: HouseLook, val season: Season, val u: Float, val garden: Garden, val home: Painting, val pieces: Pieces) {
    val scene = HouseScene(this)
    /** Would another plan look the same? */
    fun shows(plan: HousePlan) = measures(lines.plan) == measures(plan)
}
/** The small pictures: Santa, pumpkins, a leaf. Painted when first asked for. */
internal class Pieces(val u: Float) { val all = ConcurrentHashMap<String, Painting>() }

private fun measures(plan: HousePlan): List<Any> = listOf(plan.walls, plan.ridge, plan.atticTop, plan.ground, plan.head) + plan.rooms.flatMap { listOf(it.room, it.tv, it.label, it.furniture, it.attic) }

internal object HouseStudio {
    /** Paint while the screen waits, so a test's picture is never half done. */
    var atOnce = !OnPhone
    private data class Yard(val season: Season, val u: Float)
    private data class House(val measures: List<Any>, val look: HouseLook, val yard: Yard)
    private class Shelf<K, V>(val room: Int) : LinkedHashMap<K, V>(8, 0.75f, true) { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > room }
    private val gardens = Shelf<Yard, Garden>(2)
    private val houses = Shelf<House, HousePaints>(4)

    private fun key(plan: HousePlan, m: HouseMoment, u: Float) = House(measures(plan), m.look, Yard(m.season, u))
    /** What's painted already, or null. */
    fun ready(plan: HousePlan, m: HouseMoment, u: Float): HousePaints? = synchronized(houses) { houses[key(plan, m, u)] }

    /** Paints what isn't there yet. Takes a while: not for the screen's thread. */
    @Synchronized fun paint(plan: HousePlan, m: HouseMoment, u: Float): HousePaints {
        ready(plan, m, u)?.let { return it }
        val k = key(plan, m, u)
        val l = Lines(plan, u); val w = plan.ridge.x * 2 / u
        // Side by side, on as many cores as there are. (Robolectric can only draw on the test's own thread.)
        val (garden, home) = runBlocking(if (atOnce) Dispatchers.Unconfined else Dispatchers.Default) {
            val home = async { Painting(0f, l.ridge - 18, w, l.g + 62 - (l.ridge - 18), u) { paintHome(l, m.season, m.look) } }
            SkyArt.parts.forEach { launch { it.value } }
            (synchronized(houses) { gardens[k.yard] } ?: Garden.painted(m.season, u).also { synchronized(houses) { gardens[k.yard] = it } }) to home.await()
        }
        val pieces = synchronized(houses) { houses.values.firstOrNull { it.look == m.look && it.season == m.season && it.u == u }?.pieces } ?: Pieces(u)
        return HousePaints(l, m.look, m.season, u, garden, home, pieces).also { it.scene.rehearse(m); synchronized(houses) { houses[k] = it } }
    }

    /** The phone needs the memory, and nobody is looking. */
    fun clear() = synchronized(houses) { houses.clear(); gardens.clear() }
}

/** The light of one moment, as paints: each painting goes on screen in one stroke. */
internal class HouseLight(val m: HouseMoment, p: HousePaints) {
    val sky = m.sky()
    val day = m.day
    val warm = m.warm
    /** What daylight colors are multiplied by. */
    val all = mix(mix(0x5c689a, 0xffffff, m.day), 0xffba8e, m.warm * 0.62f)
    private val beam = if (m.sunUp) 0.22f * m.day + 0.6f * m.warm else 0f
    private val sunny = mix(all, if (m.warm > 0.4f) 0xffd0a0 else 0xffffff, 0.35f * beam)
    private val shady = mix(all, 0x1a1440, 0.3f * beam)

    private fun times(v: Int, add: Int = 0x050505) = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = LightingColorFilter(v, add) }
    val pieces = times(all)
    val moonlit = times(mix(0x96a0d7, 0xffffff, m.day), 0x080808)
    // What's drawn bent (drawBitmapMesh) disappears when its filter adds anything.
    val leftTree = times(if (m.morning) sunny else shady, 0)
    val rightTree = times(if (m.morning) shady else sunny, 0)
    val cloth = times(all, 0)
    /** Far off, half the color is the air's. */
    val hills = times(mix(0, all, 0.5f), mix(0, sky[2], 0.5f))
    val ground = lit(tiled(p.garden.ground, p.lines.g), p)
    val home = lit(placed(p.home, 0f, Shader.TileMode.CLAMP), p)

    fun tone(v: Int): Int {
        fun part(s: Int) = (((v shr s) and 255) * ((all shr s) and 255) / 255 * 1.04f + 5).toInt().coerceAtMost(255) shl s
        return part(16) or part(8) or part(0)
    }
    private fun placed(p: Painting, down: Float, across: Shader.TileMode) = BitmapShader(p.art, across, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(1 / p.u, 1 / p.u); postTranslate(p.x, p.y + down) }) }
    private fun tiled(p: Painting, g: Float) = placed(p, g, Shader.TileMode.MIRROR)
    /** Brighter on the sun's side. */
    private fun lit(s: Shader, p: HousePaints): Paint {
        val w = p.lines.cx * 2; val a = argb(if (m.morning) sunny else shady); val b = argb(if (m.morning) shady else sunny)
        return Paint(Paint.FILTER_BITMAP_FLAG).apply { shader = ComposeShader(s, LinearGradient(0f, 0f, w, 0f, a, b, Shader.TileMode.CLAMP), PorterDuff.Mode.MULTIPLY) }
    }
}
