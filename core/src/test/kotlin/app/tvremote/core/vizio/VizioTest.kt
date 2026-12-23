package app.tvremote.core.vizio

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VizioTest {
    private val ok = """"STATUS": {"RESULT": "SUCCESS", "DETAIL": "Success"}"""
    private fun json(s: String) = Json.parseToJsonElement(s) as JsonObject

    @Test fun pairsWithThePinOnTheTv() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{$ok, "ITEM": {"CHALLENGE_TYPE": 1, "PAIRING_REQ_TOKEN": 559310}}"""))
            server.enqueue(MockResponse().setBody("""{$ok, "ITEM": {"AUTH_TOKEN": "Zmy0sr8nbk"}}"""))
            val c = VizioClient("x", base = server.url("/"))
            val p = c.startPairing("tvremote-1", "TV Remote")
            assertEquals(VizioPairing(1, 559310), p)
            val start = server.takeRequest()
            assertEquals("PUT", start.method)
            assertEquals("/pairing/start", start.path)
            assertEquals("tvremote-1", json(start.body.readUtf8())["DEVICE_ID"]!!.jsonPrimitive.content)
            assertEquals("Zmy0sr8nbk", c.finishPairing("tvremote-1", p, " 1234 "))
            val pair = json(server.takeRequest().body.readUtf8())
            assertEquals("1234", pair["RESPONSE_VALUE"]!!.jsonPrimitive.content)
            assertEquals(559310, pair["PAIRING_REQ_TOKEN"]!!.jsonPrimitive.int)
        }
    }

    @Test fun wrongPinIsExplained() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"STATUS": {"RESULT": "INVALID_PIN", "DETAIL": "Invalid PIN"}}"""))
            val c = VizioClient("x", base = server.url("/"))
            assertFailsWith<VizioWrongPinException> { c.finishPairing("id", VizioPairing(1, 2), "0000") }
        }
    }

    @Test fun sendsKeysWithTheToken() = runTest {
        MockWebServer().use { server ->
            repeat(3) { server.enqueue(MockResponse().setBody("{$ok}")) }
            val c = VizioClient("x", token = "Zmy0sr8nbk", base = server.url("/"))
            c.volumeStep(up = true)
            val r = server.takeRequest()
            assertEquals("/key_command/", r.path)
            assertEquals("Zmy0sr8nbk", r.getHeader("AUTH"))
            val key = json(r.body.readUtf8())["KEYLIST"]!!.jsonArray[0].jsonObject
            assertEquals(5, key["CODESET"]!!.jsonPrimitive.int)
            assertEquals(1, key["CODE"]!!.jsonPrimitive.int)
            assertEquals("KEYPRESS", key["ACTION"]!!.jsonPrimitive.content)
            c.powerOff()
            json(server.takeRequest().body.readUtf8())["KEYLIST"]!!.jsonArray[0].jsonObject.let {
                assertEquals(11, it["CODESET"]!!.jsonPrimitive.int); assertEquals(0, it["CODE"]!!.jsonPrimitive.int)
            }
            c.powerOn()
            assertEquals(1, json(server.takeRequest().body.readUtf8())["KEYLIST"]!!.jsonArray[0].jsonObject["CODE"]!!.jsonPrimitive.int)
        }
    }

    @Test fun lostPairingIsExplained() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403))
            server.enqueue(MockResponse().setBody("""{"STATUS": {"RESULT": "INVALID_AUTH_TOKEN"}}"""))
            val c = VizioClient("x", token = "old", base = server.url("/"))
            assertFailsWith<VizioNotPairedException> { c.muteToggle() }
            assertFailsWith<VizioNotPairedException> { c.muteToggle() }
        }
    }

    @Test fun readsPowerVolumeAndInfo() {
        assertTrue(VizioClient.parsePowerMode(json("""{$ok, "ITEMS": [{"CNAME": "power_mode", "TYPE": "T_VALUE_V1", "VALUE": 1}]}""")))
        assertFalse(VizioClient.parsePowerMode(json("""{$ok, "ITEMS": [{"CNAME": "power_mode", "VALUE": 0}]}""")))
        assertFalse(VizioClient.parsePowerMode(json("""{$ok}""")))
        assertEquals(23, VizioClient.parseItemValue(json("""{$ok, "ITEMS": [{"HASHVAL": 1, "CNAME": "volume", "TYPE": "T_VALUE_ABS_V1", "VALUE": 23}]}"""), "volume"))
        assertNull(VizioClient.parseItemValue(json("""{$ok, "ITEMS": []}"""), "volume"))
        assertEquals(true, VizioClient.parseMuted(json("""{$ok, "ITEMS": [{"CNAME": "mute", "TYPE": "T_LIST_V1", "VALUE": "On"}]}""")))
        assertEquals(false, VizioClient.parseMuted(json("""{$ok, "ITEMS": [{"CNAME": "mute", "VALUE": "Off"}]}""")))
        assertNull(VizioClient.parseMuted(json("""{$ok, "ITEMS": []}""")))
        val info = VizioClient.parseDeviceInfo(json("""{$ok, "ITEMS": [{"VALUE": {"MODEL_NAME": "V505-J09", "NAME": "Den TV"}}]}"""))
        assertEquals(VizioInfo("Den TV", "V505-J09"), info)
        assertEquals("M65Q7-H1", VizioClient.parseDeviceInfo(json("""{$ok, "ITEMS": [{"VALUE": {"SYSTEM_INFO": {"MODEL_NAME": "M65Q7-H1"}}}]}""")).model)
    }
}
