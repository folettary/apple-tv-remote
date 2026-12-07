package app.tvremote.core.atv

/**
 * Long-term pairing credentials for an Apple TV.
 *
 * Serialized as four hex fields "ltpk:ltsk:atvId:clientId", the same format pyatv uses,
 * so credentials can be moved between this app and pyatv if ever needed.
 */
class HapCredentials(
    val ltpk: ByteArray,     // Apple TV's long-term Ed25519 public key
    val ltsk: ByteArray,     // our long-term Ed25519 private key (seed)
    val atvId: ByteArray,    // Apple TV's pairing identifier
    val clientId: ByteArray, // our pairing identifier
) {
    fun serialize(): String = listOf(ltpk, ltsk, atvId, clientId).joinToString(":") { it.toHex() }

    companion object {
        fun parse(s: String): HapCredentials {
            val p = s.trim().split(":")
            require(p.size == 4) { "Invalid Apple TV credentials" }
            return HapCredentials(p[0].hexToBytes(), p[1].hexToBytes(), p[2].hexToBytes(), p[3].hexToBytes())
        }
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

internal fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0) { "Odd hex length" }
    return ByteArray(length / 2) { i -> substring(2 * i, 2 * i + 2).toInt(16).toByte() }
}
