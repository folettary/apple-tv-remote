package app.tvremote

import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A Sonos on its own loopback address, on the real port: it plays a list of songs (or the TV) and remembers what it was told. */
class FakeSonos(val ip: String, @Volatile var songs: List<Pair<String, String>>, private val cover: (Int) -> ByteArray = { ByteArray(0) }) : AutoCloseable {
    val told = CopyOnWriteArrayList<String>()
    @Volatile var at = 0
    @Volatile var playing = true
    /** The TV has the speaker. */
    @Volatile var tv = false
    @Volatile var radio = false
    @Volatile var level = 27
    private val server = ServerSocket(1400, 50, InetAddress.getByName(ip))

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun answer(action: String, body: String): String {
        when (action) {
            "Play" -> playing = true
            "Pause", "Stop" -> playing = false
            "Next" -> { at = (at + 1) % songs.size; playing = true }
            "Previous" -> { at = (at + songs.size - 1) % songs.size; playing = true }
            "SetRelativeVolume" -> level += Regex("<Adjustment>(-?\\d+)<").find(body)!!.groupValues[1].toInt()
        }
        if (!action.startsWith("Get")) told += action
        val (title, artist) = songs[at]
        val inner = when (action) {
            "GetPositionInfo" -> when {
                tv -> "<TrackURI>x-sonos-htastream:RINCON_1:spdif</TrackURI><TrackMetaData>NOT_IMPLEMENTED</TrackMetaData>"
                else -> {
                    val meta = "<DIDL-Lite><item><dc:title>${esc(title)}</dc:title><dc:creator>${esc(artist)}</dc:creator><upnp:albumArtURI>/getaa?n=$at</upnp:albumArtURI></item></DIDL-Lite>"
                    "<TrackDuration>0:03:47</TrackDuration><TrackMetaData>${esc(meta)}</TrackMetaData><TrackURI>${if (radio) "x-sonosapi-stream:s1" else "x-sonos-vli:RINCON_1:2,spotify:1"}</TrackURI><RelTime>0:01:03</RelTime>"
                }
            }
            "GetTransportInfo" -> "<CurrentTransportState>${if (playing) "PLAYING" else "PAUSED_PLAYBACK"}</CurrentTransportState>"
            "GetCurrentTransportActions" -> "<Actions>${if (radio) "Set, Stop, Play" else "Set, Stop, Pause, Play, Next, Previous"}</Actions>"
            "GetVolume" -> "<CurrentVolume>$level</CurrentVolume>"
            "SetRelativeVolume" -> "<NewVolume>$level</NewVolume>"
            "GetMute" -> "<CurrentMute>0</CurrentMute>"
            else -> ""
        }
        return "<s:Envelope><s:Body><u:${action}Response>$inner</u:${action}Response></s:Body></s:Envelope>"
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
                            var action = ""; var length = 0
                            while (true) {
                                val h = r.readLine()
                                if (h.isNullOrEmpty()) break
                                if (h.startsWith("SOAPACTION", true)) action = h.substringAfter('#').trim('"', ' ')
                                if (h.startsWith("Content-Length", true)) length = h.substringAfter(':').trim().toInt()
                            }
                            val sent = CharArray(length).also { c -> var n = 0; while (n < length) { val k = r.read(c, n, length - n); if (k < 0) break; n += k } }.concatToString()
                            val out = if ("/getaa" in first) cover(first.substringAfter("n=").substringBefore(' ').toInt()) else answer(action, sent).toByteArray()
                            it.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
                        }
                    }
                }
            }
        }
    }

    override fun close() { server.close() }
}
