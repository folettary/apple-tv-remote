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
}
