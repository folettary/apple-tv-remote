package app.tvremote.devices

import app.tvremote.core.search.Show
import app.tvremote.core.search.Tmdb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The one poster of each TMDB title, for every screen. The first one seen in a day is kept until
 * the next day, so two TMDB answers that disagree never show up as two posters. Kept on the phone
 * ([file], only a cache: if it's lost, posters are simply looked at again).
 */
internal class PosterBook(private val file: File, private val scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) {
    @Serializable
    private data class Entry(val path: String, val at: Long)

    private val json = Json { ignoreUnknownKeys = true }
    private val saving = AtomicBoolean(false)
    private val book: ConcurrentHashMap<String, Entry> by lazy {
        ConcurrentHashMap(runCatching { json.decodeFromString<Map<String, Entry>>(file.readText()) }.getOrDefault(emptyMap()))
    }

    /** Reads the saved posters, so the first screen doesn't have to. */
    fun warm() { book.size }

    fun path(id: String): String? = book[id]?.path

    fun url(id: String): String? = path(id)?.let { Tmdb.posterSet(it).verticalPoster?.w360 }

    fun due(id: String): Boolean = book[id]?.let { now() - it.at >= DAY_MS } != false

    /** TMDB just gave [id] this poster. True when it's now the title's poster, false when today's stays. */
    fun seen(id: String, path: String): Boolean {
        var taken = false
        book.compute(id) { _, old ->
            taken = old == null || now() - old.at >= DAY_MS
            if (taken) Entry(path, now()) else old
        }
        if (taken) saveSoon()
        return taken
    }

    /** [show] with its one poster (the same object when it already has it, or none is known). */
    fun apply(show: Show): Show {
        val path = path(show.id) ?: return show
        return if (path == path(show)) show else show.copy(imageSet = Tmdb.posterSet(path))
    }

    /** Written a moment after the last new poster, so a whole list is one write. */
    private fun saveSoon() {
        if (!saving.compareAndSet(false, true)) return
        scope.launch {
            delay(2000)
            saving.set(false)
            runCatching {
                val keep = book.entries.map { it.key to it.value }.sortedByDescending { it.second.at }.take(MOST).toMap()
                val tmp = File(file.path + ".tmp")
                tmp.writeText(json.encodeToString(keep))
                tmp.renameTo(file)
            }
        }
    }

    companion object {
        const val DAY_MS = 24 * 3_600_000L
        private const val MOST = 2000

        fun owns(id: String) = id.startsWith("tv/") || id.startsWith("movie/")

        /** TMDB's path of the poster [show] came with, or null when it has none or isn't TMDB's. */
        fun path(show: Show): String? =
            show.poster?.takeIf { owns(show.id) && it.startsWith("https://image.tmdb.org/") }?.let { "/" + it.substringAfterLast('/') }
    }
}
