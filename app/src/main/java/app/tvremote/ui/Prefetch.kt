package app.tvremote.ui

import android.content.Context
import coil.imageLoader
import coil.request.ImageRequest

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
}
