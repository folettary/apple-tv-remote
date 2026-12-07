package app.tvremote.core.atv

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Apple's OPACK serialization format, as used by the Companion protocol.
 *
 * Ported from pyatv (support/opack.py). Supported types:
 * null, Boolean, Int/Long, Float/Double, String, ByteArray, UUID, List, Map.
 * Integers are always unpacked as [Long].
 */
object Opack {

    fun pack(value: Any?): ByteArray = pack(value, mutableListOf())

    fun unpack(data: ByteArray): Any? = Reader(data).read()

    private fun pack(value: Any?, objects: MutableList<ByteBuffer>): ByteArray {
        val packed: ByteArray = when (value) {
            null -> byteArrayOf(0x04)
            is Boolean -> byteArrayOf(if (value) 0x01 else 0x02)
            is UUID -> ByteBuffer.allocate(17).put(0x05).putLong(value.mostSignificantBits)
                .putLong(value.leastSignificantBits).array()
            is Int -> packInt(value.toLong())
            is Long -> packInt(value)
            is Short -> packInt(value.toLong())
            is Byte -> packInt(value.toLong())
            is Float -> packDouble(value.toDouble())
            is Double -> packDouble(value)
            is String -> packSized(value.toByteArray(Charsets.UTF_8), 0x40, 0x61)
            is ByteArray -> packSized(value, 0x70, 0x91, bytesLengthPrefixes = true)
            is List<*> -> packCollection(0xD0, value.size) { out ->
                value.forEach { out.write(pack(it, objects)) }
            }
            is Map<*, *> -> packCollection(0xE0, value.size) { out ->
                value.forEach { (k, v) ->
                    out.write(pack(k, objects))
                    out.write(pack(v, objects))
                }
            }
            else -> throw IllegalArgumentException("Cannot OPACK ${value::class}")
        }

        // Re-use earlier identical objects by reference, exactly like pyatv does.
        val key = ByteBuffer.wrap(packed)
        val index = objects.indexOf(key)
        if (index >= 0) {
            return when {
                index < 0x21 -> byteArrayOf((0xA0 + index).toByte())
                index <= 0xFF -> byteArrayOf(0xC1.toByte(), index.toByte())
                index <= 0xFFFF -> byteArrayOf(0xC2.toByte()) + le(index.toLong(), 2)
                else -> byteArrayOf(0xC3.toByte()) + le(index.toLong(), 4)
            }
        }
        if (packed.size > 1) objects.add(key)
        return packed
    }

    private fun packInt(v: Long): ByteArray = when {
        v in 0 until 0x28 -> byteArrayOf((v + 8).toByte())
        v in 0..0xFF -> byteArrayOf(0x30) + le(v, 1)
        v in 0..0xFFFF -> byteArrayOf(0x31) + le(v, 2)
        v in 0..0xFFFFFFFFL -> byteArrayOf(0x32) + le(v, 4)
        else -> byteArrayOf(0x33) + le(v, 8)
    }

    private fun packDouble(v: Double): ByteArray =
        ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).put(0x36).putDouble(v).array()

    private fun packSized(
        data: ByteArray,
        inlineBase: Int,
        prefixedBase: Int,
        bytesLengthPrefixes: Boolean = false,
    ): ByteArray {
        val n = data.size
        if (n <= 0x20) return byteArrayOf((inlineBase + n).toByte()) + data
        // Strings use 1,2,3,4 length bytes (0x61..0x64); bytes use 1,2,4,8 (0x91..0x94).
        val (tag, width) = if (bytesLengthPrefixes) {
            when {
                n <= 0xFF -> prefixedBase to 1
                n <= 0xFFFF -> prefixedBase + 1 to 2
                else -> prefixedBase + 2 to 4
            }
        } else {
            when {
                n <= 0xFF -> prefixedBase to 1
                n <= 0xFFFF -> prefixedBase + 1 to 2
                n <= 0xFFFFFF -> prefixedBase + 2 to 3
                else -> prefixedBase + 3 to 4
            }
        }
        return byteArrayOf(tag.toByte()) + le(n.toLong(), width) + data
    }

    private inline fun packCollection(base: Int, size: Int, body: (ByteArrayOutputStream) -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(base + minOf(size, 0xF))
        body(out)
        if (size >= 0xF) out.write(0x03)
        return out.toByteArray()
    }

    private fun le(v: Long, width: Int): ByteArray = ByteArray(width) { i -> (v ushr (8 * i)).toByte() }

    private class Reader(private val data: ByteArray) {
        private var pos = 0
        private val objects = mutableListOf<Any?>()

        fun read(): Any? {
            val tag = u8()
            var addToObjects = true
            val value: Any? = when {
                tag == 0x01 -> { addToObjects = false; true }
                tag == 0x02 -> { addToObjects = false; false }
                tag == 0x04 -> { addToObjects = false; null }
                tag == 0x05 -> {
                    val b = ByteBuffer.wrap(take(16))
                    UUID(b.long, b.long)
                }
                tag == 0x06 -> readLe(8) // absolute time, kept as raw integer
                tag in 0x08..0x2F -> { addToObjects = false; (tag - 8).toLong() }
                tag == 0x35 -> ByteBuffer.wrap(take(4)).order(ByteOrder.LITTLE_ENDIAN).float.toDouble()
                tag == 0x36 -> ByteBuffer.wrap(take(8)).order(ByteOrder.LITTLE_ENDIAN).double
                (tag and 0xF0) == 0x30 -> readLe(1 shl (tag and 0xF))
                tag in 0x40..0x60 -> String(take(tag - 0x40), Charsets.UTF_8)
                tag in 0x61..0x64 -> String(take(readLe(tag and 0xF).toInt()), Charsets.UTF_8)
                tag in 0x70..0x90 -> take(tag - 0x70)
                tag in 0x91..0x94 -> take(readLe(1 shl ((tag and 0xF) - 1)).toInt())
                (tag and 0xF0) == 0xD0 -> {
                    addToObjects = false
                    val count = tag and 0xF
                    val list = mutableListOf<Any?>()
                    if (count == 0xF) {
                        while (peek() != 0x03) list.add(read())
                        pos++
                    } else repeat(count) { list.add(read()) }
                    list
                }
                (tag and 0xE0) == 0xE0 -> {
                    addToObjects = false
                    val count = tag and 0xF
                    val map = LinkedHashMap<Any?, Any?>()
                    if (count == 0xF) {
                        while (peek() != 0x03) { val k = read(); map[k] = read() }
                        pos++
                    } else repeat(count) { val k = read(); map[k] = read() }
                    map
                }
                tag in 0xA0..0xC0 -> objects[tag - 0xA0]
                tag in 0xC1..0xC4 -> objects[readLe(tag - 0xC0).toInt()]
                else -> throw IllegalArgumentException("Unknown OPACK tag 0x${tag.toString(16)}")
            }
            if (addToObjects && objects.none { same(it, value) }) objects.add(value)
            return value
        }

        private fun same(a: Any?, b: Any?): Boolean =
            if (a is ByteArray && b is ByteArray) a.contentEquals(b) else a == b

        private fun u8(): Int = data[pos++].toInt() and 0xFF
        private fun peek(): Int = data[pos].toInt() and 0xFF
        private fun take(n: Int): ByteArray {
            require(pos + n <= data.size) { "Truncated OPACK data" }
            return data.copyOfRange(pos, pos + n).also { pos += n }
        }
        private fun readLe(n: Int): Long {
            val b = take(n)
            var v = 0L
            for (i in b.indices.reversed()) v = (v shl 8) or (b[i].toLong() and 0xFF)
            return v
        }
    }
}
