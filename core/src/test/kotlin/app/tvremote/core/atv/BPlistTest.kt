package app.tvremote.core.atv

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class BPlistTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // Made with Python's plistlib (binary format), shaped like a _tiStart keyboard archive.
    private val pythonArchive = hex(
        "62706c6973743030d40102030405060d125924617263686976657258246f626a656374735424746f70582476657273696f6e5f10105254494b657965644172636869766572a40708090c55246e756c6c4f1010000102030405060708090a0b0c0d0e0fd10a0b55646f63537480036b00480065006c006c006f0020007700f60072006c0064d20e0f10115d646f63756d656e7453746174655b73657373696f6e555549448002800112000186a008111b242932454a5063666c6e858a98a4a6a800000000000001010000000000000013000000000000000000000000000000ad",
    )

    @Test fun readsPythonPlist() {
        val root = BPlist.read(pythonArchive) as Map<*, *>
        assertEquals(100000L, root["\$version"])
        assertEquals("RTIKeyedArchiver", root["\$archiver"])
        val objects = root["\$objects"] as List<*>
        assertEquals("Hello wörld", objects[3])
        assertContentEquals(ByteArray(16) { it.toByte() }, Rti.sessionUuid(pythonArchive))
    }

    @Test fun inputPayloadRoundTrips() {
        val uuid = ByteArray(16) { (it * 7).toByte() }
        val root = BPlist.read(Rti.inputPayload(uuid, "Stranger Things – Ü")) as Map<*, *>
        val objects = root["\$objects"] as List<*>
        assertEquals(mapOf("textOperations" to PlistUid(1)), root["\$top"])
        assertEquals("Stranger Things – Ü", objects[3])
        assertContentEquals(uuid, (objects[5] as Map<*, *>)["NS.uuidbytes"] as ByteArray)
        assertEquals(mapOf("\$classname" to "NSUUID", "\$classes" to listOf("NSUUID", "NSObject")), objects[6])
    }

    @Test fun clearPayloadRoundTrips() {
        val root = BPlist.read(Rti.clearPayload(ByteArray(16))) as Map<*, *>
        val objects = root["\$objects"] as List<*>
        assertEquals("", objects[4])
        assertEquals(8, objects.size)
    }
}
