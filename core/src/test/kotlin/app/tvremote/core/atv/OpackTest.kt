package app.tvremote.core.atv

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** Expected bytes were produced by pyatv's opack.pack for the same values. */
class OpackTest {
    @Test
    fun matchesPyatvForHidCommand() {
        val v = linkedMapOf("_i" to "_hidC", "_t" to 2, "_c" to linkedMapOf("_hBtS" to 1, "_hidC" to 6), "_x" to 12345)
        assertEquals(
            "e4425f69455f68696443425f740a425f63e2455f6842745309a10e425f78313930",
            Opack.pack(v).toHex(),
        )
    }

    @Test
    fun matchesPyatvForMixedValues() {
        val v = linkedMapOf(
            "a" to listOf(1, "two", byteArrayOf(1, 2), null, true, false, 1.5, 300, 70000, 1L shl 40),
            "a2" to "two",
            "s" to "x".repeat(40),
            "b" to ByteArray(300),
        )
        val expectedPrefix = "e44161da094374776f72010204010236000000000000f83f312c013270110100330000000000010000426132a141736128" +
            "78".repeat(40) + "4162922c01"
        val packed = Opack.pack(v).toHex()
        assertEquals(expectedPrefix + "00".repeat(300), packed)
    }

    @Test
    fun matchesPyatvForUuidAndLongList() {
        assertEquals(
            "d10512345678123456781234567812345678",
            Opack.pack(listOf(UUID.fromString("12345678-1234-5678-1234-567812345678"))).toHex(),
        )
        assertEquals("df08090a0b0c0d0e0f101112131415161718191a1b03", Opack.pack((0 until 20).toList()).toHex())
    }

    @Test
    fun roundTrips() {
        val v = linkedMapOf(
            "_i" to "_hidC",
            "_c" to linkedMapOf("_hidC" to 6L, "list" to (0L until 20L).toList(), "_hidC2" to "_hidC"),
            "bytes" to byteArrayOf(9, 8, 7),
            "big" to (1L shl 40),
            "d" to 2.25,
            "n" to null,
            "t" to true,
        )
        val back = Opack.unpack(Opack.pack(v)) as Map<*, *>
        assertEquals("_hidC", back["_i"])
        val c = back["_c"] as Map<*, *>
        assertEquals(6L, c["_hidC"])
        assertEquals("_hidC", c["_hidC2"]) // came back through an object reference
        assertEquals((0L until 20L).toList(), c["list"])
        assertContentEquals(byteArrayOf(9, 8, 7), back["bytes"] as ByteArray)
        assertEquals(1L shl 40, back["big"])
        assertEquals(2.25, back["d"])
        assertEquals(null, back["n"])
        assertEquals(true, back["t"])
    }
}
