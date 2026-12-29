package app.tvremote

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.tvremote.data.Prefs
import app.tvremote.devices.DeviceHub
import app.tvremote.service.RemoteService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

open class TvRemoteApp : Application(), coil.ImageLoaderFactory {
    /**
     * Posters, stills and logos: kept in memory and on the phone (TMDB's pictures never change at
     * a given address), so anything seen before draws at once, even after the app restarts.
     * A short fade only for pictures that weren't already in memory.
     */
    override fun newImageLoader(): coil.ImageLoader = coil.ImageLoader.Builder(this)
        .crossfade(120)
        .respectCacheHeaders(false)
        .memoryCache { coil.memory.MemoryCache.Builder(this).maxSizePercent(0.30).build() }
        .diskCache { coil.disk.DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(300L * 1024 * 1024).build() }
        .build()

    lateinit var prefs: Prefs
        private set
    lateinit var hub: DeviceHub
        private set

    /** True while any screen of the app is visible; errors then show in the app instead of a toast. */
    @Volatile var inForeground = false

    /** Out of sight and the phone wants memory: the house's paintings can be painted again. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) app.tvremote.ui.HouseStudio.clear()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashLog.install(this)
        app.tvremote.devices.HomeWifi.install(this)
        prefs = Prefs(this)
        hub = DeviceHub(this, prefs)

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                inForeground = true
                hub.inForeground = true // keep reconnecting on its own while you're in the app
                hub.wake() // coming back to the app: check every link and fix any that died
                hub.warmBrowse() // Discover and Coming soon ready before you open them
            }
            override fun onStop(owner: LifecycleOwner) {
                inForeground = false
                hub.inForeground = false
            }
        })

        // Errors from notification buttons and tiles show as a toast, since no screen is open.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            // The same message again within a few seconds isn't shown twice.
            var lastMsg = ""
            var lastAt = 0L
            hub.messages.collect { msg ->
                val now = System.currentTimeMillis()
                if (msg == lastMsg && now - lastAt < 5000) return@collect
                lastMsg = msg; lastAt = now
                if (!inForeground) Toast.makeText(this@TvRemoteApp, msg, Toast.LENGTH_SHORT).show()
            }
        }

        // The notification remote shows only on a Wi-Fi network with your devices.
        app.tvremote.service.HomeNetwork.watch(this)
        app.tvremote.service.HomeNetwork.check(this)
        // The remote's background service keeps the app alive, so this keeps checking.
        // One id per title everywhere: move any older saves to their TMDB id (once; keeps everything).
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { runCatching { hub.library.migrateIds() } }
        app.tvremote.service.EpisodeAlerts(this).start(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }

    companion object {
        lateinit var instance: TvRemoteApp
            private set
    }
}
