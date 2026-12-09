package app.tvremote.core.atv

import java.io.ByteArrayOutputStream

/**
 * Just enough protobuf for the Media Remote messages: writing fields by number, and reading a
 * message into field number -> values (varints as Long, length-delimited as ByteArray,
 * 64-bit as Long bits, 32-bit as Int bits).
 */
internal class PbWriter {
    private val out = ByteArrayOutputStream()

    private fun varint(v: Long) {
        var x = v
        while (true) {
            if (x and 0x7FL.inv() == 0L) { out.write(x.toInt()); return }
            out.write(((x and 0x7F) or 0x80).toInt())
            x = x ushr 7
        }
    }

    private fun tag(field: Int, wire: Int) = varint(((field shl 3) or wire).toLong())

    fun int(field: Int, v: Long) = apply { tag(field, 0); varint(v) }
    fun bool(field: Int, v: Boolean) = int(field, if (v) 1 else 0)
    fun bytes(field: Int, v: ByteArray) = apply { tag(field, 2); varint(v.size.toLong()); out.write(v) }
    fun str(field: Int, v: String) = bytes(field, v.toByteArray())
    fun msg(field: Int, v: PbWriter) = bytes(field, v.toBytes())
    fun double(field: Int, v: Double) = apply {
        tag(field, 1)
        val bits = java.lang.Double.doubleToLongBits(v)
        for (i in 0 until 8) out.write(((bits ushr (8 * i)) and 0xFF).toInt())
    }

    fun toBytes(): ByteArray = out.toByteArray()

    companion object {
        fun varintBytes(v: Long): ByteArray {
            val w = ByteArrayOutputStream()
            var x = v
            while (true) {
                if (x and 0x7FL.inv() == 0L) { w.write(x.toInt()); break }
                w.write(((x and 0x7F) or 0x80).toInt())
                x = x ushr 7
            }
            return w.toByteArray()
        }
    }
}

internal class PbMessage(val fields: Map<Int, List<Any>>) {
    fun has(f: Int) = fields.containsKey(f)
    fun long(f: Int): Long? = fields[f]?.lastOrNull() as? Long
    fun int(f: Int): Int? = long(f)?.toInt()
    fun bool(f: Int): Boolean? = long(f)?.let { it != 0L }
    fun bytes(f: Int): ByteArray? = fields[f]?.lastOrNull() as? ByteArray
    fun str(f: Int): String? = bytes(f)?.let { String(it) }
    fun msg(f: Int): PbMessage? = bytes(f)?.let { runCatching { read(it) }.getOrNull() }
    fun msgs(f: Int): List<PbMessage> = fields[f].orEmpty().mapNotNull { (it as? ByteArray)?.let { b -> runCatching { read(b) }.getOrNull() } }
    fun double(f: Int): Double? = (fields[f]?.lastOrNull() as? Long)?.let { java.lang.Double.longBitsToDouble(it) }
    fun float(f: Int): Float? = (fields[f]?.lastOrNull() as? Int)?.let { java.lang.Float.intBitsToFloat(it) }

    companion object {
        fun read(data: ByteArray): PbMessage {
            val out = HashMap<Int, MutableList<Any>>()
            var p = 0
            fun varint(): Long {
                var shift = 0
                var result = 0L
                while (true) {
                    val b = data[p++].toInt() and 0xFF
                    result = result or ((b and 0x7F).toLong() shl shift)
                    if (b and 0x80 == 0) return result
                    shift += 7
                    require(shift < 70) { "bad varint" }
                }
            }
            while (p < data.size) {
                val key = varint()
                val field = (key ushr 3).toInt()
                val value: Any = when ((key and 7).toInt()) {
                    0 -> varint()
                    1 -> { var v = 0L; for (i in 0 until 8) v = v or ((data[p + i].toLong() and 0xFF) shl (8 * i)); p += 8; v }
                    2 -> { val n = varint().toInt(); require(n >= 0 && p + n <= data.size) { "bad length" }; data.copyOfRange(p, p + n).also { p += n } }
                    5 -> { var v = 0; for (i in 0 until 4) v = v or ((data[p + i].toInt() and 0xFF) shl (8 * i)); p += 4; v }
                    else -> throw IllegalArgumentException("unsupported wire type")
                }
                out.getOrPut(field) { ArrayList() }.add(value)
            }
            return PbMessage(out)
        }
    }
}
