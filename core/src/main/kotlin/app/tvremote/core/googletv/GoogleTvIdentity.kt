package app.tvremote.core.googletv

import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERBitString
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.Time
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * The app's own certificate for Google TV. The TV remembers it after pairing with the code, so
 * the same certificate must be kept: it's the pairing. One certificate works for every Google TV.
 */
class GoogleTvIdentity(val certDer: ByteArray, val keyPkcs8: ByteArray) {
    val certificate: X509Certificate by lazy {
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
    }
    private val privateKey: PrivateKey by lazy { KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyPkcs8)) }

    /** TLS that presents this certificate and accepts the TV's own self-signed one. */
    fun socketFactory(): SSLSocketFactory = sslContext().socketFactory

    internal fun sslContext(): SSLContext {
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("client", privateKey, PASS, arrayOf(certificate))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, PASS) }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kmf.keyManagers, arrayOf<TrustManager>(TrustTheTv), null)
        return ctx
    }

    /** "cert|key" in base64, for saving. */
    fun encode(): String = Base64.getEncoder().encodeToString(certDer) + "|" + Base64.getEncoder().encodeToString(keyPkcs8)

    /** Accepts the TV's self-signed certificate: the pairing code is what proves who's who. */
    private object TrustTheTv : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    companion object {
        private val PASS = "tvremote".toCharArray()

        fun decode(s: String): GoogleTvIdentity? = runCatching {
            val (c, k) = s.split('|', limit = 2)
            GoogleTvIdentity(Base64.getDecoder().decode(c), Base64.getDecoder().decode(k))
        }.getOrNull()

        /** A new RSA-2048 self-signed certificate, valid for ten years (as the Google TV remote apps use). */
        fun generate(commonName: String = "atvremote"): GoogleTvIdentity {
            val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val name = X500Name("CN=$commonName")
            val now = System.currentTimeMillis()
            val sigAlg = AlgorithmIdentifier(PKCSObjectIdentifiers.sha256WithRSAEncryption, DERNull.INSTANCE)
            val tbs = V3TBSCertificateGenerator().apply {
                setSerialNumber(ASN1Integer(BigInteger.valueOf(1000)))
                setIssuer(name)
                setSubject(name)
                setStartDate(Time(Date(now - 24 * 3600_000L)))
                setEndDate(Time(Date(now + 10L * 365 * 24 * 3600_000L)))
                setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(kp.public.encoded))
                setSignature(sigAlg)
            }.generateTBSCertificate()
            val sig = Signature.getInstance("SHA256withRSA").run {
                initSign(kp.private); update(tbs.getEncoded(ASN1Encoding.DER)); sign()
            }
            val v = ASN1EncodableVector().apply { add(tbs); add(sigAlg); add(DERBitString(sig)) }
            return GoogleTvIdentity(DERSequence(v).getEncoded(ASN1Encoding.DER), kp.private.encoded)
        }

        /** Modulus and exponent as minimal big-endian bytes (no sign byte), as the pairing hash wants. */
        internal fun rsaParts(cert: java.security.cert.Certificate): Pair<ByteArray, ByteArray> {
            val k = cert.publicKey as RSAPublicKey
            return unsigned(k.modulus) to unsigned(k.publicExponent)
        }

        internal fun unsigned(v: BigInteger): ByteArray {
            val b = v.toByteArray()
            return if (b.size > 1 && b[0] == 0.toByte()) b.copyOfRange(1, b.size) else b
        }
    }
}
