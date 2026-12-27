package app.tvremote

import androidx.test.core.app.ApplicationProvider
import app.tvremote.devices.AppleTvLink
import app.tvremote.devices.Launches
import app.tvremote.devices.Launches.Stage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Reggie Dinkins on Peacock (Dec 26): the Apple TV app opened on the right page and stopped there.
 * Its Play is pressed for you from the first time, but never where that could buy something.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PressPlayForYouTest {
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub

    /** An Apple TV that answers and says nothing is playing. */
    @Before fun idleAppleTv() {
        hub.dp.atvCredentials = "00:00:00:00"
        val f = AppleTvLink::class.java.getDeclaredField("_mediaFlags").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (f.get(hub.appleTv) as MutableStateFlow<Long?>).value = 0L
    }
    @After fun done() { hub.launches.dismiss(); hub.dp.atvCredentials = null }

    /** Every stage the card goes through in the moments after the page has had time to open. */
    private fun stages(key: String, handsOff: Boolean, mayPress: Boolean = true): Set<Stage> {
        val l = hub.launches
        val id = l.begin("The Fall and Rise of Reggie Dinkins", "Peacock", "peacock", null)
        l.sent(id, Launches.Landing.TITLE, serviceKey = key, sentAtMs = System.currentTimeMillis() - 9_000, handsOff = handsOff, mayPress = mayPress)
        val seen = mutableSetOf<Stage>()
        val end = System.currentTimeMillis() + 7_000
        while (System.currentTimeMillis() < end && Stage.CHECKING !in seen) { l.launch.value?.let { seen += it.stage }; Thread.sleep(50) }
        return seen
    }

    @Test fun pressedOnTheAppleTvAppsPage() {
        val s = stages("tvapp:peacock", handsOff = true)
        assertTrue("$s", Stage.AUTO_PLAY in s && Stage.CHECKING in s)
    }

    @Test fun neverPressedOnATitleYoudPayFor() {
        hub.prefs.setPressPlayLearned(hub.launchDeviceKey() + "|tvapp:paid", true)
        assertEquals(setOf(Stage.WATCHING, Stage.TITLE_PAGE), stages("tvapp:paid", handsOff = true, mayPress = false))
    }

    @Test fun otherAppsStillLearnItFirst() {
        assertEquals(setOf(Stage.WATCHING, Stage.TITLE_PAGE), stages("hbo", handsOff = false))
        hub.prefs.setPressPlayLearned(hub.launchDeviceKey() + "|hbo", true)
        assertTrue(Stage.AUTO_PLAY in stages("hbo", handsOff = false))
    }
}
