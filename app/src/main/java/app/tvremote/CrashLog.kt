package app.tvremote

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.ZonedDateTime

/**
 * Keeps the error behind a crash, so the next launch can show it (with a Copy button) instead of
 * the app just closing. Only the last crash is kept; nothing leaves the phone unless you copy it.
 */
object CrashLog {
    private fun file(context: Context) = File(context.filesDir, "last-crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file(app).writeText(describe(thread, error)) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun describe(thread: Thread, error: Throwable): String {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        return "Build ${BuildConfig.VERSION_CODE} · ${ZonedDateTime.now()} · thread ${thread.name}\n\n$trace"
    }

    /** The crash not yet shown, if any. */
    fun pending(context: Context): String? = file(context).takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }

    /** Shown once: kept as last-crash-seen.txt for Settings, cleared as pending. */
    fun markSeen(context: Context) {
        val f = file(context)
        if (f.exists()) runCatching { f.copyTo(File(context.filesDir, "last-crash-seen.txt"), overwrite = true); f.delete() }
    }

    fun lastSeen(context: Context): String? =
        File(context.filesDir, "last-crash-seen.txt").takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }
}
