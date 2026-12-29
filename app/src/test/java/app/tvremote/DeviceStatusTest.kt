package app.tvremote

import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.googletv.GoogleTvIdentity
import app.tvremote.data.TvEntry
import app.tvremote.devices.HomeWifi
import app.tvremote.devices.LinkStatus
import app.tvremote.devices.lookWords
import app.tvremote.ui.DeviceState
import app.tvremote.ui.Tone
import app.tvremote.ui.panelStateNow
import app.tvremote.ui.samsungStateNow
import app.tvremote.ui.smartStateNow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A device answering plain HTTP(S) requests on its own loopback address. */
private class FakeHttp(private val server: ServerSocket, private val answer: (method: String, path: String, body: String) -> String?) : AutoCloseable {
    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        s.use {
                            it.soTimeout = 3000
                            val r = it.getInputStream().bufferedReader()
                            val (method, path) = (r.readLine() ?: return@use).split(' ')
                            var length = 0
                            while (true) { val h = r.readLine(); if (h.isNullOrEmpty()) break; if (h.startsWith("Content-Length:", true)) length = h.substringAfter(':').trim().toInt() }
                            val body = CharArray(length).also { b -> var n = 0; while (n < length) n += r.read(b, n, length - n) }.concatToString()
                            val out = answer(method, path, body)
                            it.getOutputStream().apply { write("HTTP/1.1 ${when (out) { null -> 404; "403" -> 403; else -> 200 }} X\r\nContent-Length: ${out.orEmpty().length}\r\nConnection: close\r\n\r\n${out.orEmpty()}".toByteArray()); flush() }
                        }
                    }
                }
            }
        }
    }
    override fun close() { server.close() }
}

/**
 * A Roku, as a stick behind a TV ([stick]: it always says it's on, and its TV misses a wake while it's still
 * shutting down) or a Roku TV (it says so itself; the first [deaf] power presses do nothing).
 */
private class Roku(ip: String, val stick: Boolean, val serial: String = "S1", @Volatile var deaf: Int = 0, @Volatile var tvOn: Boolean = false) : AutoCloseable {
    @Volatile var app: String? = "Netflix"
    @Volatile var offAt = 0L
    /** "Control by mobile apps" is off: every request gets a 403. */
    @Volatile var refuses = false
    val told = CopyOnWriteArrayList<String>()
    private val http = FakeHttp(ServerSocket(8060, 50, InetAddress.getByName(ip))) { method, path, _ ->
        if (refuses) "403" else {
        if (method == "POST") {
            told += path.substringAfterLast('/')
            val works = if (path.contains("Power") && deaf > 0) { deaf--; false } else true
            when {
                !works -> Unit
                path.endsWith("/PowerOff") -> { tvOn = false; offAt = System.currentTimeMillis() }
                path.endsWith("/PowerOn") -> tvOn = true
                path.endsWith("/Home") && System.currentTimeMillis() - offAt > SHUTDOWN_MS -> tvOn = true
            }
        }
        when {
            path.endsWith("device-info") -> "<device-info><serial-number>$serial</serial-number><is-tv>${!stick}</is-tv><power-mode>${if (stick || tvOn) "PowerOn" else "DisplayOff"}</power-mode></device-info>"
            path.endsWith("active-app") -> app?.let { "<active-app><app id=\"12\" type=\"appl\">$it</app></active-app>" } ?: "<active-app><app>Roku</app></active-app>"
            path.endsWith("media-player") -> "<player state=\"close\"/>"
            else -> ""
        }
        }
    }
    override fun close() = http.close()
    companion object { const val SHUTDOWN_MS = 4000L }
}

/**
 * On, off and not answering come from the devices, not from the buttons pressed (Ryan, Dec 28: at another
 * house the Roku read as not connected though its power button worked, refresh did nothing, and after a
 * quick off and on the app said On with the TV off). Against devices that really answer, of every kind that
 * can be stood in for here.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], application = HouseApp::class)
class DeviceStatusTest {
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub
    private val open = mutableListOf<AutoCloseable>()
    private val said = CopyOnWriteArrayList<String>()
    private val offers = CopyOnWriteArrayList<String>()
    /** Every state the room's device showed, in order. */
    private val shown = CopyOnWriteArrayList<String>()
    private fun <T : AutoCloseable> T.up(): T = also { open += it }

    @Before fun listen() {
        hub.pretendAt("home", true)
        hub.scope.launch { hub.messages.collect { said += it } }
        hub.scope.launch { hub.offers.collect { offers += it.text } }
    }
    @After fun quiet() { hub.discovery.pretendRokus = null; hub.inForeground = false; open.forEach { it.close() } }

    private fun room(vararg e: TvEntry) { hub.prefs.extraTvs = e.toList(); hub.switchTo(e[0].id); Thread.sleep(300) }
    private fun roku(ip: String, stick: Boolean, id: String = "tom", serial: String = "S1") = TvEntry(id, "roku", id, ip, serial = serial, isTv = !stick)
    private fun wait(what: String, ms: Long = 45_000, until: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            smartStateNow(hub)?.text?.let { if (shown.lastOrNull() != it) shown += it }
            if (until()) return
            Thread.sleep(30)
        }
        throw AssertionError("Never happened: $what (shown $shown, said $said, offered $offers)")
    }
    private val state: DeviceState get() = smartStateNow(hub)!!
    private fun ask() = runBlocking { hub.refreshActivePower() }
    private fun settled() = !hub.poweringOn.value && !hub.poweringOff.value

    // -------------------------------------------------------------- finding

    @Test fun lookAgainFindsARokuThatMovedAndSaysSo() {
        Roku("127.0.0.62", stick = true).up(); Roku("127.0.0.63", stick = true, serial = "S2").up()
        hub.discovery.pretendRokus = emptyList()
        room(roku("127.0.0.98", stick = true), roku("127.0.0.99", stick = true, id = "den", serial = "S2"))
        ask()
        assertEquals("Not answering", state.word)
        runBlocking { hub.lookForDevices(byHand = true) }
        wait("said it's still gone", 5000) { said.lastOrNull() == "Searched the Wi-Fi. No answer from the Roku." }

        val log = hub.prefs.connectionLog.first()
        assertTrue(log, "127.0.0.98:8060" in log && log.endsWith("Searched the Wi-Fi. No answer from the Roku."))

        hub.discovery.pretendRokus = listOf("127.0.0.63", "127.0.0.62")
        runBlocking { hub.lookForDevices(byHand = true) }
        assertEquals(LinkStatus.CONNECTED, hub.roku.status.value)
        wait("said it's found", 3000) { said.lastOrNull() == "Found the Roku." }
        assertEquals("Both rooms' Rokus are at their new addresses", listOf("127.0.0.62", "127.0.0.63"), hub.prefs.extraTvs.map { it.ip })
    }

    @Test fun aDeviceThatStopsAnsweringIsLookedForByItself() {
        Roku("127.0.0.64", stick = true).up()
        hub.discovery.pretendRokus = listOf("127.0.0.64")
        hub.inForeground = true
        room(roku("127.0.0.98", stick = true))
        wait("found without a tap", 20_000) { hub.roku.status.value == LinkStatus.CONNECTED && hub.roku.entry?.ip == "127.0.0.64" }
        assertTrue("Nothing said: you didn't ask", said.isEmpty())
    }

    @Test fun aRokuThatTurnsTheAppAwayIsBlockingNotMissing() {
        val r = Roku("127.0.0.74", stick = true).up().apply { refuses = true }
        hub.discovery.pretendRokus = emptyList()
        room(roku("127.0.0.74", stick = true)); ask()
        assertEquals(LinkStatus.CONNECTED, hub.roku.status.value)
        assertFalse("The pad says which setting to change", hub.roku.controlAllowed.value)
        r.refuses = false; ask()
        assertTrue("Allowed again: noticed by itself", hub.roku.controlAllowed.value)
    }

    @Test fun aRokuAddedWithoutItsSerialLearnsIt() {
        Roku("127.0.0.75", stick = true).up()
        room(TvEntry("tom", "roku", "tom", "127.0.0.75", isTv = false)); ask()
        assertEquals("S1", hub.prefs.extraTvs.single().serial)
    }

    @Test fun saysWhenThePhoneIsOnAnotherNetwork() {
        assertEquals(null, HomeWifi.apart("Roku", "192.168.86.42", "192.168.86.30", 24))
        assertEquals("A mesh router's wide network is one network", null, HomeWifi.apart("Roku", "192.168.70.4", "192.168.68.60", 22))
        assertTrue(HomeWifi.apart("Roku", "192.168.86.42", "192.168.1.23", 24)!!.startsWith("This phone is on a different network (192.168.1.23) than the Roku was (192.168.86.42)."))
        assertTrue(HomeWifi.apart("Roku", "192.168.86.42", null, 24)!!.startsWith("This phone isn't on Wi-Fi."))
    }

    @Test fun lookAgainWords() {
        assertEquals("Found the Roku and Vizio." to false, lookWords(listOf("Roku" to true, "Vizio" to true)))
        assertEquals("Found the TV. No answer from the Apple TV and Sonos." to true, lookWords(listOf("TV" to true, "Apple TV" to false, "Sonos" to false)))
    }

    // -------------------------------------------------------------- sticks

    @Test fun aStickTurnedOnRightAfterOffWaitsForItsTv() {
        val r = Roku("127.0.0.65", stick = true, tvOn = true).up()
        hub.inForeground = true
        room(roku("127.0.0.65", stick = true)); ask()
        hub.allOff(); wait("off") { !r.tvOn && settled() }
        hub.allOn(); wait("on") { settled() }
        assertTrue("The TV really came on (told ${r.told})", r.tvOn)
        assertTrue("Never On, only awake: $shown", shown.none { it.startsWith("On") } && state.text == "Awake · Netflix")
        wait("woken once more, then asked about the TV", 15_000) { r.told.count { it == "Home" } == 2 && offers == listOf("TV still off?") }
    }

    @Test fun aStickThatWentHomeByItselfIsNotOn() {
        val r = Roku("127.0.0.66", stick = true, tvOn = true).up()
        room(roku("127.0.0.66", stick = true)); ask()
        hub.allOff(); wait("off") { settled() && state.word == "Asleep" }
        r.app = null; ask()
        assertEquals("Asleep", state.word)
        assertEquals("The notification's power button turns it on, not off again", false, ask())
        r.app = "Hulu"; ask()
        assertEquals("Someone opened another app: awake", "Awake · Hulu", state.text)
    }

    // ------------------------------------------- TVs that say it themselves

    @Test fun aRokuTvThatMissedThePressGetsItAgainAndNeverSaysOnEarly() {
        val r = Roku("127.0.0.67", stick = false, deaf = 1).up()
        room(roku("127.0.0.67", stick = false)); ask()
        assertEquals("Standby", state.word)
        shown.clear()
        hub.allOn(); wait("on") { if (state.word == "On" && !r.tvOn) throw AssertionError("Said On with the TV off"); r.tvOn && settled() }
        assertEquals(listOf("PowerOn", "PowerOn"), r.told.toList())
        assertTrue("$shown", "Turning on…" in shown && state.word == "On")
    }

    @Test fun aRokuTvThatWontTurnOnSaysSo() {
        Roku("127.0.0.68", stick = false, deaf = 99).up()
        room(roku("127.0.0.68", stick = false)); ask()
        hub.allOn(); wait("gave up") { settled() }
        assertEquals("Standby", state.word)
        wait("said so", 3000) { said.any { it.startsWith("tom didn't turn on.") } }
        assertEquals("The pad lets go", null, hub.powerIntent.value)
    }

    @Test fun aRokuTvThatStaysOnIsStillOn() {
        Roku("127.0.0.69", stick = false, deaf = 99, tvOn = true).up()
        room(roku("127.0.0.69", stick = false)); ask()
        hub.allOff(); wait("turning off", 5000) { state.word == "Turning off…" }
        wait("gave up") { settled() }
        assertEquals("On", state.word)
        wait("said so", 3000) { said.any { it.startsWith("tom didn't turn off.") } }
    }

    @Test fun quietIsOffOnlyForATvThatSaidSo() {
        val r = Roku("127.0.0.70", stick = false, tvOn = true).up()
        room(roku("127.0.0.70", stick = false)); ask()
        r.close(); ask()
        assertEquals("On a moment ago, then gone", "Not answering" to Tone.PROBLEM, state.word to state.tone)
        val again = Roku("127.0.0.70", stick = false).up(); ask()
        assertEquals("Standby", state.word)
        again.close(); ask()
        assertEquals("Said it was off, then left the network", "Off" to Tone.OFF, state.word to state.tone)
    }

    @Test fun aGoogleTvWhoseAnswerGotLostIsntToggledBackOff() {
        val g = FakeGoogleTv("127.0.0.71", 20, "com.netflix.ninja").up().apply { on = false; silent = true }
        room(TvEntry("goog", "googletv", "Bedroom", "127.0.0.71"))
        wait("connected") { state.word == "Standby" }
        hub.allOn(); wait("on") { settled() }
        assertTrue("Still on", g.on)
        assertEquals("One press of a key that toggles", 1, g.keys.count { it == 26 })
        assertEquals("On · Netflix", state.text)
    }

    @Test fun aVizioBesideAStickSaysWhetherTheTvIsOn() {
        val roku = Roku("127.0.0.72", stick = true).up()
        var on = false; var deaf = 1
        fun ok(items: String) = """{"STATUS":{"RESULT":"SUCCESS","DETAIL":"Success"},"ITEMS":[$items]}"""
        FakeHttp(tls().createServerSocket(7345, 20, InetAddress.getByName("127.0.0.72"))) { m, path, body ->
            if (m == "PUT" && body.contains("\"CODESET\":11")) { if (deaf > 0) deaf-- else on = body.contains("\"CODE\":1,") }
            ok("""{"CNAME":"power_mode","VALUE":${if (on) 1 else 0}}""")
        }.up()
        hub.prefs.devices("tom").apply { vizioHost = "127.0.0.72:7345"; vizioToken = "t" }
        room(roku("127.0.0.72", stick = true)); ask()
        assertEquals("Standby", panelStateNow(hub)!!.word)
        assertFalse(hub.tvUnseen)
        hub.allOn()
        wait("turning on", 5000) { panelStateNow(hub)!!.word == "Turning on…" }
        wait("on") { settled() }
        assertTrue(on)
        assertEquals("The TV itself says it's on", "On" to "On · Netflix", panelStateNow(hub)!!.word to state.text)
        assertTrue("No question about a TV that answers (told ${roku.told})", offers.isEmpty())
    }

    @Test fun aSamsungIsOnWhenItSaysSo() {
        var on = false
        val tv = FakeHttp(ServerSocket(8001, 20, InetAddress.getByName("127.0.0.73"))) { _, _, _ -> """{"device":{"name":"TV","modelName":"QN","wifiMac":"aa:bb:cc:dd:ee:ff","PowerState":"${if (on) "on" else "standby"}"}}""" }.up()
        hub.prefs.devices("sam").apply { tvIp = "127.0.0.73"; tvMac = "aa:bb:cc:dd:ee:ff" }
        room(TvEntry("sam", "room", "Family room", ""))
        ask()
        assertEquals("Standby", samsungStateNow(hub)!!.word)
        hub.tvPower(true)
        Thread.sleep(3000)
        assertEquals("Asked to, but it hasn't said so", "Turning on…", samsungStateNow(hub)!!.word)
        assertNotEquals(true, hub.tv.isOn.value)
        on = true
        wait("on") { settled() }
        assertEquals("On", samsungStateNow(hub)!!.word)
        tv.close(); ask()
        assertEquals("Not answering", samsungStateNow(hub)!!.word)
    }

    private fun tls(): javax.net.ServerSocketFactory {
        val me = GoogleTvIdentity.generate("tv")
        val keys = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply { load(null); setKeyEntry("tv", java.security.KeyFactory.getInstance("RSA").generatePrivate(java.security.spec.PKCS8EncodedKeySpec(me.keyPkcs8)), CharArray(0), arrayOf(me.certificate)) }
        val kmf = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, CharArray(0)) }
        return javax.net.ssl.SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }.serverSocketFactory
    }
}
