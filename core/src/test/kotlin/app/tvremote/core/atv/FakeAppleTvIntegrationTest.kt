package app.tvremote.core.atv

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * End-to-end check against pyatv's fake Apple TV (tests/fake_device/companion.py), which
 * implements the real pairing, verification and encryption. Runs only when FAKE_ATV_PORT is
 * set; see scripts/run-fake-atv.md. The fake device's PIN is always 1111.
 */
class FakeAppleTvIntegrationTest {
    private val port = System.getenv("FAKE_ATV_PORT")?.toIntOrNull()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val identity = ClientIdentity(name = "Test Phone")

    @Test
    fun pairConnectAndControl() = runBlocking {
        val port = port ?: return@runBlocking

        // Wrong PIN is reported as such.
        val bad = AppleTvClient("127.0.0.1", port, identity, scope).startPairing()
        assertFailsWith<WrongPinException> { bad.finish("9999") }
        bad.cancel()

        val creds = AppleTvClient("127.0.0.1", port, identity, scope).startPairing().finish("1111")
        val restored = HapCredentials.parse(creds.serialize())

        val client = AppleTvClient("127.0.0.1", port, identity, scope)
        client.connect(restored)
        client.press(AtvButton.UP)
        client.press(AtvButton.SELECT)
        client.launchApp("com.netflix.Netflix")
        client.openUrl("https://www.netflix.com/title/80057281")
        assertEquals(mapOf("com.netflix.Netflix" to "Netflix", "com.wbd.stream" to "HBO Max"), client.appList())
        client.sleep()
        client.wake()
        client.close()
        println("FAKE_ATV_OK")
    }
}
