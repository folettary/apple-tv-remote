package app.tvremote.core.atv

import java.io.ByteArrayOutputStream

/** TLV8 encoding used by HomeKit-style pairing (ported from pyatv auth/hap_tlv8.py). */
object Tlv8 {
    const val METHOD = 0x00
    const val IDENTIFIER = 0x01
    const val SALT = 0x02
    const val PUBLIC_KEY = 0x03
    const val PROOF = 0x04
    const val ENCRYPTED_DATA = 0x05
    const val SEQ_NO = 0x06
    const val ERROR = 0x07
    const val BACK_OFF = 0x08
    const val SIGNATURE = 0x0A
    const val NAME = 0x11

    fun read(data: ByteArray): Map<Int, ByteArray> {
        val result = LinkedHashMap<Int, ByteArray>()
        var pos = 0
        while (pos + 1 < data.size) {
            val tag = data[pos].toInt() and 0xFF
            val len = data[pos + 1].toInt() and 0xFF
            val value = data.copyOfRange(pos + 2, minOf(pos + 2 + len, data.size))
            result[tag] = result[tag]?.plus(value) ?: value // values > 255 bytes are split
            pos += 2 + len
        }
        return result
    }

    fun write(vararg entries: Pair<Int, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((tag, value) in entries) {
            var offset = 0
            while (offset < value.size) {
                val size = minOf(255, value.size - offset)
                out.write(tag)
                out.write(size)
                out.write(value, offset, size)
                offset += size
            }
        }
        return out.toByteArray()
    }

    fun describeError(tlv: Map<Int, ByteArray>): String {
        val code = tlv[ERROR]?.firstOrNull()?.toInt() ?: return "unknown"
        return when (code) {
            0x02 -> "Authentication failed (wrong PIN?)"
            0x03 -> "Device asked to back off; wait and try again"
            0x04 -> "Device has too many paired controllers"
            0x05 -> "Too many failed attempts"
            0x06 -> "Pairing unavailable"
            0x07 -> "Device busy"
            else -> "Pairing error $code"
        }
    }
}
