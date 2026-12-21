package app.tvremote.core.firetv

import app.tvremote.core.adb.AdbConnection
import app.tvremote.core.adb.AdbFault
import app.tvremote.core.adb.AdbConnection.Companion.AUTH
import app.tvremote.core.adb.AdbConnection.Companion.CLSE
import app.tvremote.core.adb.AdbConnection.Companion.CNXN
import app.tvremote.core.adb.AdbConnection.Companion.OKAY
import app.tvremote.core.adb.AdbConnection.Companion.OPEN
import app.tvremote.core.adb.AdbConnection.Companion.WRTE
import app.tvremote.core.adb.AdbKey
import app.tvremote.core.adb.AdbNotAllowedException
import java.io.DataInputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A pretend Fire TV running adbd: checks the token signature against the keys it trusts (the way
 * adbd does, by RSA public operation and PKCS#1 type 1 SHA-1 padding), takes a new key when the
 * "user" allows it, and answers shell commands.
 */
private class FakeAdbd(val allowNewKeys: Boolean, val answer: (String) -> String) {
    val server = ServerSocket(0)
    val port get() = server.localPort
    val trusted = CopyOnWriteArrayList<Pair<BigInteger, BigInteger>>()
    val commands = CopyOnWriteArrayList<String>()
    @Volatile var prompts = 0

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { serve(s.getInputStream().let(::DataInputStream), s.getOutputStream()) }; s.close() }
            }
        }
    }

    private fun read(i: DataInputStream): Triple<IntArray, ByteArray, Unit> {
        val h = ByteArray(24); i.readFully(h)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val f = IntArray(6) { b.int }
        val p = ByteArray(f[3]); i.readFully(p)
        check(f[5] == f[0].inv()) { "bad magic" }
        check(f[4] == p.sumOf { it.toInt() and 0xFF }) { "bad checksum" }
        return Triple(f, p, Unit)
    }

    private fun send(o: OutputStream, cmd: Int, a0: Int, a1: Int, p: ByteArray = ByteArray(0)) {
        val b = ByteBuffer.allocate(24 + p.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(cmd).putInt(a0).putInt(a1).putInt(p.size).putInt(p.sumOf { it.toInt() and 0xFF }).putInt(cmd.inv()).put(p)
        synchronized(o) { o.write(b.array()); o.flush() }
    }

    private fun verifies(key: Pair<BigInteger, BigInteger>, token: ByteArray, sig: ByteArray): Boolean {
        val (n, e) = key
        val m = BigInteger(1, sig).modPow(e, n).toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        // m = 01 FF.. 00 DigestInfo(SHA-1) token (leading 00 dropped by BigInteger)
        if (m[0] != 1.toByte()) return false
        val zero = m.indexOfFirst { it == 0.toByte() }
        val tail = m.copyOfRange(zero + 1, m.size)
        return tail.size == 35 && tail.copyOfRange(15, 35).contentEquals(token)
    }

    private fun serve(i: DataInputStream, o: OutputStream) {
        val (cnxn, banner) = read(i)
        check(cnxn[0] == CNXN && String(banner).startsWith("host::"))
        var token = ByteArray(20).also { SecureRandom().nextBytes(it) }
        send(o, AUTH, 1, 0, token)
        while (true) {
            val (f, p) = read(i)
            check(f[0] == AUTH)
            when (f[1]) {
                2 -> if (trusted.any { verifies(it, token, p) }) break else {
                    token = ByteArray(20).also { SecureRandom().nextBytes(it) }
                    send(o, AUTH, 1, 0, token)
                }
                3 -> {
                    prompts++
                    if (!allowNewKeys) return // "Deny": adbd just drops us
                    val b64 = String(p).trimEnd('\u0000').substringBefore(' ')
                    trusted += AdbKey.parseAndroidFormat(Base64.getDecoder().decode(b64))
                    break
                }
            }
        }
        send(o, CNXN, 0x01000000, 4096, "device::ro.product.name=mantis;ro.product.model=AFTMM;ro.product.device=mantis;\u0000".toByteArray())
        var nextRemote = 100
        // Per stream: the chunks still to send, one per client OKAY, like adbd's flow control.
        val pending = HashMap<Int, Pair<Int, ArrayDeque<ByteArray>>>()
        fun step(remote: Int) {
            val (local, q) = pending[remote] ?: return
            val next = q.removeFirstOrNull()
            if (next != null) send(o, WRTE, remote, local, next) else { pending.remove(remote); send(o, CLSE, remote, local) }
        }
        while (true) {
            val (f, p) = read(i)
            when (f[0]) {
                OPEN -> {
                    val local = f[1]; val remote = nextRemote++
                    val cmd = String(p).trimEnd('\u0000').removePrefix("shell:")
                    commands += cmd
                    send(o, OKAY, remote, local)
                    val out = answer(cmd).toByteArray()
                    val half = out.size / 2
                    pending[remote] = local to ArrayDeque(listOf(out.copyOfRange(0, half), out.copyOfRange(half, out.size)).filter { it.isNotEmpty() })
                    step(remote)
                }
                OKAY -> step(f[2])
                CLSE -> pending.remove(f[2])
            }
        }
    }
}

class FakeFireTvTest {
    private val key = AdbKey.generate()

    private val stateOut = """
        |  mWakefulness=Awake
        |  mResumedActivity: ActivityRecord{2b1c3f0 u0 com.netflix.ninja/.MainActivity t41}
    """.trimMargin()

    @Test
    fun androidPublicKeyFormatRoundTrips() {
        val b = AdbKey.androidFormat(key.publicKey)
        assertEquals(524, b.size)
        val (n, e) = AdbKey.parseAndroidFormat(b)
        assertEquals(key.publicKey.modulus, n)
        assertEquals(key.publicKey.publicExponent, e)
        // n0inv * n[0] == -1 mod 2^32
        val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        buf.int; val n0inv = buf.int.toLong() and 0xFFFFFFFFL; val n0 = buf.int.toLong() and 0xFFFFFFFFL
        assertEquals(0xFFFFFFFFL, (n0inv * n0) and 0xFFFFFFFFL)
        assertEquals(key.encode(), AdbKey.decode(key.encode())!!.encode())
    }

    @Test
    fun newPhoneIsAllowedOnceThenSignsInQuietly() {
        val tv = FakeAdbd(allowNewKeys = true) { if (it.startsWith("dumpsys power")) stateOut else "" }
        var prompted = false
        AdbConnection("127.0.0.1", key, tv.port).use { c ->
            c.connect(allowPrompt = true, onPrompt = { prompted = true })
            assertTrue(prompted)
            assertEquals("AFTMM", c.model)
            val st = FireTv.parseState(c.shell(FireTv.STATE_COMMAND))
            assertEquals(true, st.awake)
            assertEquals("com.netflix.ninja", st.app)
        }
        // Second time the key is known: no prompt, and connecting without one allowed works.
        AdbConnection("127.0.0.1", key, tv.port).use { c ->
            c.connect(allowPrompt = false)
            c.shell(FireTv.keyCommand(listOf(FtvKey.DPAD_UP, FtvKey.DPAD_UP)))
        }
        assertEquals(1, tv.prompts)
        assertTrue("input keyevent 19 19" in tv.commands)
    }

    @Test
    fun unknownPhoneWithoutPromptIsRefused() {
        val tv = FakeAdbd(allowNewKeys = true) { "" }
        assertFailsWith<AdbNotAllowedException> { AdbConnection("127.0.0.1", key, tv.port).use { it.connect(allowPrompt = false) } }
        assertEquals(0, tv.prompts)
    }

    @Test
    fun saysWhyItCantBeReached() {
        fun fault(port: Int) = AdbFault.of(assertFailsWith<java.io.IOException> { AdbConnection("127.0.0.1", key, port).use { it.connect(timeoutMs = 400) } })
        val closed = ServerSocket(0).use { it.localPort }
        assertEquals(AdbFault.REFUSED, fault(closed))
        // Takes the connection, then never says a word.
        ServerSocket(0).use { assertEquals(AdbFault.STUCK, fault(it.localPort)) }
        // Takes the connection and hangs up.
        ServerSocket(0).use { s ->
            thread(isDaemon = true) { runCatching { s.accept().use { c -> c.getInputStream().read(ByteArray(64)) } } }
            assertEquals(AdbFault.STUCK, fault(s.localPort))
        }
        assertEquals(AdbFault.SILENT, AdbFault.of(java.net.SocketTimeoutException("failed to connect to /10.0.0.9 (port 5555) after 3500ms")))
        assertEquals(AdbFault.REFUSED, AdbFault.of(java.net.ConnectException("failed to connect to /10.0.0.9 (port 5555): connect failed: ECONNREFUSED (Connection refused)")))
    }

    @Test
    fun deniedPromptFails() {
        val tv = FakeAdbd(allowNewKeys = false) { "" }
        assertFailsWith<java.io.IOException> { AdbConnection("127.0.0.1", key, tv.port).use { it.connect(allowPrompt = true, promptWaitMs = 2000) } }
    }

    @Test
    fun manyCommandsShareOneConnection() {
        val tv = FakeAdbd(allowNewKeys = true) { cmd -> "echo:$cmd" }
        AdbConnection("127.0.0.1", key, tv.port).use { c ->
            c.connect(allowPrompt = true)
            val results = (1..20).map { n -> thread { assertEquals("echo:x$n", c.shell("x$n")) } }
            results.forEach { it.join() }
            assertTrue(c.alive)
        }
    }

    @Test
    fun textIsQuotedForTheShell() {
        assertEquals("input text 'It'\\''s%sAlways%sSunny'", FireTv.textCommand("It's Always Sunny"))
        assertEquals(null, FireTv.textCommand("   "))
        assertEquals(
            "am start -a android.intent.action.VIEW -d 'https://www.disneyplus.com/x' -p 'com.disney.disneyplus'",
            FireTv.viewCommand("https://www.disneyplus.com/x", "com.disney.disneyplus"),
        )
        assertTrue(FireTv.failed("Error: Activity not started, unable to resolve Intent"))
        assertTrue(FireTv.failed("** No activities found to run, monkey aborted."))
        assertFalse(FireTv.failed("Starting: Intent { act=android.intent.action.VIEW }"))
        assertEquals(
            "am start -a android.intent.action.VIEW -d 'https://app.primevideo.com/detail?gti=x' -n com.amazon.firebat/com.amazon.firebatcore.deeplink.DeepLinkRoutingActivity",
            FireTv.viewCommands("https://app.primevideo.com/detail?gti=x", FireTv.PRIME)[1],
        )
        assertEquals("am start -a android.intent.action.VIEW -d 'u' -p 'com.amazon.firebat'", FireTv.viewCommands("u", FireTv.PRIME).first())
        assertTrue(FireTv.launchCommands(FireTv.PRIME).first().startsWith("am start -n com.amazon.firebat/"))
        assertEquals("com.amazon.firebat", FireTv.packages.getValue("prime").first())
    }

    @Test
    fun readsWhatsPlaying() {
        val out = """
            |MEDIA SESSION SERVICE (dumpsys media_session)
            |  Sessions Stack - have 2 sessions:
            |    MediaSessionHelper com.amazon.tv.launcher/MediaSessionHelper (userId=0)
            |      ownerPid=1200, ownerUid=10050, userId=0
            |      package=com.amazon.tv.launcher
            |      active=false
            |      state=PlaybackState {state=1, position=0, buffered position=0, speed=0.0, updated=5000, actions=0}
            |      metadata: size=0, description=null
            |    NetflixSession com.netflix.ninja/NetflixSession (userId=0)
            |      ownerPid=4100, ownerUid=10091, userId=0
            |      package=com.netflix.ninja
            |      active=true
            |      state=PlaybackState {state=3, position=600000, buffered position=0, speed=1.0, updated=1000000, actions=895}
            |      metadata: size=5, description=Chapter One, Stranger Things, null
            |__UPTIME__
            |1010.50 2000.00
        """.trimMargin()
        val p = assertNotNull(FireTv.parsePlaying(out, "com.netflix.ninja", nowMs = 42))
        assertEquals("Netflix", p.app)
        assertTrue(p.playing)
        assertEquals(610_500, p.positionMs)
        assertEquals(42, p.positionAtMs)
        assertEquals("Chapter One", p.title)
        assertEquals("Stranger Things", p.subtitle)
        val paused = FireTv.parsePlaying(out.replace("state=3", "state=2"), null)!!
        assertFalse(paused.playing)
        assertEquals(600_000, paused.positionMs)
        assertEquals(null, FireTv.parsePlaying(out.replace("state=3", "state=1"), null))
        // Left paused behind the home screen (e.g. after sleeping): nothing is playing.
        assertEquals(null, FireTv.parsePlaying(out.replace("state=3", "state=2"), "com.amazon.tv.launcher"))
    }

    @Test
    fun readsSleep() {
        assertEquals(false, FireTv.parseState("  mWakefulness=Asleep\n").awake)
        assertEquals(true, FireTv.parseState("  mWakefulness=Dreaming\n").awake)
        assertEquals(true, FireTv.parseState("  mWakefulness=Dreaming\n").dreaming)
        assertEquals(false, FireTv.parseState("  mWakefulness=Awake\n").dreaming)
        assertEquals(true, FireTv.wakeIfDreamingCommand().contains("input keyevent ${FtvKey.WAKEUP}"))
        assertEquals(false, FtvKey.DPAD_CENTER in FireTv.passThroughKeys)
        assertEquals(null, FireTv.parseState("").awake)
        assertEquals("Fire TV Stick 4K", FireTv.modelName("AFTMM"))
        assertEquals(
            "com.netflix.ninja/.MainActivity".let { "com.netflix.ninja/com.netflix.ninja.MainActivity" },
            FireTv.parseState("  mResumedActivity: ActivityRecord{2b1 u0 com.netflix.ninja/.MainActivity t41}").activity?.let { FireTv.parseComponents(it).first() },
        )
        assertEquals(
            listOf("com.amazon.avod/com.amazon.avod.MainActivity", "com.amazon.avod/com.amazon.avod.TvActivity"),
            FireTv.parseComponents("No activity found\ncom.amazon.avod/.MainActivity\npriority=0 preferredOrder=0\ncom.amazon.avod/com.amazon.avod.TvActivity\n"),
        )
        assertTrue(FireTv.looksLikePrime("com.amazon.avod.thirdpartyclient"))
        val v = FireTv.linkVariants("https://app.primevideo.com/detail?gti=amzn1.dv.gti.242f5d02-0b3e-4f4d-a89b-22da3f65f0ec")
        assertEquals(3, v.size)
        assertEquals("https://www.primevideo.com/detail/amzn1.dv.gti.242f5d02-0b3e-4f4d-a89b-22da3f65f0ec", v[1])
        assertEquals(listOf("https://www.netflix.com/title/1"), FireTv.linkVariants("https://www.netflix.com/title/1"))
        assertFalse(FireTv.looksLikePrime("com.netflix.ninja"))
    }

    @Suppress("unused") private fun sha1(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b)
}
