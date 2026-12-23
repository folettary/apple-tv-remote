package app.tvremote

import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A Roku TV on its own loopback address, answering on the real port and remembering what it was told. */
class FakeRoku(val ip: String, @Volatile var on: Boolean, @Volatile var app: Pair<String, String>? = null, @Volatile var state: String = "play") : AutoCloseable {
    /** Position and length in ms, for an episode that really runs; null: always 10 of 50 minutes in. */
    @Volatile var at: (() -> Pair<Long, Long>)? = null
    /** Called when an app is told to open something. */
    @Volatile var onLaunch: (() -> Unit)? = null
    val told = CopyOnWriteArrayList<String>()
    private val server = ServerSocket(8060, 50, InetAddress.getByName(ip))

    private fun answer(path: String): String = when {
        path.startsWith("/query/device-info") -> "<device-info><user-device-name>Fake</user-device-name><is-tv>true</is-tv><power-mode>${if (on) "PowerOn" else "DisplayOff"}</power-mode></device-info>"
        path.startsWith("/query/media-player") -> app.takeIf { on }?.let { (id, name) ->
            """<player error="false" state="$state"><plugin bandwidth="1" id="$id" name="$name"/><position>${at?.invoke()?.first ?: 600000} ms</position><duration>${at?.invoke()?.second ?: 3000000} ms</duration></player>"""
        } ?: """<player error="false" state="close"/>"""
        path.startsWith("/query/active-app") -> "<active-app>${app?.let { (id, n) -> """<app id="$id" type="appl">$n</app>""" } ?: "<app>Roku</app>"}</active-app>"
        path.startsWith("/query/apps") -> """<apps><app id="12" type="appl">Netflix</app><app id="291097" type="appl">Disney Plus</app></apps>"""
        else -> ""
    }

    private fun note(path: String) {
        when {
            path == "/keypress/PowerOff" -> on = false
            path == "/keypress/PowerOn" -> on = true
            path == "/keypress/Play" -> state = if (state == "play") "pause" else "play"
            path.startsWith("/launch/12") -> { on = true; app = "12" to "Netflix"; state = "play"; onLaunch?.invoke() }
        }
        told += path
    }

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        s.use {
                            it.soTimeout = 3000
                            val r = it.getInputStream().bufferedReader()
                            val first = r.readLine() ?: return@use
                            while (!r.readLine().isNullOrEmpty()) Unit
                            val (method, path) = first.split(' ')
                            if (method == "POST") note(path)
                            val body = answer(path).toByteArray()
                            it.getOutputStream().apply {
                                write("HTTP/1.1 200 OK\r\nContent-Type: text/xml\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun close() { server.close() }
}
