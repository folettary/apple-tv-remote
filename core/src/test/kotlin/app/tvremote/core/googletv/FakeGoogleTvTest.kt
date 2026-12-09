package app.tvremote.core.googletv

import app.tvremote.core.atv.PbMessage
import app.tvremote.core.atv.PbWriter
import java.security.MessageDigest
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pairs and remotes against a fake Google TV that checks the protocol the way a real one does. */
class FakeGoogleTvTest {
    private val phone = GoogleTvIdentity.generate()
    private val tv = GoogleTvIdentity.generate("tv")

    private fun server(): SSLServerSocket =
        (tv.sslContext().serverSocketFactory.createServerSocket(0) as SSLServerSocket).apply { needClientAuth = true }

    private fun outer() = PbWriter().int(1, 2).int(2, 200)

    /** Runs the TV's side of pairing; returns the code it "shows" via [shown]. */
    private fun fakePairing(ss: SSLServerSocket, shown: (String) -> Unit, result: (Boolean) -> Unit) = thread {
        (ss.accept() as SSLSocket).use { s ->
            s.startHandshake()
            val client = s.session.peerCertificates[0]
            fun read() = PbMessage.read(Frames.read(s.inputStream))
            fun send(w: PbWriter) = Frames.write(s.outputStream, w.toBytes())
            val req = read(); assertEquals("atvremote", req.msg(10)?.str(1))
            send(outer().msg(11, PbWriter().str(1, "tv")))
            val opt = read(); assertEquals(3, opt.msg(20)?.msg(1)?.int(1))
            send(outer().msg(20, PbWriter().msg(1, PbWriter().int(1, 3).int(2, 6)).int(3, 1)))
            read().also { assertTrue(it.has(30)) }
            send(outer().msg(31, PbWriter()))
            // The code: 4 random hex digits, led by the first byte of the hash over both keys and them.
            val tail = "A1B2"
            val (cm, ce) = GoogleTvIdentity.rsaParts(client)
            val (sm, se) = GoogleTvIdentity.rsaParts(tv.certificate)
            val hash = MessageDigest.getInstance("SHA-256").run {
                update(cm); update(ce); update(sm); update(se); update(byteArrayOf(0xA1.toByte(), 0xB2.toByte())); digest()
            }
            shown("%02X".format(hash[0]) + tail)
            val secret = read().msg(40)?.bytes(1)
            val ok = secret?.contentEquals(hash) == true
            send(if (ok) outer().msg(41, PbWriter().bytes(1, hash)) else PbWriter().int(1, 2).int(2, 402))
            result(ok)
        }
    }

    @Test fun pairsWithTheCodeOnScreen() {
        val ss = server()
        var code = ""
        var ok = false
        val t = fakePairing(ss, { code = it }, { ok = it })
        GoogleTvPairing("127.0.0.1", phone, ss.localPort).use { p ->
            p.start("Test phone")
            Thread.sleep(200)
            p.finish(code)
        }
        t.join(5000)
        assertTrue(ok)
    }

    @Test fun wrongCodeIsCaughtBeforeSending() {
        val ss = server()
        var code = ""
        fakePairing(ss, { code = it }, { })
        GoogleTvPairing("127.0.0.1", phone, ss.localPort).use { p ->
            p.start("Test phone")
            Thread.sleep(200)
            val wrong = (if (code.startsWith("00")) "01" else "00") + code.substring(2)
            assertFailsWith<GoogleTvPairingException> { p.finish(wrong) }
        }
    }

    @Test fun remoteAnswersTheTvAndSendsKeysLinksAndText() {
        val ss = server()
        val got = mutableListOf<PbMessage>()
        val t = thread {
            (ss.accept() as SSLSocket).use { s ->
                fun read() = PbMessage.read(Frames.read(s.inputStream))
                fun send(w: PbWriter) = Frames.write(s.outputStream, w.toBytes())
                send(PbWriter().msg(1, PbWriter().int(1, 0x3FF).msg(2, PbWriter().str(1, "Model").str(2, "Vendor"))))
                val cfg = read(); assertEquals(GoogleTvRemote.FEATURES, cfg.msg(1)?.int(1))
                send(PbWriter().msg(2, PbWriter().int(1, 0x3FF)))
                assertTrue(read().has(2))
                send(PbWriter().msg(40, PbWriter().bool(1, true)))
                send(PbWriter().msg(50, PbWriter().int(6, 100).int(7, 12)))
                send(PbWriter().msg(8, PbWriter().int(1, 7)))
                assertEquals(7, read().msg(9)?.int(1))
                send(PbWriter().msg(20, PbWriter().msg(1, PbWriter().int(1, 5).str(12, "com.netflix.ninja")).msg(2, PbWriter().int(1, 9))))
                repeat(3) { got += read() }
            }
        }
        GoogleTvRemote("127.0.0.1", phone, ss.localPort).use { r ->
            r.connect()
            assertEquals(true, r.isOn)
            Thread.sleep(300)
            assertEquals("com.netflix.ninja", r.currentApp)
            assertEquals(12, r.volumeLevel)
            r.key(GtvKey.DPAD_CENTER)
            r.openLink("https://www.netflix.com/title/80057281?source=30")
            r.type("Severance")
            t.join(5000)
        }
        assertEquals(GtvKey.DPAD_CENTER, got[0].msg(10)?.int(1))
        assertEquals(GtvKey.SHORT, got[0].msg(10)?.int(2))
        assertEquals("https://www.netflix.com/title/80057281?source=30", got[1].msg(90)?.str(1))
        val edit = got[2].msg(21)!!
        assertEquals(5, edit.int(1)); assertEquals(9, edit.int(2))
        assertEquals("Severance", edit.msg(3)?.msg(2)?.str(3))
    }

    @Test fun identitySurvivesSaving() {
        val back = GoogleTvIdentity.decode(phone.encode())!!
        assertTrue(back.certificate.encoded.contentEquals(phone.certificate.encoded))
        back.socketFactory()
    }

    @Test fun netflixLinksGetTheTvTag() {
        assertEquals("https://www.netflix.com/title/1?source=30", GoogleTvLinks.forTv("netflix", "https://www.netflix.com/title/1"))
        assertEquals("https://www.disneyplus.com/x", GoogleTvLinks.forTv("disney", "https://www.disneyplus.com/x"))
    }

    @Test fun primeTitlesUseThePrimeAppLink() {
        val gti = "amzn1.dv.gti.a51d4839-5a97-4ead-83d0-df64d0a6510d"
        val app = "https://app.primevideo.com/detail?gti=$gti"
        assertEquals(app, GoogleTvLinks.tvLink("prime", "https://watch.amazon.com/detail?gti=$gti"))
        assertEquals(app, GoogleTvLinks.tvLink("prime", "https://www.amazon.com/gp/video/detail/$gti/ref=atv_dp"))
        assertEquals(app, GoogleTvLinks.tvLink("prime", "https://www.primevideo.com/detail?gti=amzn1.dv.gti.a51d4839-5a97-4ead-83d0-df64d0a6510d&r=web"))
        assertEquals(app, GoogleTvLinks.tvLink("prime", "https://x.example/r?u=https%3A%2F%2Fwatch.amazon.com%2Fdetail%3Fgti%3D$gti"))
        assertEquals(app, GoogleTvLinks.forTv("prime", "https://watch.amazon.com/detail?gti=$gti"))
        // Without a Prime id there is no link the app takes: never hand the TV a browser link.
        assertNull(GoogleTvLinks.tvLink("prime", "https://watch.amazon.com/watch?asin=B0B8TZ4Q4L"))
        assertNull(GoogleTvLinks.tvLink("prime", "https://www.amazon.com/gp/video/detail/B0B8TZ4Q4L/ref=atv_dp"))
    }

    @Test fun primeAsinsAreFound() {
        assertEquals("B0B8TZ4Q4L", PrimeLinks.asin("https://watch.amazon.com/watch?asin=B0B8TZ4Q4L&ref=x"))
        assertEquals("B0B8TZ4Q4L", PrimeLinks.asin("https://www.amazon.com/gp/video/detail/B0B8TZ4Q4L/ref=atv_dp"))
        assertEquals("0QN9AMSTMTMHYUFHZ2Q4ZGKQ6Y", PrimeLinks.asin("https://www.primevideo.com/detail/0QN9AMSTMTMHYUFHZ2Q4ZGKQ6Y/"))
        assertEquals("0QN9AMSTMTMHYUFHZ2Q4ZGKQ6Y", PrimeLinks.asin("https://www.primevideo.com/region/na/detail/The-Boys/0QN9AMSTMTMHYUFHZ2Q4ZGKQ6Y"))
        assertNull(PrimeLinks.asin("https://app.primevideo.com"))
    }

    @Test fun primePageNamesItsOwnTitle() {
        val own = "amzn1.dv.gti.11111111-1111-1111-1111-111111111111"
        val other = "amzn1.dv.gti.22222222-2222-2222-2222-222222222222"
        assertEquals(own, PrimeLinks.gtiFromPage("""x $other $other {"pageTitleId":"$own"} $other"""))
        assertEquals(own, PrimeLinks.gtiFromPage("$own $own $own $own $other"))
        assertNull(PrimeLinks.gtiFromPage("$own $own $other $other"))
        assertNull(PrimeLinks.gtiFromPage("nothing here"))
    }

    @Test fun titleLinksOnlyOnTheAppsOwnHost() {
        assertEquals("https://www.netflix.com/title/1?source=30", GoogleTvLinks.tvLink("netflix", "https://www.netflix.com/title/1"))
        assertEquals("https://www.disneyplus.com/browse/entity-1", GoogleTvLinks.tvLink("disney", "https://www.disneyplus.com/browse/entity-1"))
        assertEquals("https://tv.apple.com/us/movie/x/umc.cmc.1", GoogleTvLinks.tvLink("apple", "https://tv.apple.com/us/movie/x/umc.cmc.1"))
        assertEquals("https://paramountplus.com/shows/x/", GoogleTvLinks.tvLink("paramount", "https://paramountplus.com/shows/x/"))
        assertNull(GoogleTvLinks.tvLink("hbo", "https://www.max.com/shows/x"))
        assertNull(GoogleTvLinks.tvLink("netflix", "https://example.com/title/1"))
        assertNull(GoogleTvLinks.tvLink("unknown", "https://example.com/x"))
    }
}
