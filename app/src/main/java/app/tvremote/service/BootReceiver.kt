package app.tvremote.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.tvremote.TvRemoteApp

/** Brings the notification remote back after a reboot or app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Shows the notification remote again if the phone is on a network with your devices.
        val result = goAsync()
        val job = HomeNetwork.check(context.applicationContext as TvRemoteApp)
        Thread {
            runCatching { kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(9_000) { job.join() } } }
            result.finish()
        }.start()
    }
}
