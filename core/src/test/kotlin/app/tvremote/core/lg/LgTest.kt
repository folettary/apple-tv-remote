package app.tvremote.core.lg

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.boolean
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A pretend LG TV: answers registration and SSAP requests the way webOS does. */
private class FakeLgTv(
    val knownKey: String = "abc123key",
    /** Turns down the signed manifest, as newer firmware does. */
    val rejectSigned: Boolean = false,
    val answers: Map<String, String> = emptyMap(),
) : WebSocketListener() {
    val received = CopyOnWriteArrayList<JsonObject>()
    var socket: WebSocket? = null

    override fun onOpen(webSocket: WebSocket, response: Response) { socket = webSocket }
    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }

    override fun onMessage(webSocket: WebSocket, text: String) {
        val msg = Json.parseToJsonElement(text).jsonObject
        received += msg
        val id = msg["id"]!!.jsonPrimitive.content
        when (msg["type"]!!.jsonPrimitive.content) {
            "register" -> {
                val payload = msg["payload"]!!.jsonObject
                val signed = payload["manifest"]!!.jsonObject.containsKey("signed")
                if (rejectSigned && signed) {
                    webSocket.send("""{"type":"error","id":"$id","error":"500 Application error","payload":{}}""")
                    return
                }
                val key = payload["client-key"]?.jsonPrimitive?.content
                if (key == knownKey) {
                    webSocket.send("""{"type":"registered","id":"$id","payload":{"client-key":"$knownKey"}}""")
                } else {
                    webSocket.send("""{"type":"response","id":"$id","payload":{"pairingType":"PROMPT","returnValue":true}}""")
                    // Someone presses Allow on the TV.
                    webSocket.send("""{"type":"registered","id":"$id","payload":{"client-key":"$knownKey"}}""")
                }
            }
            "request", "subscribe" -> {
                val uri = msg["uri"]!!.jsonPrimitive.content.removePrefix("ssap://")
                val body = answers[uri] ?: """{"returnValue":true}"""
                webSocket.send("""{"type":"response","id":"$id","payload":$body}""")
            }
        }
    }
}

class LgTest {
    private fun withTv(tv: FakeLgTv, block: suspend (LgClient) -> Unit) {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().withWebSocketUpgrade(tv))
            val url = server.url("/").toString().replaceFirst("http", "ws")
            // The first address answers nothing (as wss does on an older TV): the client moves on.
            val client = LgClient("x", OkHttpClient(), urls = listOf("ws://127.0.0.1:1/", url))
            try {
                runBlocking { block(client) }
            } finally {
                client.close()
                tv.socket?.close(1000, null)
                Thread.sleep(100)
            }
        }
    }

    @Test fun firstConnectionAsksOnTheTvAndKeepsTheKey() = withTv(FakeLgTv()) { c ->
        var asked = false
        val key = c.connect(null, allowPrompt = true, onPrompt = { asked = true })
        assertTrue(asked)
        assertEquals("abc123key", key)
    }

    @Test fun storedKeyGoesStraightIn() {
        val tv = FakeLgTv()
        withTv(tv) { c ->
            assertEquals("abc123key", c.connect("abc123key"))
            val reg = tv.received.first()["payload"]!!.jsonObject
            assertEquals("abc123key", reg["client-key"]!!.jsonPrimitive.content)
            assertEquals("PROMPT", reg["pairingType"]!!.jsonPrimitive.content)
        }
    }

    @Test fun aForgottenKeyMeansPairAgainNotAQuestionOnTheTv() = withTv(FakeLgTv()) { c ->
        assertFailsWith<LgNotPairedException> { c.connect("old-key") }
    }

    @Test fun newerFirmwareGetsTheUnsignedManifest() {
        val tv = FakeLgTv(rejectSigned = true)
        withTv(tv) { c ->
            assertEquals("abc123key", c.connect("abc123key"))
            val second = tv.received[1]["payload"]!!.jsonObject["manifest"]!!.jsonObject
            assertFalse(second.containsKey("signed"))
            assertTrue(second["permissions"]!!.jsonArray.any { it.jsonPrimitive.content == "READ_POWER_STATE" })
        }
    }

    @Test fun saysItsVolumeAndGoesStraightToOne() {
        val tv = FakeLgTv(answers = mapOf("audio/getVolume" to """{"returnValue":true,"volumeStatus":{"adjustVolume":true,"maxVolume":100,"muteStatus":true,"volume":18}}"""))
        withTv(tv) { c ->
            c.connect("abc123key")
            val seen = mutableListOf<LgVolume?>()
            c.watchVolume { seen += it }
            assertEquals(listOf<LgVolume?>(LgVolume(18, true, 100)), seen)
            c.setVolume(22)
            assertEquals("22", tv.received.last()["payload"]!!.jsonObject["volume"]!!.jsonPrimitive.content)
        }
        fun parse(s: String) = LgClient.parseVolume(kotlinx.serialization.json.Json.parseToJsonElement(s).jsonObject)
        assertEquals(LgVolume(9, false, 100), parse("""{"returnValue":true,"volume":9,"muted":false,"scenario":"mastervolume_tv_speaker"}"""))
        // The sound is on a receiver or soundbar: the TV's number isn't what you hear.
        assertEquals(null, parse("""{"volumeStatus":{"adjustVolume":false,"volume":100}}"""))
        assertEquals(null, parse("""{"volume":-1}"""))
    }

    @Test fun powerVolumeAndMute() {
        val tv = FakeLgTv(
            answers = mapOf(
                LgClient.GET_POWER_STATE to """{"returnValue":true,"state":"Active"}""",
                "audio/getStatus" to """{"returnValue":true,"mute":false,"volume":12}""",
            ),
        )
        withTv(tv) { c ->
            c.connect("abc123key")
            assertTrue(c.powerState().isOn)
            c.volumeStep(up = true)
            c.muteToggle()
            c.turnOff()
            val uris = tv.received.drop(1).map { it["uri"]!!.jsonPrimitive.content }
            assertEquals(
                listOf("ssap://${LgClient.GET_POWER_STATE}", "ssap://audio/volumeUp", "ssap://audio/getStatus", "ssap://audio/setMute", "ssap://system/turnOff"),
                uris,
            )
            assertTrue(tv.received.first { it["uri"]?.jsonPrimitive?.content == "ssap://audio/setMute" }["payload"]!!.jsonObject["mute"]!!.jsonPrimitive.boolean)
        }
    }

    @Test fun aRefusedCommandIsExplained() {
        val tv = FakeLgTv(answers = mapOf("audio/volumeUp" to """{"returnValue":false,"errorText":"no sound output"}"""))
        withTv(tv) { c ->
            c.connect("abc123key")
            val e = assertFailsWith<LgException> { c.volumeStep(up = true) }
            assertTrue(e.message!!.contains("no sound output"))
        }
    }

    @Test fun readsPowerStatesLikeHomeAssistant() {
        assertTrue(LgPower("Active").isOn)
        assertTrue(LgPower("Screen Off").isOn)
        assertTrue(LgPower("Screen Off").screenOff)
        assertTrue(LgPower("Active", "Request Screen Saver").isOn)
        assertFalse(LgPower("Active Standby").isOn)
        assertFalse(LgPower("Power Off").isOn)
        assertFalse(LgPower("Suspend").isOn)
        assertFalse(LgPower(null).isOn)
        // Turning off with the TV's own remote: "processing" says so before "state" changes.
        assertFalse(LgPower("Active", "Request Power Off").isOn)
        assertFalse(LgPower("Active", "Prepare Active Standby").isOn)
    }

    @Test fun readsMacAddressesForWakingIt() {
        val info = Json.parseToJsonElement(
            """{"returnValue":true,"wiredInfo":{"macAddress":"A8:23:FE:01:02:03"},"wifiInfo":{"macAddress":"a8-23-fe-04-05-06"},"p2pInfo":{"macAddress":"aa:bb:cc:dd:ee:ff"}}""",
        ).jsonObject
        assertEquals(listOf("a8:23:fe:01:02:03", "a8:23:fe:04:05:06"), LgClient.parseMacs(info))
        assertEquals(emptyList(), LgClient.parseMacs(Json.parseToJsonElement("""{"wiredInfo":{"macAddress":"00:00:00:00:00:00"}}""").jsonObject))
        assertNull(LgClient.parsePower(Json.parseToJsonElement("{}").jsonObject).state)
    }
}
