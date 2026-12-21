package app.tvremote.devices

import app.tvremote.core.adb.AdbFault
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pad's words when the Fire TV can't be reached name the actual problem and its fix. */
class FireTvReasonTest {
    private fun why(f: AdbFault, refusedBy: List<String> = emptyList()) = FireTvLink.whyUnreachable(f, "10.0.0.9", refusedBy)

    @Test fun eachFaultHasItsOwnFix() {
        assertTrue(why(AdbFault.REFUSED).contains("turn on ADB debugging"))
        assertTrue(why(AdbFault.STUCK).contains("Restart it"))
        assertTrue(why(AdbFault.SILENT).contains("Nothing answered at 10.0.0.9"))
        assertTrue(why(AdbFault.SILENT, listOf("10.0.0.12")).contains("10.0.0.12"))
        // The pad has room for 4 lines, about 150 characters, even with the longest address.
        for (f in AdbFault.entries) for (r in listOf(emptyList(), listOf("192.168.100.200")))
            assertTrue(FireTvLink.whyUnreachable(f, "192.168.100.200", r).length <= 150)
    }
}
