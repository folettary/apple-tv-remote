package app.tvremote.core.adb

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher

/**
 * The app's ADB key. A Fire TV remembers it after you tick "Always allow from this computer",
 * so it must be kept: it's the pairing. One key works for every Fire TV.
 */
class AdbKey(val privatePkcs8: ByteArray, val publicX509: ByteArray) {
    private val privateKey: PrivateKey by lazy { KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(privatePkcs8)) }
    val publicKey: RSAPublicKey by lazy { KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publicX509)) as RSAPublicKey }

    /**
     * Signs the device's 20-byte token the way adbd checks it: as if the token were a SHA-1
     * digest (PKCS#1 v1.5, type 1 padding, SHA-1 DigestInfo).
     */
    fun sign(token: ByteArray): ByteArray {
        val k = (publicKey.modulus.bitLength() + 7) / 8
        val digestInfo = SHA1_PREFIX + token
        val em = ByteArray(k)
        em[0] = 0; em[1] = 1
        val psEnd = k - digestInfo.size - 1
        for (i in 2 until psEnd) em[i] = 0xFF.toByte()
        em[psEnd] = 0
        System.arraycopy(digestInfo, 0, em, psEnd + 1, digestInfo.size)
        val c = Cipher.getInstance("RSA/ECB/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, privateKey)
        return c.doFinal(em)
    }

    /** The public key in adbd's own format, base64, then " name", then a NUL (as AUTH type 3 sends it). */
    fun adbPublicKey(name: String): ByteArray =
        (Base64.getEncoder().encodeToString(androidFormat(publicKey)) + " " + name.replace(' ', '_')).toByteArray() + 0

    /** "private|public" in base64, for saving. */
    fun encode(): String = Base64.getEncoder().encodeToString(privatePkcs8) + "|" + Base64.getEncoder().encodeToString(publicX509)

    companion object {
        private val SHA1_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
        )

        fun generate(): AdbKey {
            val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            return AdbKey(kp.private.encoded, kp.public.encoded)
        }

        fun decode(s: String): AdbKey? = runCatching {
            val (a, b) = s.split('|', limit = 2)
            AdbKey(Base64.getDecoder().decode(a), Base64.getDecoder().decode(b)).also { it.publicKey }
        }.getOrNull()

        /**
         * adbd's RSAPublicKey struct (little-endian): word count, n0inv = -1/n mod 2^32,
         * modulus words, R^2 mod n (R = 2^2048) words, exponent.
         */
        fun androidFormat(key: RSAPublicKey): ByteArray {
            val words = 64
            val r32 = BigInteger.ONE.shiftLeft(32)
            var n = key.modulus
            val rr = BigInteger.ONE.shiftLeft(words * 32 * 2).mod(n)
            val n0inv = r32.subtract(n.mod(r32).modInverse(r32))
            val buf = ByteBuffer.allocate(4 + 4 + words * 4 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(words)
            buf.putInt(n0inv.toLong().toInt())
            for (i in 0 until words) { buf.putInt(n.mod(r32).toLong().toInt()); n = n.shiftRight(32) }
            var r = rr
            for (i in 0 until words) { buf.putInt(r.mod(r32).toLong().toInt()); r = r.shiftRight(32) }
            buf.putInt(key.publicExponent.toInt())
            return buf.array()
        }

        /** Reads the modulus and exponent back out of [androidFormat] (used by tests). */
        fun parseAndroidFormat(b: ByteArray): Pair<BigInteger, BigInteger> {
            val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            val words = buf.int
            buf.int
            var n = BigInteger.ZERO
            val parts = IntArray(words) { buf.int }
            for (i in words - 1 downTo 0) n = n.shiftLeft(32).or(BigInteger.valueOf(parts[i].toLong() and 0xFFFFFFFFL))
            repeat(words) { buf.int }
            return n to BigInteger.valueOf(buf.int.toLong())
        }
    }
}
