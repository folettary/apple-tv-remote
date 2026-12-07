package app.tvremote.core.samsung

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SamsungTest {
    @Test
    fun magicPacketLayout() {
        val p = WakeOnLan.magicPacket("AA:BB:CC:DD:EE:FF")
        assertEquals(102, p.size)
        assertEquals(0xFF.toByte(), p[0])
        assertEquals(0xAA.toByte(), p[6])
        assertEquals(0xFF.toByte(), p[101])
    }

    @Test
    fun parsesDeviceInfo() {
        val info = SamsungTvInfoApi.parse(
            """{"device":{"name":"Samsung S95F","modelName":"QN65S95FAFXZA","wifiMac":"aa:bb:cc:dd:ee:ff","PowerState":"standby","TokenAuthSupport":"true"},"name":"Living Room TV"}""",
        )
        assertEquals("aa:bb:cc:dd:ee:ff", info.wifiMac)
        assertEquals("QN65S95FAFXZA", info.model)
        assertFalse(info.isOn)
    }
}
