package app.tvremote.core.atv

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class Tlv8Test {
    @Test
    fun splitsAndJoinsLongValues() {
        val long = ByteArray(600) { it.toByte() }
        val encoded = Tlv8.write(Tlv8.SEQ_NO to byteArrayOf(1), Tlv8.PUBLIC_KEY to long)
        assertEquals(3 + 2 * 3 + 600, encoded.size) // seq (3 bytes) + 3 chunks of headers + data
        val decoded = Tlv8.read(encoded)
        assertContentEquals(byteArrayOf(1), decoded[Tlv8.SEQ_NO])
        assertContentEquals(long, decoded[Tlv8.PUBLIC_KEY])
    }
}
