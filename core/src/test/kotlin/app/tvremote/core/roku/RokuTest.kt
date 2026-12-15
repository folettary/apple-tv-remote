package app.tvremote.core.roku

import app.tvremote.core.search.Services
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RokuTest {
    private val deviceInfo = """
        <?xml version="1.0" encoding="UTF-8" ?>
        <device-info>
          <udn>29780006-6c04-1054-80aa-d8317f5c1234</udn>
          <serial-number>X01900ABCDEF</serial-number>
          <model-name>7000X</model-name>
          <friendly-model-name>TCL&#8226;Roku TV</friendly-model-name>
          <wifi-mac>d8:31:7f:5c:12:34</wifi-mac>
          <ethernet-mac>8c:49:62:aa:bb:cc</ethernet-mac>
          <network-type>wifi</network-type>
          <user-device-name>Bedroom TV</user-device-name>
          <is-tv>true</is-tv>
          <power-mode>DisplayOff</power-mode>
          <supports-wake-on-wlan>true</supports-wake-on-wlan>
        </device-info>
    """.trimIndent()

    @Test fun parsesDeviceInfo() {
        val i = RokuClient.parseDeviceInfo(deviceInfo)
        assertEquals("Bedroom TV", i.name)
        assertEquals("X01900ABCDEF", i.serial)
        assertTrue(i.isTv)
        assertFalse(i.isOn)
        assertEquals("d8:31:7f:5c:12:34", i.mac)
        assertTrue(i.supportsWakeOnWlan)
    }

    @Test fun parsesApps() {
        val xml = """<apps>
            <app id="12" type="appl" version="5.2.1">Netflix</app>
            <app id="tvinput.hdmi1" type="tvin" version="1.0.0">Xbox &amp; more</app>
            <app id="291097" subtype="ndka" type="appl" version="1.0">Disney Plus</app>
        </apps>"""
        val apps = RokuClient.parseApps(xml)
        assertEquals(listOf("12", "tvinput.hdmi1", "291097"), apps.map { it.id })
        assertEquals("Xbox & more", apps[1].name)
        assertEquals("tvin", apps[1].type)
    }

    @Test fun sendsKeysAndLaunches() = runTest {
        MockWebServer().use { server ->
            repeat(5) { server.enqueue(MockResponse().setResponseCode(200)) }
            val c = RokuClient("x", base = server.url("/"))
            c.key("Home")
            assertEquals("/keypress/Home", server.takeRequest().path)
            c.launch("12", "80057281", "series")
            assertEquals("/launch/12?contentId=80057281&mediaType=series", server.takeRequest().path)
            c.typeText("a b")
            assertEquals("/keypress/Lit_a", server.takeRequest().path)
            assertEquals("/keypress/Lit_%20", server.takeRequest().path)
        }
    }

    @Test fun limitedModeIsExplained() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403).setBody("ECP command not allowed in Limited mode."))
            server.enqueue(MockResponse().setResponseCode(403))
            val c = RokuClient("x", base = server.url("/"))
            assertFailsWith<RokuControlOffException> { c.key("Up") }
            assertFalse(c.canControl())
        }
    }

    @Test fun buildsDeepLinks() {
        val n = RokuLinks.fromUrl("netflix", "https://www.netflix.com/title/80057281", series = true)!!
        assertEquals(RokuDeepLink("12", "80057281", "series", true), n)
        assertEquals("episode", RokuLinks.fromUrl("netflix", "https://www.netflix.com/watch/80117542", series = true)!!.mediaType)
        assertEquals("movie", RokuLinks.fromUrl("netflix", "https://www.netflix.com/title/123", series = false)!!.mediaType)
        val d = RokuLinks.fromUrl("disney", "https://www.disneyplus.com/browse/entity-8e06a8b7-d667-4e31-939d-f40a6dd78a88", series = false)!!
        assertEquals("8e06a8b7-d667-4e31-939d-f40a6dd78a88", d.contentId)
        assertEquals("291097", d.appId)
        val p = RokuLinks.fromUrl("prime", "https://watch.amazon.com/detail?gti=amzn1.dv.gti.123", series = true)!!
        assertEquals("amzn1.dv.gti.123", p.contentId)
        assertFalse(p.confirmed)
    }

    @Test fun findsAppsByIdOrName() {
        val netflix = Services.byApiId("netflix")!!
        assertEquals("12", RokuLinks.resolveApp(netflix, mapOf("12" to "Netflix")))
        val hbo = Services.byApiId("hbo")!!
        assertEquals("999", RokuLinks.resolveApp(hbo, mapOf("999" to "HBO Max")))
    }

    @Test
    fun readsWhatsPlaying() {
        val xml = """<?xml version="1.0" encoding="UTF-8" ?>
<player error="false" state="pause">
	<plugin bandwidth="10000000 bps" id="12" name="Netflix"/>
	<format audio="eac3" captions="none" drm="widevine" video="hevc"/>
	<position>1394000 ms</position>
	<duration>3120000 ms</duration>
	<is_live>false</is_live>
</player>"""
        val p = RokuClient.parsePlayer(xml)
        kotlin.test.assertEquals("Netflix", p.app)
        kotlin.test.assertTrue(p.paused)
        kotlin.test.assertEquals(1394000L, p.positionMs)
        kotlin.test.assertEquals(3120000L, p.durationMs)
        kotlin.test.assertEquals("12", p.appId)
        kotlin.test.assertFalse(RokuClient.parsePlayer("""<player error="false" state="close"/>""").playing)
    }

    @Test
    fun netflixWithoutLength() {
        // What Netflix on a Roku can send: a position, no length (or 0), and never a title.
        val p = RokuClient.parsePlayer("""<player error="false" state="play"><plugin id="12" name="Netflix" bandwidth="1 bps"/><position>61000 ms</position><duration>0 ms</duration></player>""")
        kotlin.test.assertTrue(p.playing)
        kotlin.test.assertEquals(61000L, p.positionMs)
        kotlin.test.assertNull(p.durationMs)
        kotlin.test.assertEquals("12", p.appId)
    }
}
