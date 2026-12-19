package app.tvremote.ui

import android.content.Context
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll

/**
 * Fetches pictures before they're shown, so a row that opens or a page you swipe to has its
 * picture ready instead of drawing it a second later. Each address is asked for once per run.
 */
object Prefetch {
    private val asked = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /** [toMemory]: decoded and kept ready to draw (a few pictures); otherwise just saved on the phone. */
    fun images(context: Context, urls: List<String?>, toMemory: Boolean = false) {
        val loader = context.imageLoader
        for (url in urls) {
            if (url.isNullOrBlank()) continue
            if (!asked.add(url + if (toMemory) "|m" else "")) continue
            val req = ImageRequest.Builder(context).data(url)
            if (!toMemory) req.memoryCachePolicy(coil.request.CachePolicy.DISABLED)
            loader.enqueue(req.build())
        }
    }

    /**
     * Loads pictures into memory and waits for them (at most [timeoutMs]), so a page can hold its
     * skeleton until they're ready and then show them all at once. Returns the ones that failed.
     */
    suspend fun warm(context: Context, urls: List<String?>, timeoutMs: Long = 2500): Set<String> {
        val loader = context.imageLoader
        val list = urls.filterNotNull().filter { it.isNotBlank() }.distinct()
        val failed = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            kotlinx.coroutines.coroutineScope {
                list.map { u ->
                    async {
                        val r = runCatching { loader.execute(ImageRequest.Builder(context).data(u).build()) }.getOrNull()
                        if (r !is coil.request.SuccessResult) failed += u
                    }
                }.awaitAll()
            }
        }
        return failed
    }
}

/**
 * A poster that stays on screen a moment: its title page's cast, description and where to watch
 * are fetched ahead of a tap (TMDB only, never the paid catalog). A fling past it fetches nothing.
 */
@androidx.compose.runtime.Composable
fun WarmWhenShown(id: String, isSeries: Boolean) {
    val remoteApp = androidx.compose.ui.platform.LocalContext.current.applicationContext as? app.tvremote.TvRemoteApp ?: return
    androidx.compose.runtime.LaunchedEffect(id) {
        kotlinx.coroutines.delay(700)
        remoteApp.hub.warmTitle(id, isSeries)
    }
}
