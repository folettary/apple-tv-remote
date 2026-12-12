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
    /** Every poster and logo fades in instead of popping. */
    override fun newImageLoader(): coil.ImageLoader = coil.ImageLoader.Builder(this).crossfade(220).build()

    lateinit var prefs: Prefs
        private set
    lateinit var hub: DeviceHub
        private set

    /** True while any screen of the app is visible; errors then show in the app instead of a toast. */
    @Volatile var inForeground = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashLog.install(this)
        prefs = Prefs(this)
        hub = DeviceHub(this, prefs)

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                inForeground = true
                hub.inForeground = true // keep reconnecting on its own while you're in the app
                hub.wake() // coming back to the app: check every link and fix any that died
            }
            override fun onStop(owner: LifecycleOwner) {
                inForeground = false
                hub.inForeground = false
            }
        })

        // Errors from notification buttons and tiles show as a toast, since no screen is open.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            hub.messages.collect { msg ->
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
