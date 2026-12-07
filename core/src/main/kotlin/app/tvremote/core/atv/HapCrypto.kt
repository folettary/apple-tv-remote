package app.tvremote.core.atv

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.SecureRandom

/** Crypto primitives used by HAP pairing and the encrypted Companion channel. */
object HapCrypto {
    val random = SecureRandom()

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    fun hkdfSha512(salt: String, info: String, secret: ByteArray, length: Int = 32): ByteArray {
        val gen = HKDFBytesGenerator(SHA512Digest())
        gen.init(HKDFParameters(secret, salt.toByteArray(), info.toByteArray()))
        return ByteArray(length).also { gen.generateBytes(it, 0, length) }
    }

    /** Pads a short nonce (e.g. "PS-Msg05") on the left with zeros to 12 bytes. */
    fun padNonce(nonce: ByteArray): ByteArray =
        if (nonce.size >= 12) nonce else ByteArray(12 - nonce.size) + nonce

    fun chachaEncrypt(key: ByteArray, nonce: ByteArray, plain: ByteArray, aad: ByteArray? = null): ByteArray {
        val c = ChaCha20Poly1305()
        c.init(true, AEADParameters(KeyParameter(key), 128, padNonce(nonce), aad))
        val out = ByteArray(c.getOutputSize(plain.size))
        val n = c.processBytes(plain, 0, plain.size, out, 0)
        c.doFinal(out, n)
        return out
    }

    fun chachaDecrypt(key: ByteArray, nonce: ByteArray, sealed: ByteArray, aad: ByteArray? = null): ByteArray {
        val c = ChaCha20Poly1305()
        c.init(false, AEADParameters(KeyParameter(key), 128, padNonce(nonce), aad))
        val out = ByteArray(c.getOutputSize(sealed.size))
        val n = c.processBytes(sealed, 0, sealed.size, out, 0)
        c.doFinal(out, n) // throws InvalidCipherTextException if the tag is wrong
        return out
    }

    fun ed25519Public(seed: ByteArray): ByteArray =
        Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded

    fun ed25519Sign(seed: ByteArray, message: ByteArray): ByteArray {
        val s = Ed25519Signer()
        s.init(true, Ed25519PrivateKeyParameters(seed, 0))
        s.update(message, 0, message.size)
        return s.generateSignature()
    }

    fun ed25519Verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        val s = Ed25519Signer()
        s.init(false, Ed25519PublicKeyParameters(publicKey, 0))
        s.update(message, 0, message.size)
        return s.verifySignature(signature)
    }

    class X25519KeyPair {
        private val private = X25519PrivateKeyParameters(random)
        val publicKey: ByteArray = private.generatePublicKey().encoded

        fun agree(peerPublic: ByteArray): ByteArray {
            val a = X25519Agreement()
            a.init(private)
            return ByteArray(a.agreementSize).also {
                a.calculateAgreement(X25519PublicKeyParameters(peerPublic, 0), it, 0)
            }
        }
    }
}
