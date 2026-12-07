package app.tvremote.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.tvremote.TvRemoteApp

/** Brings the notification remote back after a reboot or app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TvRemoteApp
        if (app.prefs.keepRunning) RemoteService.start(context)
    }
}
