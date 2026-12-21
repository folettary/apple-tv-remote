package app.tvremote.core.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScanRangeTest {
    @Test
    fun aMeshRoutersWholeNetworkIsScanned() {
        // Ryan's phone, Dec 21: a Fire TV on 192.168.69-71.x was never found from 192.168.68.60.
        val h = ScanRange.hosts("192.168.68.60", 22)
        assertEquals(1021, h.size)
        assertTrue(listOf("192.168.68.1", "192.168.69.12", "192.168.70.0", "192.168.71.254").all { it in h })
        assertFalse("192.168.68.60" in h || "192.168.71.255" in h || "192.168.72.1" in h)
        assertTrue(h.take(254).all { it.startsWith("192.168.68.") })
    }

    @Test
    fun anOrdinaryNetworkIsScannedAsBefore() {
        val before = (1..254).map { "192.168.1.$it" } - "192.168.1.40"
        assertEquals(before, ScanRange.hosts("192.168.1.40", 24))
        assertEquals(before, ScanRange.hosts("192.168.1.40", 26))
    }

    @Test
    fun aHugeNetworkStaysNearThePhone() {
        val h = ScanRange.hosts("10.0.5.9", 8)
        assertEquals(1021, h.size)
        assertTrue("10.0.4.1" in h && "10.0.7.254" in h)
    }
}
