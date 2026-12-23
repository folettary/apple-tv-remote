package app.tvremote.core.sonos

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a Sonos says it's playing, against pretend speakers that answer in its own format. */
class SonosMusicTest {
    private class Speaker(val room: String, val id: String) : Dispatcher() {
        var uri = ""
        var meta = ""
        var state = "PLAYING"
        var actions = "Set, Stop, Pause, Play, X_DLNA_SeekTime, Next, Previous, X_DLNA_SeekTrackNr"
        var duration = "0:03:47"
        var station = ""
        var groups = ""
        val asked = CopyOnWriteArrayList<String>()
        val server = MockWebServer().also { it.dispatcher = this; it.start() }

        override fun dispatch(request: RecordedRequest): MockResponse {
            val action = request.getHeader("SOAPACTION").orEmpty().trim('"').substringAfter('#')
            asked += action
            fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
            val inner = when (action) {
                "GetPositionInfo" -> "<Track>1</Track><TrackDuration>$duration</TrackDuration><TrackMetaData>${esc(meta)}</TrackMetaData><TrackURI>${esc(uri)}</TrackURI><RelTime>0:01:03</RelTime>"
                "GetTransportInfo" -> "<CurrentTransportState>$state</CurrentTransportState>"
                "GetCurrentTransportActions" -> "<Actions>$actions</Actions>"
                "GetMediaInfo" -> "<CurrentURIMetaData>${esc(station)}</CurrentURIMetaData>"
                "GetZoneGroupState" -> "<ZoneGroupState>${esc(groups)}</ZoneGroupState>"
                else -> ""
            }
            return MockResponse().setBody("<s:Envelope><s:Body><u:${action}Response>$inner</u:${action}Response></s:Body></s:Envelope>")
        }

        fun member(extra: String = "") = """<ZoneGroupMember UUID="$id" Location="http://${server.hostName}:${server.port}/xml/device_description.xml" ZoneName="$room" $extra/>"""
        fun reader() = SonosMusicReader(server.hostName, server.port)
    }

    private val living = Speaker("Living Room", "RINCON_LIVING01400")
    private val kitchen = Speaker("Kitchen & Den", "RINCON_KITCHEN01400")

    @AfterTest fun stop() { living.server.shutdown(); kitchen.server.shutdown() }

    private fun didl(title: String, artist: String? = null, art: String? = null, more: String = "") =
        """<DIDL-Lite xmlns:dc="http://purl.org/dc/elements/1.1/"><item id="-1" parentID="-1"><res duration="0:03:47">x</res>""" +
            (art?.let { "<upnp:albumArtURI>${it.replace("&", "&amp;")}</upnp:albumArtURI>" } ?: "") +
            "<dc:title>${title.replace("&", "&amp;")}</dc:title>" + (artist?.let { "<dc:creator>$it</dc:creator>" } ?: "") + "$more</item></DIDL-Lite>"

    private val spotify = "x-sonos-vli:RINCON_LIVING01400:2,spotify:0a1b2c"

    @Test fun spotifyConnectNamesTheSong() = runBlocking {
        living.uri = spotify
        living.meta = didl("Salt & Smoke", "Marlow Coast", "/getaa?s=1&u=x-sonos-spotify%3atrack", "<upnp:album>Tides</upnp:album>")
        val m = assertNotNull(living.reader().read())
        assertEquals("Spotify", m.source)
        assertEquals("Salt & Smoke", m.title)
        assertEquals("Marlow Coast", m.artist)
        assertEquals("Tides", m.album)
        assertEquals("http://${living.server.hostName}:${living.server.port}/getaa?s=1&u=x-sonos-spotify%3atrack", m.artUrl!!.substringBefore('#'))
        assertFalse(m.paused)
        assertEquals(227_000L, m.durationMs)
        assertEquals(63_000L, m.positionMs)
        assertTrue(m.canNext && m.canPrevious && m.canPause)
        assertEquals(emptyList(), m.rooms)
    }

    @Test fun twoSongsFromOneCoverAddress() = runBlocking {
        living.uri = spotify
        living.meta = didl("One", "A", "/getaa?s=1&u=vli"); val one = living.reader().read()?.artUrl
        living.meta = didl("Two", "A", "/getaa?s=1&u=vli"); val two = living.reader().read()?.artUrl
        assertTrue(one != null && one != two, "kept as two pictures")
        assertEquals(one!!.substringBefore('#'), two!!.substringBefore('#'))
    }

    @Test fun pausedAndWhatItAllows() = runBlocking {
        living.uri = spotify; living.meta = didl("One"); living.state = "PAUSED_PLAYBACK"; living.actions = "Set, Stop, Play"
        val m = assertNotNull(living.reader().read())
        assertTrue(m.paused)
        assertFalse(m.canNext); assertFalse(m.canPrevious); assertFalse(m.canPause)
    }

    @Test fun theTvIsNotMusic() = runBlocking {
        for (u in listOf("x-sonos-htastream:RINCON_LIVING01400:spdif", "x-rincon-stream:RINCON_X", "")) {
            living.uri = u
            assertNull(living.reader().read(), u)
        }
    }

    @Test fun whereItComesFrom() {
        assertEquals("AirPlay", SonosMusicReader.sourceOf("x-sonos-vli:RINCON_1:1,airplay:abc"))
        assertEquals("Spotify", SonosMusicReader.sourceOf("x-sonos-spotify:spotify%3atrack%3a1?sid=12"))
        assertEquals("Radio", SonosMusicReader.sourceOf("x-sonosapi-stream:s1?sid=254"))
        assertEquals("Music", SonosMusicReader.sourceOf("x-sonosapi-hls-static:track?sid=201"))
    }

    @Test fun radioHasASongButNoClock() = runBlocking {
        living.uri = "x-sonosapi-stream:s1234?sid=254"
        living.meta = didl("stream.mp3?x=1", more = "<r:streamContent>Ada Fenn - Desert Dial</r:streamContent>")
        living.station = didl("KDRT 95.7")
        living.actions = "Set, Stop, Play"
        val m = assertNotNull(living.reader().read())
        assertEquals("Desert Dial", m.title)
        assertEquals("Ada Fenn", m.artist)
        assertNull(m.durationMs); assertNull(m.positionMs)
        assertFalse(m.canNext || m.canPrevious || m.canPause)
    }

    @Test fun radioWithoutASongNamesTheStation() = runBlocking {
        living.uri = "x-sonosapi-stream:s1234?sid=254"; living.meta = ""; living.station = didl("KDRT 95.7")
        assertEquals("KDRT 95.7", assertNotNull(living.reader().read()).title)
    }

    /** The living room follows the kitchen: the kitchen has the song, and gets the buttons. */
    @Test fun aGroupedSpeakerAsksItsLead() = runBlocking {
        living.uri = "x-rincon:${kitchen.id}"
        living.groups = """<ZoneGroupState><ZoneGroups><ZoneGroup Coordinator="${kitchen.id}" ID="1">${kitchen.member().replace("&", "&amp;")}${living.member()}""" +
            """<ZoneGroupMember UUID="RINCON_SUB" Location="http://10.0.0.9:1400/x" ZoneName="Sub" Invisible="1"/></ZoneGroup></ZoneGroups></ZoneGroupState>"""
        kitchen.uri = "x-sonos-vli:${kitchen.id}:2,spotify:9"
        kitchen.meta = didl("Night Bus Home", "The Low Lamps")
        val r = living.reader()
        val m = assertNotNull(r.read())
        assertEquals("Night Bus Home", m.title)
        assertEquals(listOf("Living Room", "Kitchen & Den"), m.rooms)
        r.next(); r.pause()
        assertTrue(kitchen.asked.containsAll(listOf("Next", "Pause")))
        assertFalse("Next" in living.asked)
    }

    @Test fun timeStopsAtTheEnd() {
        val m = SonosMusic("Spotify", "One", positionMs = 5_000, durationMs = 8_000, atMs = 1_000)
        assertEquals(6_000L, m.positionNow(2_000))
        assertEquals(8_000L, m.positionNow(60_000))
        assertEquals(5_000L, m.copy(paused = true).positionNow(60_000))
    }
}
