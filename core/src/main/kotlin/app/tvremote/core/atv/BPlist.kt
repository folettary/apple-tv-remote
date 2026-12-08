package app.tvremote.core.atv

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** A keyed-archive object reference (CF$UID). */
data class PlistUid(val value: Int)

/**
 * Minimal binary property list ("bplist00") reader and writer, enough for the Apple TV's
 * keyboard (RTI) messages. Values: String, Int/Long, Boolean, Double, ByteArray, PlistUid,
 * List and Map with String keys. Dictionaries keep their insertion order.
 */
object BPlist {
    // ------------------------------------------------------------------ writing

    fun write(root: Any): ByteArray {
        val objects = ArrayList<Any>()
        fun flatten(v: Any): Int {
            val index = objects.size
            objects.add(v)
            when (v) {
                is Map<*, *> -> { v.keys.forEach { flatten(it!!) }; v.values.forEach { flatten(it!!) } }
                is List<*> -> v.forEach { flatten(it!!) }
            }
            return index
        }
        flatten(root)
        val refSize = if (objects.size < 256) 1 else 2

        // Children are flattened in order right after their parent, so recompute each object's refs.
        val refs = HashMap<Int, List<Int>>()
        run {
            var next = 0
            fun walk(v: Any): Int {
                val me = next++
                when (v) {
                    is Map<*, *> -> refs[me] = v.keys.map { walk(it!!) } + v.values.map { walk(it!!) }
                    is List<*> -> refs[me] = v.map { walk(it!!) }
                }
                return me
            }
            walk(root)
        }

        val out = ByteArrayOutputStream()
        out.write("bplist00".toByteArray())
        val offsets = IntArray(objects.size)
        objects.forEachIndexed { i, v ->
            offsets[i] = out.size()
            when (v) {
                is Boolean -> out.write(if (v) 0x09 else 0x08)
                is Int -> writeInt(out, v.toLong())
                is Long -> writeInt(out, v)
                is Double -> { out.write(0x23); out.write(ByteBuffer.allocate(8).putDouble(v).array()) }
                is PlistUid -> {
                    if (v.value < 256) { out.write(0x80); out.write(v.value) }
                    else { out.write(0x81); out.write(v.value shr 8); out.write(v.value and 0xFF) }
                }
                is ByteArray -> { writeMarker(out, 0x40, v.size); out.write(v) }
                is String -> if (v.all { it.code < 128 }) {
                    writeMarker(out, 0x50, v.length); out.write(v.toByteArray(Charsets.US_ASCII))
                } else {
                    writeMarker(out, 0x60, v.length); out.write(v.toByteArray(Charsets.UTF_16BE))
                }
                is List<*> -> { writeMarker(out, 0xA0, v.size); refs[i]!!.forEach { writeRef(out, it, refSize) } }
                is Map<*, *> -> { writeMarker(out, 0xD0, v.size); refs[i]!!.forEach { writeRef(out, it, refSize) } }
                else -> throw IllegalArgumentException("Can't put ${v::class.simpleName} in a plist")
            }
        }
        val tableAt = out.size()
        val offSize = when { tableAt < 256 -> 1; tableAt < 65536 -> 2; else -> 4 }
        offsets.forEach { writeSized(out, it.toLong(), offSize) }
        out.write(ByteArray(6))
        out.write(offSize)
        out.write(refSize)
        writeSized(out, objects.size.toLong(), 8)
        writeSized(out, 0, 8)
        writeSized(out, tableAt.toLong(), 8)
        return out.toByteArray()
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Long) = when {
        v in 0..0xFF -> { out.write(0x10); writeSized(out, v, 1) }
        v in 0..0xFFFF -> { out.write(0x11); writeSized(out, v, 2) }
        v in 0..0xFFFFFFFFL -> { out.write(0x12); writeSized(out, v, 4) }
        else -> { out.write(0x13); writeSized(out, v, 8) }
    }

    private fun writeMarker(out: ByteArrayOutputStream, type: Int, count: Int) {
        if (count < 15) out.write(type or count) else { out.write(type or 0x0F); writeInt(out, count.toLong()) }
    }

    private fun writeRef(out: ByteArrayOutputStream, ref: Int, size: Int) = writeSized(out, ref.toLong(), size)

    private fun writeSized(out: ByteArrayOutputStream, v: Long, size: Int) {
        for (i in size - 1 downTo 0) out.write(((v ushr (8 * i)) and 0xFF).toInt())
    }

    // ------------------------------------------------------------------ reading

    fun read(data: ByteArray): Any? {
        require(data.size > 40 && String(data, 0, 8, Charsets.US_ASCII) == "bplist00") { "Not a binary plist" }
        val t = data.size - 32
        val offSize = data[t + 6].toInt() and 0xFF
        val refSize = data[t + 7].toInt() and 0xFF
        val count = readSized(data, t + 8, 8).toInt()
        val top = readSized(data, t + 16, 8).toInt()
        val tableAt = readSized(data, t + 24, 8).toInt()
        val offsets = IntArray(count) { readSized(data, tableAt + it * offSize, offSize).toInt() }

        fun obj(index: Int, depth: Int = 0): Any? {
            require(depth < 64) { "plist too deep" }
            var p = offsets[index]
            val marker = data[p].toInt() and 0xFF
            val type = marker shr 4
            val low = marker and 0x0F
            p++
            fun length(): Int = if (low != 0x0F) low else {
                val sz = 1 shl (data[p].toInt() and 0x0F)
                val n = readSized(data, p + 1, sz).toInt()
                p += 1 + sz
                n
            }
            return when (type) {
                0x0 -> when (low) { 0x8 -> false; 0x9 -> true; else -> null }
                0x1 -> readSized(data, p, 1 shl low)
                0x2 -> if (low == 3) ByteBuffer.wrap(data, p, 8).double else ByteBuffer.wrap(data, p, 4).float.toDouble()
                0x3 -> ByteBuffer.wrap(data, p, 8).double
                0x4 -> { val n = length(); data.copyOfRange(p, p + n) }
                0x5 -> { val n = length(); String(data, p, n, Charsets.US_ASCII) }
                0x6 -> { val n = length(); String(data, p, n * 2, Charsets.UTF_16BE) }
                0x8 -> PlistUid(readSized(data, p, low + 1).toInt())
                0xA -> { val n = length(); List(n) { obj(readSized(data, p + it * refSize, refSize).toInt(), depth + 1) } }
                0xD -> {
                    val n = length()
                    val map = LinkedHashMap<String, Any?>()
                    for (i in 0 until n) {
                        val k = obj(readSized(data, p + i * refSize, refSize).toInt(), depth + 1) as String
                        map[k] = obj(readSized(data, p + (n + i) * refSize, refSize).toInt(), depth + 1)
                    }
                    map
                }
                else -> null
            }
        }
        return obj(top)
    }

    private fun readSized(data: ByteArray, at: Int, size: Int): Long {
        var v = 0L
        for (i in 0 until size) v = (v shl 8) or (data[at + i].toLong() and 0xFF)
        return v
    }
}

/** The Apple TV's on-screen keyboard messages (RTI), as pyatv sends them. */
object Rti {
    /** The keyboard session id from a _tiStart reply's _tiD, or null if no text field is focused. */
    fun sessionUuid(tiD: ByteArray): ByteArray? = runCatching {
        val root = BPlist.read(tiD) as Map<*, *>
        val objects = root["\$objects"] as List<*>
        val top = root["\$top"] as Map<*, *>
        val uid = top["sessionUUID"] as? PlistUid ?: return null
        objects[uid.value] as? ByteArray
    }.getOrNull()

    private fun cls(name: String) = mapOf("\$classname" to name, "\$classes" to listOf(name, "NSObject"))

    private fun archive(objects: List<Any>) = BPlist.write(
        linkedMapOf(
            "\$version" to 100000,
            "\$archiver" to "RTIKeyedArchiver",
            "\$top" to mapOf("textOperations" to PlistUid(1)),
            "\$objects" to objects,
        ),
    )

    fun clearPayload(session: ByteArray): ByteArray = archive(
        listOf(
            "\$null",
            linkedMapOf("\$class" to PlistUid(7), "targetSessionUUID" to PlistUid(5), "keyboardOutput" to PlistUid(2), "textToAssert" to PlistUid(4)),
            mapOf("\$class" to PlistUid(3)),
            cls("TIKeyboardOutput"),
            "",
            linkedMapOf("NS.uuidbytes" to session, "\$class" to PlistUid(6)),
            cls("NSUUID"),
            cls("RTITextOperations"),
        ),
    )

    fun inputPayload(session: ByteArray, text: String): ByteArray = archive(
        listOf(
            "\$null",
            linkedMapOf("keyboardOutput" to PlistUid(2), "\$class" to PlistUid(7), "targetSessionUUID" to PlistUid(5)),
            linkedMapOf("insertionText" to PlistUid(3), "\$class" to PlistUid(4)),
            text,
            cls("TIKeyboardOutput"),
            linkedMapOf("NS.uuidbytes" to session, "\$class" to PlistUid(6)),
            cls("NSUUID"),
            cls("RTITextOperations"),
        ),
    )
}
