package app.tvremote.devices

import app.tvremote.core.search.TitleFacts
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
 * What the line under a poster needs that TMDB's lists don't say ([TitleFacts]). Kept on the phone
 * ([file], only a cache), so cards don't change while you look at them.
 */
class CardFacts internal constructor(private val file: File, private val scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) {
    /** [bare]: the file names of the title's posters with no name on them. */
    @Serializable
    data class Entry(val seasons: Int? = null, val bare: List<String> = emptyList(), val at: Long = 0) {
        /** Whether the poster at this address has no name on it. */
        fun isBare(poster: String?): Boolean = poster != null && poster.substringAfterLast('/') in bare
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val saving = AtomicBoolean(false)
    private val book: ConcurrentHashMap<String, Entry> by lazy {
        ConcurrentHashMap(runCatching { json.decodeFromString<Map<String, Entry>>(file.readText()) }.getOrDefault(emptyMap()))
    }

    operator fun get(id: String): Entry? = book[id]

    fun due(id: String): Boolean = book[id]?.let { now() - it.at >= KEEP_MS } != false

    internal fun put(id: String, f: TitleFacts): Entry {
        val entry = Entry(f.seasonsOut, f.barePosters.take(40).map { it.substringAfterLast('/') }, now())
        book[id] = entry
        saveSoon()
        return entry
    }

    /** Written a moment after the last answer, so a whole list is one write. */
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

    private companion object {
        const val KEEP_MS = 3 * 24 * 3_600_000L
        const val MOST = 1500
    }
}
