package app.tvremote.devices

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanesTest {
    @Test fun backgroundIsMarkedAndCarried() = runBlocking {
        assertFalse(inBackground())
        withContext(BackgroundWork) {
            assertTrue(inBackground())
            withContext(laneOfCaller()) { assertTrue(inBackground()) }
        }
        withContext(laneOfCaller()) { assertFalse(inBackground()) }
    }
}
