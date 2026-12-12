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
        watchMainThread(app)
    }

    /**
     * Android closes an app whose screen stops answering, with no error to show. This notices when
     * the screen's thread has been stuck for 5 seconds and saves where it's stuck (again at 15 s),
     * so a freeze is reported like a crash. Costs one tiny check every 2 seconds.
     */
    private fun watchMainThread(context: Context) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val mainThread = android.os.Looper.getMainLooper().thread
        Thread {
            val lastBeat = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
            var saved = 0
            while (true) {
                runCatching {
                    main.post { lastBeat.set(System.currentTimeMillis()) }
                    Thread.sleep(2_000)
                    val stuck = System.currentTimeMillis() - lastBeat.get()
                    if (stuck < 4_000) saved = 0
                    else if ((saved == 0 && stuck >= 5_000) || (saved == 1 && stuck >= 15_000)) {
                        saved++
                        val trace = mainThread.stackTrace.joinToString("\n") { "    at $it" }
                        val others = Thread.getAllStackTraces().entries
                            .filter { (t, st) -> t != mainThread && st.any { it.className.startsWith("app.tvremote") } }
                            .joinToString("\n\n") { (t, st) -> "Thread ${t.name} (${t.state}):\n" + st.take(25).joinToString("\n") { "    at $it" } }
                        file(context).writeText(
                            "Build ${BuildConfig.VERSION_CODE} · ${ZonedDateTime.now()} · screen stuck for ${stuck / 1000} s\n\n" +
                                "Main thread (${mainThread.state}):\n$trace\n\n$others",
                        )
                    }
                }
            }
        }.apply { name = "freeze-watch"; isDaemon = true }.start()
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
