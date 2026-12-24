package app.tvremote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import app.tvremote.core.search.Tmdb
import app.tvremote.ui.Gray
import app.tvremote.ui.pickWide
import app.tvremote.ui.sharedSpots
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Live: which big picture real titles get. Runs only where TMDB_TOKEN is set (CI). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class WidePickLiveTest {
    private val seen = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()
    private suspend fun picture(u: String): Bitmap? = seen[u] ?: withContext(Dispatchers.IO) {
        runCatching { java.net.URL(u).openStream().use { it.readBytes() } }.getOrNull()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }?.also { seen[u] = it }
    private suspend fun gray(u: String): Gray? = picture(u)?.let { b ->
        val (w, h) = if ("/w300/" in u) 300 to 169 else 240 to 360
        val s = Bitmap.createScaledBitmap(b, w, h, true)
        Gray.of(IntArray(w * h).also { s.getPixels(it, 0, w, 0, 0, w, h) }, w, h)
    }

    @Test fun picksForRealTitles() = runBlocking {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val t = Tmdb(token)
        val shows = listOf("Saturday Night Live", "From", "Abbott Elementary", "The Fall and Rise of Reggie Dinkins", "Futurama", "The Bear", "Severance", "Law & Order: Special Victims Unit", "Stranger Things", "Paradise", "Ted Lasso", "Shrinking", "The White Lotus", "Only Murders in the Building", "Fallout", "Silo", "Slow Horses", "Wednesday", "Euphoria", "Yellowjackets", "South Park", "Hacks", "Landman", "The Pitt", "Andor")
        val movies = listOf("Dune: Part Two", "The Matrix", "Oppenheimer", "Barbie", "Wicked", "Inside Out 2", "Sinners", "Superman", "Top Gun: Maverick", "Interstellar", "The Batman", "Knives Out", "Moana 2", "Gladiator II", "Mission: Impossible - The Final Reckoning", "Jurassic World Rebirth", "Zootopia 2", "Avatar: Fire and Ash", "One Battle After Another", "Weapons")
        val rows = ArrayList<List<Bitmap?>>()
        for ((name, type) in shows.map { it to "tv" } + movies.map { it to "movie" }) runCatching {
            val hit = t.search(name).firstOrNull { it.mediaType == type } ?: return@runCatching println("PICK $name: not found")
            val show = t.details("$type/${hit.id}").toShow()
            val poster = show.poster; val wide = show.wide
            if (poster == null || wide == null) return@runCatching println("PICK $name: poster=$poster wide=$wide")
            val art = poster.replace(Regex("/w\\d+/"), "/w342/"); val first = wide.replace("/w1280/", "/w300/")
            val began = System.nanoTime()
            val pick = pickWide(poster, wide, { gray(it) }, { t.widePictures("$type/${hit.id}") })
            println("PICK $name ($type/${hit.id}): first scores ${sharedSpots(gray(art)!!, gray(first)!!)}, ${if (pick == wide) "stays" else "becomes $pick"} ${(System.nanoTime() - began) / 1_000_000}ms, of ${t.widePictures("$type/${hit.id}").size}")
            rows += listOf(picture(art), picture(first), if (pick == wide) null else pick?.let { picture(it.replace("/w1280/", "/w300/")) })
        }.onFailure { println("PICK $name failed: $it") }
        // Two columns of poster, first picture, and what replaced it.
        val per = (rows.size + 1) / 2
        val sheet = Bitmap.createBitmap(1240, maxOf(1, per * 125), Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        rows.forEachIndexed { i, r ->
            val x = i / per * 620; val y = i % per * 125
            r[0]?.let { c.drawBitmap(it, null, Rect(x, y, x + 80, y + 120), null) }
            for (k in 1..2) r[k]?.let { c.drawBitmap(it, null, Rect(x + 90 + (k - 1) * 220, y, x + 300 + (k - 1) * 220, y + 118), null) }
        }
        val out = java.io.ByteArrayOutputStream(); sheet.compress(Bitmap.CompressFormat.JPEG, 72, out)
        println("IMG widepicks ${android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)}")
    }
}
