package app.tvremote.core.atv

import kotlin.test.Test
import kotlin.test.assertEquals

class PbTest {
    @Test
    fun roundTrips() {
        val inner = PbWriter().str(1, "The Bear").double(35, 1394.5).int(10, 2)
        val bytes = PbWriter().int(1, 4).msg(9, inner).str(85, "ID").toBytes()
        val m = PbMessage.read(bytes)
        assertEquals(4, m.int(1))
        val i = m.msg(9)!!
        assertEquals("The Bear", i.str(1))
        assertEquals(1394.5, i.double(35))
        assertEquals(2, i.int(10))
        assertEquals("ID", m.str(85))
        assertEquals(listOf(0x96.toByte(), 0x01), PbWriter.varintBytes(150).toList())
    }
}
