package app.tvremote.core.sonos

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SonosClientTest {
    private fun soap(inner: String) =
        """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body>$inner</s:Body></s:Envelope>"""

    @Test
    fun readsAndChangesVolume() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(soap("<u:GetVolumeResponse><CurrentVolume>23</CurrentVolume></u:GetVolumeResponse>")))
        server.enqueue(MockResponse().setBody(soap("<u:SetRelativeVolumeResponse><NewVolume>25</NewVolume></u:SetRelativeVolumeResponse>")))
        server.enqueue(MockResponse().setBody(soap("<u:SetVolumeResponse/>")))
        server.start()
        val sonos = SonosClient(server.hostName, server.port)

        assertEquals(23, sonos.volume())
        assertEquals(25, sonos.changeVolume(2))
        sonos.setVolume(150) // clamped

        val get = server.takeRequest()
        assertEquals("\"urn:schemas-upnp-org:service:RenderingControl:1#GetVolume\"", get.getHeader("SOAPACTION"))
        assertEquals("/MediaRenderer/RenderingControl/Control", get.path)
        assertTrue(server.takeRequest().body.readUtf8().contains("<Adjustment>2</Adjustment>"))
        assertTrue(server.takeRequest().body.readUtf8().contains("<DesiredVolume>100</DesiredVolume>"))
        server.shutdown()
    }
    @Test
    fun muteAndRoomName() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(soap("<u:GetMuteResponse><CurrentMute>1</CurrentMute></u:GetMuteResponse>")))
        server.enqueue(MockResponse().setBody(soap("<u:SetMuteResponse/>")))
        server.enqueue(MockResponse().setBody("<root><device><roomName>Living Room</roomName></device></root>"))
        server.start()
        val sonos = SonosClient(server.hostName, server.port)

        assertTrue(sonos.isMuted())
        sonos.setMuted(false)
        assertEquals("Living Room", sonos.roomName())

        server.takeRequest()
        assertTrue(server.takeRequest().body.readUtf8().contains("<DesiredMute>0</DesiredMute>"))
        assertEquals("/xml/device_description.xml", server.takeRequest().path)
        server.shutdown()
    }

    @Test
    fun aRefusedCallSaysSo() = runBlocking {
        // A speaker that answers with an error must not read as volume 0 or "not muted".
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(500))
        server.start()
        val e = runCatching { SonosClient(server.hostName, server.port).volume() }.exceptionOrNull()
        assertTrue(e is SonosException, "got $e")
        server.shutdown()
    }
}
