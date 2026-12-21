package app.tvremote.core.firetv

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import java.io.IOException
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FireRemoteTest {
    private val quick = OkHttpClient.Builder().connectTimeout(500, TimeUnit.MILLISECONDS).readTimeout(300, TimeUnit.MILLISECONDS).retryOnConnectionFailure(false).build()
    private fun client(s: MockWebServer, token: String? = null) = FireRemoteClient("x", token, quick, s.url("/"), s.url("/"))

    @Test fun pairsWithThePinOnTheTv() = runTest {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setBody("""{"description":"OK"}"""))
            s.enqueue(MockResponse().setBody("""{"description":"tok-1"}"""))
            val c = client(s)
            c.showPin("TV Remote")
            s.takeRequest().let {
                assertEquals("/v1/FireTV/pin/display", it.path)
                assertEquals("""{"friendlyName":"TV Remote"}""", it.body.readUtf8())
                assertTrue(it.getHeader("Content-Type")!!.startsWith("application/json"))
                assertNull(it.getHeader("X-Client-Token"))
            }
            assertEquals("tok-1", c.verifyPin(" 1234 "))
            s.takeRequest().let { assertEquals("/v1/FireTV/pin/verify", it.path); assertEquals("""{"pin":"1234"}""", it.body.readUtf8()) }
        }
    }

    @Test fun wrongPinIsExplained() = runTest {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setResponseCode(400))
            s.enqueue(MockResponse().setResponseCode(401))
            s.enqueue(MockResponse().setBody("""{"description":""}"""))
            repeat(3) { assertFailsWith<FireRemoteWrongPinException> { client(s).verifyPin("0000") } }
        }
    }

    @Test fun pressesCarryTheToken() = runTest {
        MockWebServer().use { s ->
            s.enqueue(MockResponse())
            client(s, "tok-1").press(FireRemoteClient.actionFor(FtvKey.DPAD_CENTER)!!)
            val r = s.takeRequest()
            assertEquals("POST", r.method)
            assertEquals("/v1/FireTV?action=select", r.path)
            assertEquals("tok-1", r.getHeader("X-Client-Token"))
        }
    }

    /** A press may go over ADB instead only when the Fire TV certainly didn't take it, or it would count twice. */
    @Test fun saysWhenAPressIsSafeToSendAnotherWay() = runTest {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setResponseCode(403))
            assertFailsWith<FireRemoteNotPairedException> { client(s, "old").press("back") }
            s.enqueue(MockResponse().setResponseCode(500))
            assertFailsWith<FireRemoteNotSentException> { client(s, "t").press("back") }
            s.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val e = assertFailsWith<IOException> { client(s, "t").press("back") }
            assertFalse(e is FireRemoteNotSentException)
        }
        val closed = ServerSocket(0).use { it.localPort }
        MockWebServer().use { s ->
            val url = s.url("/").newBuilder().port(closed).build()
            assertFailsWith<FireRemoteNotSentException> { FireRemoteClient("x", "t", quick, url, url).press("back") }
        }
    }

    @Test fun keysWithNoRemoteNameStayOnAdb() {
        assertNull(FireRemoteClient.actionFor(FtvKey.VOLUME_UP))
        assertNull(FireRemoteClient.actionFor(FtvKey.SLEEP))
        assertNull(FireRemoteClient.actionFor(FtvKey.WAKEUP))
    }
}
