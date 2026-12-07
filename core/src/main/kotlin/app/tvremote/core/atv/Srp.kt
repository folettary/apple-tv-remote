package app.tvremote.core.atv

import java.math.BigInteger
import java.security.MessageDigest

/**
 * SRP-6a client with the 3072-bit group and SHA-512, as used by HAP "Pair-Setup".
 *
 * Mirrors the math of the `srptools` package that pyatv uses, including its
 * choice of padded vs. minimal big-endian encodings, so proofs match exactly.
 */
class SrpClient(
    private val username: String,
    private val password: String,
    privateKey: ByteArray,
) {
    private val a = BigInteger(1, privateKey)
    val publicKey: BigInteger = G.modPow(a, N)

    /** Session key K, available after [process]. */
    lateinit var sessionKey: ByteArray
        private set

    /** Client proof M1, available after [process]. */
    lateinit var proof: ByteArray
        private set

    private lateinit var expectedServerProof: ByteArray

    fun process(serverPublicBytes: ByteArray, salt: ByteArray) {
        val b = BigInteger(1, serverPublicBytes)
        require(b.mod(N) != BigInteger.ZERO) { "Invalid server public key" }

        val x = hashInt(salt, hash(username, ":", password))
        val u = hashInt(pad(publicKey), pad(b))
        val v = G.modPow(x, N)
        val base = b.subtract(K_MULT.multiply(v)).mod(N)
        val s = base.modPow(a.add(u.multiply(x)), N)
        sessionKey = hash(minimal(s))

        val hnXorHg = hashInt(minimal(N)).xor(hashInt(minimal(G)))
        proof = hash(
            minimal(hnXorHg),
            minimal(hashInt(username.toByteArray())),
            salt,
            minimal(publicKey),
            minimal(b),
            sessionKey,
        )
        expectedServerProof = hash(minimal(publicKey), proof, sessionKey)
    }

    fun publicKeyBytes(): ByteArray = minimal(publicKey)

    fun verifyServerProof(serverProof: ByteArray): Boolean =
        MessageDigest.isEqual(serverProof, expectedServerProof)

    companion object {
        private val N = BigInteger(
            "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA6" +
                "3B139B22514A08798E3404DDEF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245" +
                "E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7EDEE386BFB5A899FA5AE9F2411" +
                "7C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F" +
                "83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08" +
                "CA18217C32905E462E36CE3BE39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9" +
                "DE2BCBF6955817183995497CEA956AE515D2261898FA051015728E5A8AAAC42DAD33170D" +
                "04507A33A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7DB3970F85A6E1E4C7" +
                "ABF5AE8CDB0933D71E8C94E04A25619DCEE3D2261AD2EE6BF12FFA06D98A0864D8760273" +
                "3EC86A64521F2B18177B200CBBE117577A615D6C770988C0BAD946E208E24FA074E5AB31" +
                "43DB5BFCE0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF",
            16,
        )
        private val G = BigInteger.valueOf(5)
        private val N_LEN = minimal(N).size
        private val K_MULT = hashInt(minimal(N), pad(G))

        private fun pad(v: BigInteger): ByteArray {
            val m = minimal(v)
            return if (m.size >= N_LEN) m else ByteArray(N_LEN - m.size) + m
        }

        /** Big-endian bytes without a sign byte; zero is a single 0x00 (like Python's int_to_bytes). */
        internal fun minimal(v: BigInteger): ByteArray {
            val raw = v.toByteArray()
            return if (raw.size > 1 && raw[0] == 0.toByte()) raw.copyOfRange(1, raw.size) else raw
        }

        private fun hash(vararg parts: Any): ByteArray {
            val md = MessageDigest.getInstance("SHA-512")
            for (p in parts) when (p) {
                is ByteArray -> md.update(p)
                is String -> md.update(p.toByteArray())
                else -> error("unsupported")
            }
            return md.digest()
        }

        private fun hashInt(vararg parts: Any): BigInteger = BigInteger(1, hash(*parts))
    }
}
